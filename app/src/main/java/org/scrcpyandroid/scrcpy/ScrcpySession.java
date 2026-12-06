package org.scrcpyandroid.scrcpy;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import org.scrcpyandroid.R;
import org.scrcpyandroid.adb.AdbConnection;
import org.scrcpyandroid.adb.AdbCrypto;
import org.scrcpyandroid.adb.AdbKeyCert;
import org.scrcpyandroid.adb.AdbKeys;
import org.scrcpyandroid.adb.AdbProtocol;
import org.scrcpyandroid.adb.AdbStream;
import org.scrcpyandroid.adb.ConnectionTarget;
import org.scrcpyandroid.adb.StreamReader;
import org.scrcpyandroid.adb.SyncClient;
import org.scrcpyandroid.adb.TcpAdbChannel;
import org.scrcpyandroid.wifi.SavedSender;
import org.scrcpyandroid.wifi.SavedSendersStore;
import org.scrcpyandroid.adb.UsbAdb;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayDeque;

import javax.net.ssl.SSLContext;

/**
 * Owns one USB + ADB + scrcpy-server session. All blocking work happens on a
 * worker thread; UI callbacks are posted to the main thread.
 */
public final class ScrcpySession {

    public interface Listener {
        default void onTargetChanged(ConnectionTarget newTarget) {
        }

        void onStage(String stage);

        void onAuthRequired();

        void onLog(String line);

        void onVideoSize(int width, int height);

        void onConnected(String deviceName);

        void onError(String message);

        default void onRemoteClipboard(String text) {}

        default void onClipboardAck(long sequence) {}

        default void onUhidOutput(int id, byte[] data) {}
    }

    private static final String TAG = "ScrcpyUSB";
    private static final int DEVICE_NAME_LENGTH = 64;
    private static final int MAX_PACKET_SIZE = 16 * 1024 * 1024;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> logLines = new ArrayDeque<>();

    private volatile boolean stopped;
    private Socket pendingSocket;
    private volatile Thread worker;
    private AdbConnection adb;
    private org.scrcpyandroid.adb.AdbChannel channel;
    private AdbStream shellStream;
    private AdbStream videoStream;
    private AdbStream audioStream;
    private AdbStream controlStream;
    private VideoDecoder decoder;
    private AudioPlayer audioPlayer;
    private volatile ControlWriter controls;
    private Surface surface;
    private Context context;
    private Context localeContext;
    private ConnectionTarget target;
    private ScrcpyOptions options;
    private Listener listener;
    private final java.util.concurrent.atomic.AtomicLong videoBytesReceived = new java.util.concurrent.atomic.AtomicLong();

    public static final class StatsSnapshot {
        public final long videoBytes;
        public final long framesRendered;
        public final long framesDropped;

        public StatsSnapshot(long videoBytes, long framesRendered, long framesDropped) {
            this.videoBytes = videoBytes;
            this.framesRendered = framesRendered;
            this.framesDropped = framesDropped;
        }
    }

    public StatsSnapshot getStatsSnapshot() {
        long bytes = videoBytesReceived.get();
        VideoDecoder d = this.decoder;
        long rendered = d != null ? d.getFramesRendered() : 0;
        long dropped = d != null ? d.getFramesDropped() : 0;
        return new StatsSnapshot(bytes, rendered, dropped);
    }

    public void setAudioMuted(boolean muted) {
        AudioPlayer p = this.audioPlayer;
        if (p != null) {
            p.setMuted(muted);
        }
    }

    public void updateSurface(Surface surface) {
        this.surface = surface;
        if (decoder != null) {
            decoder.setOutputSurface(surface);
        }
    }

    public void start(Context context, ConnectionTarget target, ScrcpyOptions options,
                      Surface surface, Listener listener) {
        if (target == null) {
            throw new IllegalArgumentException("target must not be null");
        }
        String threadName = target.type == ConnectionTarget.Type.USB
                ? "scrcpy-session"
                : "scrcpy-session-wifi";
        launch(context, target, options, surface, listener, threadName);
    }

    public void start(Context context, UsbDevice device, ScrcpyOptions options,
                      Surface surface, Listener listener) {
        start(context, ConnectionTarget.usb(device), options, surface, listener);
    }

    /** Diagnostic path: connect to an adbd listening on TCP instead of USB. */
    public void startTcp(Context context, String host, int port, ScrcpyOptions options,
                         Surface surface, Listener listener) {
        start(context, ConnectionTarget.tcp(host, port, null, null), options, surface, listener);
    }

    /**
     * A session is single-use: it can be started once. Configuration and thread
     * start happen under the same monitor as {@link #stop()}, so a stop() that
     * races with start() either prevents the worker from starting or is seen by
     * it on its first {@code stopped} check.
     */
    private synchronized void launch(Context context, ConnectionTarget target,
                                     ScrcpyOptions options, Surface surface, Listener listener,
                                     String threadName) {
        if (worker != null) {
            throw new IllegalStateException("ScrcpySession is single-use and was already started");
        }
        if (stopped) {
            return;
        }
        this.context = context.getApplicationContext();
        this.localeContext = this.context.createConfigurationContext(
                context.getResources().getConfiguration());
        this.target = target;
        this.options = options;
        this.surface = surface;
        this.listener = listener;

        Thread created = new Thread(this::runSession, threadName);
        created.setDaemon(true);
        worker = created;
        created.start();
    }

    private String str(int resId, Object... args) {
        Context ctx = localeContext != null ? localeContext : context;
        return args.length == 0 ? ctx.getString(resId) : ctx.getString(resId, args);
    }

    private void runSession() {
        int scid = new SecureRandom().nextInt() & 0x7FFFFFFF;
        if (scid == 0) {
            scid = 1;
        }
        String socketName = String.format("scrcpy_%08x", scid);

        try {
            log("Starting session: " + target.type.name());
            org.scrcpyandroid.adb.AdbChannel openedChannel;
            if (target.type == ConnectionTarget.Type.USB) {
                stage(str(R.string.stage_opening_usb));
                UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
                if (usbManager == null) {
                    throw new IOException(str(R.string.usb_unavailable));
                }
                openedChannel = UsbAdb.openChannel(context, usbManager, target.usbDevice);
                log("USB opened; ADB interface claimed");
            } else {
                stage(str(R.string.stage_connecting_tcp, target.host, target.port));
                openedChannel = openTcpChannel(target.host, target.port);
            }
            synchronized (this) {
                if (stopped) {
                    openedChannel.close();
                    return;
                }
                channel = openedChannel;
            }

            stage(str(R.string.stage_preparing_key));
            AdbCrypto crypto = AdbKeys.loadOrCreate(context);
            if (target.type == ConnectionTarget.Type.TLS && !AdbKeyCert.isTls13Supported()) {
                throw new IOException(str(R.string.wifi_err_tls_requires_android_10));
            }
            AdbConnection openedAdb;
            if (target.type == ConnectionTarget.Type.TLS) {
                X509Certificate cert = AdbKeyCert.generateSelfSignedCert(
                        crypto.getKeyPair(), "adb", System.currentTimeMillis());
                SSLContext sslContext = AdbKeyCert.createClientSslContext(
                        crypto.getKeyPair(), cert);
                openedAdb = AdbConnection.create(
                        openedChannel, crypto, sslContext, target.host, target.port);
            } else {
                openedAdb = AdbConnection.create(openedChannel, crypto);
            }
            synchronized (this) {
                if (stopped) {
                    openedAdb.close();
                    return;
                }
                adb = openedAdb;
            }
            attachAdbListener(openedAdb);

            stage(str(R.string.stage_authorizing_adb));
            log("Sending ADB CNXN v1.0.1, maxdata=" + AdbProtocol.CONNECT_MAXDATA);
            openedAdb.connect();
            if (openedChannel instanceof TcpAdbChannel) {
                ((TcpAdbChannel) openedChannel).setSoTimeout(0);
            }
            if (shouldQuerySenderDisplayName()) {
                String deviceNameFromSettings = querySenderDeviceName(openedAdb);
                updateSavedSenderDisplayName(deviceNameFromSettings != null
                        ? deviceNameFromSettings
                        : parseModelFromBanner(openedAdb.getDeviceBanner()));
            }
            android.util.Log.i(TAG, "ADB CNXN ready");
            log("ADB connected");
            if (stopped) {
                return;
            }

            if (target.type == ConnectionTarget.Type.TLS && target.enableQuickReconnect) {
                openedAdb = switchTlsToTcp5555(openedAdb, openedChannel, crypto);
                if (openedAdb == null || stopped) {
                    return;
                }
                if (target != null && target.isWifi() && target.savedSenderId != null) {
                    SavedSendersStore store = new SavedSendersStore(context);
                    SavedSender existing = store.findById(target.savedSenderId);
                    if (existing != null) {
                        store.upsert(existing.withUpdatedConnection(
                                existing.displayName,
                                existing.mdnsServiceName,
                                existing.lastIp,
                                5555,
                                existing.lastTlsPort,
                                SavedSender.Mode.TCP_5555,
                                System.currentTimeMillis()));
                    }
                }
                ConnectionTarget newTarget = ConnectionTarget.tcp(target.host, 5555, target.savedSenderId, target.displayName);
                this.target = newTarget;
                post(() -> {
                    if (!stopped && listener != null) {
                        listener.onTargetChanged(newTarget);
                    }
                });
            }

            stage(str(R.string.stage_checking_server));
            byte[] server = readAsset("scrcpy-server.jar");
            boolean serverPresent = false;
            try {
                long remoteSize = SyncClient.statSize(openedAdb, ScrcpyOptions.SERVER_PATH);
                if (remoteSize == server.length) {
                    AdbStream verStream = openedAdb.open("shell:cat /data/local/tmp/scrcpy-server.ver");
                    try {
                        ByteArrayOutputStream verOut = new ByteArrayOutputStream();
                        byte[] chunk;
                        while (verOut.size() < 256 && (chunk = verStream.read()) != null) {
                            verOut.write(chunk);
                        }
                        String expectedVer = ScrcpyOptions.SERVER_VERSION + ":" + server.length;
                        String actualVer = new String(verOut.toByteArray(), StandardCharsets.UTF_8).trim();
                        if (expectedVer.equals(actualVer)) {
                            serverPresent = true;
                        }
                    } finally {
                        closeQuietly(verStream);
                    }
                }
            } catch (Exception e) {
                // Ignore stat/ver check errors and proceed with push
            }

            if (serverPresent) {
                log("scrcpy-server already present on Sender, skipping push");
            } else {
                stage(str(R.string.stage_pushing_server));
                SyncClient.push(openedAdb, ScrcpyOptions.SERVER_PATH, server, 33188);
                try {
                    String marker = ScrcpyOptions.SERVER_VERSION + ":" + server.length;
                    SyncClient.push(openedAdb, "/data/local/tmp/scrcpy-server.ver", marker.getBytes(StandardCharsets.UTF_8), 33188);
                } catch (IOException e) {
                    // Ignore marker write failure
                }
            }
            android.util.Log.i(TAG, "Server pushed or verified");
            if (stopped) {
                return;
            }
            log("scrcpy-server " + ScrcpyOptions.SERVER_VERSION + " ready (" + server.length + " bytes)");

            stage(str(R.string.stage_starting_server));
            String command = options.buildCommand(scid);
            log("Command: " + command);
            AdbStream openedShell = openedAdb.open("shell:" + command);
            synchronized (this) {
                if (stopped) {
                    closeQuietly(openedShell);
                    return;
                }
                shellStream = openedShell;
            }
            android.util.Log.i(TAG, "Server shell opened");
            startLogPump(openedShell);

            stage(str(R.string.stage_waiting_video));
            // Video stream uses backpressure: OKAY is sent on consume rather than
            // on receive so the ADB queue does not grow unbounded.
            AdbStream openedVideo = openServiceWithRetry("localabstract:" + socketName, 25_000, false);
            synchronized (this) {
                if (stopped) {
                    closeQuietly(openedVideo);
                    return;
                }
                videoStream = openedVideo;
            }
            AdbStream openedAudio = null;
            if (options.audio) {
                openedAudio = openServiceWithRetry("localabstract:" + socketName, 10_000);
                synchronized (this) {
                    if (stopped) {
                        closeQuietly(openedAudio);
                        return;
                    }
                    audioStream = openedAudio;
                }
            }
            AdbStream openedControl = openServiceWithRetry("localabstract:" + socketName, 10_000);
            synchronized (this) {
                if (stopped) {
                    closeQuietly(openedControl);
                    return;
                }
                controlStream = openedControl;
            }

            android.util.Log.i(TAG, "Both sockets opened, reading handshake");
            StreamReader video = new StreamReader(openedVideo);
            byte[] deviceNameBytes = video.readFully(DEVICE_NAME_LENGTH);
            android.util.Log.i(TAG, "Device meta received");
            String deviceName = parseDeviceName(deviceNameBytes);
            updateSavedSenderDisplayName(deviceName);
            byte[] codecBytes = video.readFully(4);
            String rawCodec = new String(codecBytes, StandardCharsets.US_ASCII).replace("\0", "").trim();
            String codec = rawCodec.isEmpty() ? "h264" : rawCodec;
            log("Video: " + codec + " / device: " + deviceName);
            if (!"h264".equals(codec) && !"h265".equals(codec) && !"hevc".equals(codec) && !"av1".equals(codec)) {
                throw new IOException(str(R.string.err_unsupported_codec, codec));
            }

            byte[] firstHeader = video.readFully(12);
            if ((firstHeader[0] & 0x80) == 0) {
                throw new IOException(str(R.string.err_missing_metadata));
            }
            int width = readIntBigEndian(firstHeader, 4);
            int height = readIntBigEndian(firstHeader, 8);
            if (width <= 0 || height <= 0) {
                throw new IOException(str(R.string.err_invalid_screen_size, width, height));
            }

            VideoDecoder createdDecoder = new VideoDecoder(surface, codec, new VideoDecoder.Listener() {
                @Override
                public void onVideoSize(int w, int h) {
                    post(() -> {
                        if (!stopped && listener != null) {
                            listener.onVideoSize(w, h);
                        }
                    });
                }

                @Override
                public void onDecoderError(String message) {
                    fail(str(R.string.err_decoder, message));
                }
            });
            synchronized (this) {
                if (stopped) {
                    createdDecoder.shutdown();
                    return;
                }
                decoder = createdDecoder;
                createdDecoder.start();
                createdDecoder.setSessionSize(width, height);
            }

            ControlWriter createdControls = new ControlWriter(openedControl);
            synchronized (this) {
                if (stopped) {
                    createdControls.stop();
                    return;
                }
                controls = createdControls;
                createdControls.start();
                startControlDrain(openedControl);
                if (openedAudio != null) {
                    AudioPlayer createdAudio = new AudioPlayer(openedAudio, context);
                    audioPlayer = createdAudio;
                    createdAudio.start();
                }
            }

            post(() -> {
                if (!stopped && listener != null) {
                    listener.onVideoSize(width, height);
                    listener.onConnected(deviceName);
                }
            });

            stage(str(R.string.mirror_ready));
            readVideoLoop(video, createdDecoder, width, height);
        } catch (Throwable t) {
            if (!stopped) {
                android.util.Log.e(TAG, "Session failed", t);
                boolean notPaired = false;
                Throwable curr = t;
                while (curr != null) {
                    String msg = curr.getMessage();
                    if (msg != null) {
                        String lower = msg.toLowerCase(java.util.Locale.ROOT);
                        if (lower.contains("certificate_unknown")
                                || lower.contains("certificate unknown")
                                || lower.contains("bad_certificate")
                                || lower.contains("bad certificate")
                                || lower.contains("unknown_ca")
                                || lower.contains("unknown ca")) {
                            notPaired = true;
                            break;
                        }
                    }
                    curr = curr.getCause();
                }
                String message;
                if (notPaired) {
                    message = str(R.string.wifi_err_not_paired);
                } else {
                    message = t.getMessage();
                    if (message == null || message.trim().isEmpty()) {
                        message = t.toString();
                    }
                }
                fail(message);
            } else {
                android.util.Log.d(TAG, "Session stopped: " + t.getMessage());
            }
        } finally {
            cleanup();
        }
    }

    private void readVideoLoop(StreamReader video, VideoDecoder decoder, int width, int height)
            throws Exception {
        int currentWidth = width;
        int currentHeight = height;
        int frames = 0;
        long bytes = 0;
        byte[] header = new byte[12];
        while (!stopped) {
            video.readFully(header, 0, 12);
            if ((header[0] & 0x80) != 0) {
                currentWidth = readIntBigEndian(header, 4);
                currentHeight = readIntBigEndian(header, 8);
                decoder.setSessionSize(currentWidth, currentHeight);
                continue;
            }

            long ptsFlags = readLongBigEndian(header, 0);
            int size = readIntBigEndian(header, 8);
            if (size <= 0 || size > MAX_PACKET_SIZE) {
                throw new IOException(str(R.string.err_invalid_video_packet, size));
            }
            byte[] data = video.readFully(size);
            boolean config = (ptsFlags & (1L << 62)) != 0;
            boolean keyFrame = (ptsFlags & (1L << 61)) != 0;
            long pts = ptsFlags & ((1L << 61) - 1);

            frames++;
            bytes += size;
            videoBytesReceived.addAndGet(size);
            if (config) {
                android.util.Log.i(TAG, "Video config packet after " + frames + " frames, "
                        + bytes + " bytes");
                decoder.submitConfig(currentWidth, currentHeight, data);
            } else {
                decoder.submitFrame(data, pts, keyFrame);
            }
        }
    }

    private AdbStream openServiceWithRetry(String service, long timeoutMs)
            throws IOException, InterruptedException {
        return openServiceWithRetry(service, timeoutMs, true);
    }

    private AdbStream openServiceWithRetry(String service, long timeoutMs, boolean autoReady)
            throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        IOException last = null;
        int attempts = 0;
        while (!stopped && System.currentTimeMillis() < deadline) {
            try {
                AdbStream opened = adb.open(service, autoReady);
                android.util.Log.i(TAG, "Opened " + service);
                return opened;
            } catch (IOException e) {
                last = e;
                attempts++;
                if (attempts == 1 || attempts % 20 == 0) {
                    android.util.Log.w(TAG, "open " + service + " failed (" + attempts + "): "
                            + e.getMessage());
                    log("Waiting for " + service + ": " + e.getMessage());
                }
                Thread.sleep(150);
            }
        }
        String detail = last == null ? str(R.string.err_no_response) : last.getMessage();
        String logs = tailLogs();
        throw new IOException(str(R.string.err_open_service, service, detail)
                + (logs.isEmpty() ? "" : str(R.string.err_server_tail, logs)));
    }

    private void startLogPump(final AdbStream stream) {
        Thread pump = new Thread(() -> {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            try {
                while (!stopped) {
                    byte[] chunk = stream.read();
                    if (chunk == null) {
                        break;
                    }
                    for (byte b : chunk) {
                        if (b == '\n' || b == '\r') {
                            if (line.size() > 0) {
                                log(line.toString(StandardCharsets.UTF_8.name()));
                                line.reset();
                            }
                        } else {
                            line.write(b);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }, "scrcpy-server-log");
        pump.setDaemon(true);
        pump.start();
    }

    private void startControlDrain(final AdbStream stream) {
        Thread drain = new Thread(() -> {
            try {
                StreamReader reader = new StreamReader(stream);
                while (!stopped) {
                    byte[] typeByte = reader.readFully(1);
                    if (typeByte == null || typeByte.length == 0) {
                        break;
                    }
                    int type = typeByte[0] & 0xFF;
                    if (type == 0) {
                        // TYPE_CLIPBOARD
                        byte[] lenBytes = reader.readFully(4);
                        int len = readIntBigEndian(lenBytes, 0);
                        if (len < 0 || len > 256 * 1024) {
                            break;
                        }
                        byte[] data = reader.readFully(len);
                        String text = new String(data, StandardCharsets.UTF_8);
                        post(() -> {
                            if (!stopped && listener != null) {
                                listener.onRemoteClipboard(text);
                            }
                        });
                    } else if (type == 1) {
                        // TYPE_ACK_CLIPBOARD
                        byte[] seqBytes = reader.readFully(8);
                        long seq = readLongBigEndian(seqBytes, 0);
                        post(() -> {
                            if (!stopped && listener != null) {
                                listener.onClipboardAck(seq);
                            }
                        });
                    } else if (type == 2) {
                        // TYPE_UHID_OUTPUT
                        byte[] idBytes = reader.readFully(2);
                        int id = ((idBytes[0] & 0xFF) << 8) | (idBytes[1] & 0xFF);
                        byte[] sizeBytes = reader.readFully(2);
                        int size = ((sizeBytes[0] & 0xFF) << 8) | (sizeBytes[1] & 0xFF);
                        if (size < 0 || size > 4096) {
                            break;
                        }
                        if (size > 0) {
                            byte[] data = reader.readFully(size);
                            Listener l = listener;
                            if (!stopped && l != null) {
                                post(() -> {
                                    if (!stopped && listener != null) {
                                        listener.onUhidOutput(id, data);
                                    }
                                });
                            }
                        }
                    } else {
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
        }, "scrcpy-control-drain");
        drain.setDaemon(true);
        drain.start();
    }

    private TcpAdbChannel openTcpChannel(String host, int port) throws IOException {
        Socket socket = new Socket();
        synchronized (this) {
            if (stopped) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
                throw new IOException("Session stopped");
            }
            pendingSocket = socket;
        }
        try {
            socket.connect(new java.net.InetSocketAddress(host, port), 8000);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(12_000);
            return new TcpAdbChannel(socket);
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            throw e;
        } finally {
            synchronized (this) {
                if (pendingSocket == socket) {
                    pendingSocket = null;
                }
            }
        }
    }

    private void attachAdbListener(AdbConnection connection) {
        connection.setListener(new AdbConnection.Listener() {
            @Override
            public void onAuthRequested() {
                android.util.Log.i(TAG, "ADB AUTH token received: accept dialog on Sender");
                log(str(target != null && target.isWifi()
                        ? R.string.log_accept_wifi_debug : R.string.log_accept_usb_debug));
                post(() -> {
                    if (!stopped && listener != null) {
                        listener.onAuthRequired();
                    }
                });
            }

            @Override
            public void onDebug(String message) {
                log(message);
            }

            @Override
            public void onError(String message) {
                log("ADB internal error: " + message);
            }

            @Override
            public void onConnected(String banner) {
                log("ADB connected: " + banner);
            }
        });
    }

    /**
     * Switches a TLS Wireless Debugging session to plain TCP port 5555 so future
     * reconnects can bypass TLS handshake overhead.
     */
    private AdbConnection switchTlsToTcp5555(AdbConnection tlsAdb,
                                               org.scrcpyandroid.adb.AdbChannel tlsChannel,
                                               AdbCrypto crypto)
            throws IOException, InterruptedException {
        log("Switching Sender ADB to tcpip:5555 for quick reconnect");
        AdbStream tcpipStream = tlsAdb.open("tcpip:5555");
        try {
            while (!stopped) {
                byte[] chunk = tcpipStream.read();
                if (chunk == null) {
                    break;
                }
            }
        } catch (IOException ignored) {
            // adbd commonly closes the stream abruptly while restarting on TCP 5555.
        } finally {
            closeQuietly(tcpipStream);
        }

        synchronized (this) {
            if (adb == tlsAdb) {
                adb = null;
            }
            if (channel == tlsChannel) {
                channel = null;
            }
        }
        try {
            tlsAdb.close();
        } catch (IOException ignored) {
        }
        try {
            tlsChannel.close();
        } catch (IOException ignored) {
        }

        if (stopped) {
            return null;
        }
        Thread.sleep(600);
        if (stopped) {
            return null;
        }

        stage(str(R.string.stage_connecting_tcp, target.host, 5555));
        TcpAdbChannel plainChannel = null;
        IOException lastError = null;
        for (int attempt = 1; attempt <= 4 && !stopped; attempt++) {
            try {
                plainChannel = openTcpChannel(target.host, 5555);
                break;
            } catch (IOException e) {
                lastError = e;
                if (attempt < 4 && !stopped) {
                    Thread.sleep(400);
                }
            }
        }
        if (stopped) {
            if (plainChannel != null) {
                try {
                    plainChannel.close();
                } catch (IOException ignored) {
                }
            }
            return null;
        }
        if (plainChannel == null) {
            throw lastError != null
                    ? lastError
                    : new IOException(str(R.string.wifi_err_tcp5555_reconnect));
        }

        synchronized (this) {
            if (stopped) {
                plainChannel.close();
                return null;
            }
            channel = plainChannel;
        }
        AdbConnection plainAdb = AdbConnection.create(plainChannel, crypto);
        synchronized (this) {
            if (stopped) {
                plainAdb.close();
                return null;
            }
            adb = plainAdb;
        }
        attachAdbListener(plainAdb);
        stage(str(R.string.stage_authorizing_adb));
        plainAdb.connect();
        plainChannel.setSoTimeout(0);
        log("ADB reconnected on plain TCP 5555");
        return plainAdb;
    }

    private String parseDeviceName(byte[] raw) {
        String banner = new String(raw, StandardCharsets.UTF_8).trim();
        int nul = banner.indexOf('\0');
        if (nul >= 0) {
            banner = banner.substring(0, nul);
        }
        if (banner.isEmpty()) {
            return target != null ? target.label() : "";
        }
        String model = extractProperty(banner, "ro.product.model");
        if (model != null && !model.isEmpty()) {
            return model;
        }
        return banner;
    }

    private static String extractProperty(String banner, String key) {
        String needle = key + "=";
        int index = banner.indexOf(needle);
        if (index < 0) {
            return null;
        }
        int start = index + needle.length();
        int end = banner.indexOf(';', start);
        if (end < 0) {
            end = banner.length();
        }
        return banner.substring(start, end);
    }

    private byte[] readAsset(String name) throws IOException {
        try (InputStream in = context.getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static int readIntBigEndian(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static long readLongBigEndian(byte[] data, int offset) {
        return ((long) (data[offset] & 0xFF) << 56)
                | ((long) (data[offset + 1] & 0xFF) << 48)
                | ((long) (data[offset + 2] & 0xFF) << 40)
                | ((long) (data[offset + 3] & 0xFF) << 32)
                | ((long) (data[offset + 4] & 0xFF) << 24)
                | ((long) (data[offset + 5] & 0xFF) << 16)
                | ((long) (data[offset + 6] & 0xFF) << 8)
                | (data[offset + 7] & 0xFF);
    }

    private void stage(String text) {
        android.util.Log.i(TAG, "STAGE: " + text);
        log(text);
        post(() -> {
            if (!stopped && listener != null) {
                listener.onStage(text);
            }
        });
    }

    private void log(String line) {
        if (line == null) {
            return;
        }
        android.util.Log.i(TAG, "LOG: " + line);
        synchronized (logLines) {
            logLines.addLast(line);
            while (logLines.size() > 200) {
                logLines.removeFirst();
            }
        }
        post(() -> {
            if (!stopped && listener != null) {
                listener.onLog(line);
            }
        });
    }

    private String tailLogs() {
        synchronized (logLines) {
            int skip = Math.max(0, logLines.size() - 12);
            StringBuilder sb = new StringBuilder();
            int idx = 0;
            for (String entry : logLines) {
                if (idx++ >= skip) {
                    sb.append(entry).append('\n');
                }
            }
            return sb.toString().trim();
        }
    }

    private void fail(String message) {
        synchronized (this) {
            if (stopped) {
                return;
            }
            stopped = true;
        }
        interruptWorker();
        Thread cleaner = new Thread(this::cleanup, "scrcpy-cleanup-error");
        cleaner.setDaemon(true);
        cleaner.start();
        post(() -> {
            if (listener != null) {
                listener.onError(message);
            }
        });
    }

    private void post(Runnable runnable) {
        mainHandler.post(runnable);
    }

    public ControlWriter getControls() {
        return controls;
    }

    public void stop() {
        synchronized (this) {
            stopped = true;
        }
        interruptWorker();
        // Never block the UI thread with codec/USB teardown.
        Thread cleaner = new Thread(this::cleanup, "scrcpy-cleanup");
        cleaner.setDaemon(true);
        cleaner.start();
    }

    /**
     * Synchronously stops video rendering so the caller may release the Surface
     * right after this returns (e.g. from {@code surfaceDestroyed}). Waits at
     * most {@code timeoutMs} for the codec to be released; even on timeout the
     * decoder no longer renders to the Surface. The rest of the teardown is
     * still done asynchronously by {@link #stop()}.
     */
    public void stopVideoNow(long timeoutMs) {
        VideoDecoder current;
        synchronized (this) {
            stopped = true;
            current = decoder;
        }
        if (current != null) {
            current.shutdown(timeoutMs);
        }
    }

    private void interruptWorker() {
        Thread current = worker;
        if (current != null) {
            current.interrupt();
        }
    }

    @androidx.annotation.Nullable
    private static String parseModelFromBanner(@androidx.annotation.Nullable String banner) {
        if (banner == null || banner.isEmpty()) {
            return null;
        }
        for (String part : banner.split(";")) {
            if (part.startsWith("ro.product.model=")) {
                String val = part.substring("ro.product.model=".length()).trim();
                return val.isEmpty() ? null : val;
            }
        }
        return null;
    }

    private void updateSavedSenderDisplayName(@androidx.annotation.Nullable String resolvedName) {
        if (target == null || !target.isWifi() || resolvedName == null) {
            return;
        }
        String trimmed = resolvedName.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        SavedSendersStore store = new SavedSendersStore(context);
        SavedSender existing = target.savedSenderId != null
                ? store.findById(target.savedSenderId)
                : null;
        if (existing == null && target.host != null) {
            for (SavedSender candidate : store.loadAll()) {
                if (target.host.equals(candidate.lastIp)) {
                    existing = candidate;
                    break;
                }
            }
        }
        if (existing == null) {
            return;
        }
        boolean isDefault = existing.displayName == null
                || existing.displayName.trim().isEmpty()
                || existing.displayName.equals(existing.lastIp)
                || existing.displayName.equals(existing.mdnsServiceName)
                || existing.displayName.startsWith("adb-");
        if (isDefault) {
            store.upsert(existing.withUpdatedConnection(
                    trimmed,
                    existing.mdnsServiceName,
                    existing.lastIp,
                    existing.lastTcpPort,
                    existing.lastTlsPort,
                    existing.mode,
                    existing.lastConnectedMs));
        }
    }

    /**
     * Only the atomic state change (stopped + detaching every resource) runs
     * under the monitor. The slow, blocking teardown (codec release, ADB/USB
     * close, several seconds worst case) runs outside it, so fail(), decoder
     * errors and a second stop() are never blocked. Any resource the worker
     * creates afterwards sees {@code stopped} under the same monitor and closes
     * itself. Safe to call more than once: later calls find nothing to close.
     */
    private void cleanup() {
        ControlWriter oldControls;
        VideoDecoder oldDecoder;
        AudioPlayer oldAudioPlayer;
        AdbStream oldVideo;
        AdbStream oldAudio;
        AdbStream oldControl;
        AdbStream oldShell;
        AdbConnection oldAdb;
        org.scrcpyandroid.adb.AdbChannel oldChannel;
        Socket oldPendingSocket;
        synchronized (this) {
            stopped = true;
            oldPendingSocket = pendingSocket;
            pendingSocket = null;
            oldControls = controls;
            controls = null;
            oldDecoder = decoder;
            decoder = null;
            oldAudioPlayer = audioPlayer;
            audioPlayer = null;
            oldVideo = videoStream;
            videoStream = null;
            oldAudio = audioStream;
            audioStream = null;
            oldControl = controlStream;
            controlStream = null;
            oldShell = shellStream;
            shellStream = null;
            oldAdb = adb;
            adb = null;
            oldChannel = channel;
            channel = null;
        }
        if (oldControls != null) {
            oldControls.stop();
        }
        if (oldAudioPlayer != null) {
            oldAudioPlayer.stop();
        }
        if (oldDecoder != null) {
            oldDecoder.shutdown();
        }
        closeQuietly(oldVideo);
        closeQuietly(oldAudio);
        closeQuietly(oldControl);
        closeQuietly(oldShell);
        if (oldAdb != null) {
            try {
                oldAdb.close();
            } catch (IOException ignored) {
            }
        }
        if (oldChannel != null) {
            try {
                oldChannel.close();
            } catch (IOException ignored) {
            }
        }
        if (oldPendingSocket != null) {
            try {
                oldPendingSocket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private boolean shouldQuerySenderDisplayName() {
        if (target == null || !target.isWifi()) {
            return false;
        }
        if (target.savedSenderId == null) {
            return true;
        }
        SavedSendersStore store = new SavedSendersStore(context);
        SavedSender existing = store.findById(target.savedSenderId);
        if (existing == null) {
            return true;
        }
        return existing.displayName == null
                || existing.displayName.trim().isEmpty()
                || existing.displayName.equals(existing.lastIp)
                || existing.displayName.equals(existing.mdnsServiceName)
                || existing.displayName.startsWith("adb-");
    }

    private static String querySenderDeviceName(AdbConnection connection) {
        AdbStream stream = null;
        try {
            stream = connection.open("shell:settings get global device_name");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            while (!stream.isClosed() && out.size() < 256) {
                byte[] chunk = stream.read();
                if (chunk == null || chunk.length == 0) {
                    break;
                }
                out.write(chunk);
            }
            String raw = out.toString(StandardCharsets.UTF_8.name()).trim();
            int nl = raw.indexOf('\n');
            if (nl >= 0) {
                raw = raw.substring(0, nl).trim();
            }
            if (raw.isEmpty() || "null".equalsIgnoreCase(raw)) {
                return null;
            }
            return raw;
        } catch (Exception ignored) {
            return null;
        } finally {
            closeQuietly(stream);
        }
    }

    public static final class RemoteApp {
        public final String name;
        public final String packageName;
        public final boolean system;

        public RemoteApp(String name, String packageName, boolean system) {
            this.name = name;
            this.packageName = packageName;
            this.system = system;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static java.util.List<RemoteApp> parseListAppsOutput(String output) {
        java.util.List<RemoteApp> list = new java.util.ArrayList<>();
        if (output == null) {
            return list;
        }
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            boolean system;
            if (trimmed.startsWith("*")) {
                system = false;
                trimmed = trimmed.substring(1).trim();
            } else if (trimmed.startsWith("-")) {
                system = true;
                trimmed = trimmed.substring(1).trim();
            } else {
                continue;
            }
            int lastSpace = trimmed.lastIndexOf(' ');
            if (lastSpace > 0) {
                String name = trimmed.substring(0, lastSpace).trim();
                String pkg = trimmed.substring(lastSpace + 1).trim();
                if (!pkg.isEmpty()) {
                    list.add(new RemoteApp(name, pkg, system));
                }
            }
        }
        return list;
    }

    public void listRemoteApps(java.util.function.Consumer<java.util.List<RemoteApp>> callback) {
        Thread workerThread = new Thread(() -> {
            java.util.List<RemoteApp> result = new java.util.ArrayList<>();
            AdbStream stream = null;
            try {
                AdbConnection activeAdb;
                synchronized (this) {
                    activeAdb = adb;
                }
                if (activeAdb != null) {
                    stream = activeAdb.open("shell:CLASSPATH=" + ScrcpyOptions.SERVER_PATH
                            + " app_process / com.genymobile.scrcpy.Server "
                            + ScrcpyOptions.SERVER_VERSION + " list_apps=true");
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    long deadline = System.currentTimeMillis() + 8000;
                    while (!stopped && System.currentTimeMillis() < deadline) {
                        byte[] chunk = stream.read();
                        if (chunk == null || chunk.length == 0) {
                            break;
                        }
                        out.write(chunk);
                        if (out.size() > 256 * 1024) {
                            break;
                        }
                    }
                    String text = out.toString(StandardCharsets.UTF_8.name());
                    result = parseListAppsOutput(text);
                }
            } catch (Exception e) {
                android.util.Log.w(TAG, "listRemoteApps failed: " + e.getMessage());
            } finally {
                closeQuietly(stream);
            }
            final java.util.List<RemoteApp> finalResult = result;
            mainHandler.post(() -> callback.accept(finalResult));
        }, "scrcpy-list-apps");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    public void startRemoteApp(String packageName) {
        ControlWriter w = controls;
        if (w != null) {
            w.sendStartApp(packageName);
        }
    }

    public void resizeVirtualDisplay(int width, int height) {
        ControlWriter w = controls;
        if (w != null) {
            w.sendResizeDisplay(width, height);
        }
    }

    private static void closeQuietly(AdbStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }
}
