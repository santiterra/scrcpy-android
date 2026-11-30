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
import org.scrcpyandroid.adb.AdbKeys;
import org.scrcpyandroid.adb.AdbProtocol;
import org.scrcpyandroid.adb.AdbStream;
import org.scrcpyandroid.adb.StreamReader;
import org.scrcpyandroid.adb.SyncClient;
import org.scrcpyandroid.adb.TcpAdbChannel;
import org.scrcpyandroid.adb.UsbAdb;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;

/**
 * Owns one USB + ADB + scrcpy-server session. All blocking work happens on a
 * worker thread; UI callbacks are posted to the main thread.
 */
public final class ScrcpySession {

    public interface Listener {
        void onStage(String stage);

        void onAuthRequired();

        void onLog(String line);

        void onVideoSize(int width, int height);

        void onConnected(String deviceName);

        void onError(String message);
    }

    private static final String TAG = "ScrcpyUSB";
    private static final int DEVICE_NAME_LENGTH = 64;
    private static final int MAX_PACKET_SIZE = 16 * 1024 * 1024;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> logLines = new ArrayDeque<>();

    private volatile boolean stopped;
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
    private UsbDevice usbDevice;
    private String tcpHost;
    private int tcpPort;
    private ScrcpyOptions options;
    private Listener listener;

    public void start(Context context, UsbDevice device, ScrcpyOptions options,
                      Surface surface, Listener listener) {
        launch(context, device, null, 0, options, surface, listener, "scrcpy-session");
    }

    /** Diagnostic path: connect to an adbd listening on TCP instead of USB. */
    public void startTcp(Context context, String host, int port, ScrcpyOptions options,
                         Surface surface, Listener listener) {
        launch(context, null, host, port, options, surface, listener, "scrcpy-session-tcp");
    }

    /**
     * A session is single-use: it can be started once. Configuration and thread
     * start happen under the same monitor as {@link #stop()}, so a stop() that
     * races with start() either prevents the worker from starting or is seen by
     * it on its first {@code stopped} check.
     */
    private synchronized void launch(Context context, UsbDevice device, String host, int port,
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
        this.usbDevice = device;
        this.tcpHost = host;
        this.tcpPort = port;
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
            log("Starting session: " + (tcpHost != null ? "TCP" : "USB"));
            org.scrcpyandroid.adb.AdbChannel openedChannel;
            if (tcpHost != null) {
                stage(str(R.string.stage_connecting_tcp, tcpHost, tcpPort));
                Socket socket = new Socket();
                socket.connect(new java.net.InetSocketAddress(tcpHost, tcpPort), 8000);
                socket.setTcpNoDelay(true);
                openedChannel = new TcpAdbChannel(socket);
            } else {
                stage(str(R.string.stage_opening_usb));
                UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
                if (usbManager == null) {
                    throw new IOException(str(R.string.usb_unavailable));
                }
                openedChannel = UsbAdb.openChannel(usbManager, usbDevice);
                log("USB opened; ADB interface claimed");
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
            AdbConnection openedAdb = AdbConnection.create(openedChannel, crypto);
            synchronized (this) {
                if (stopped) {
                    openedAdb.close();
                    return;
                }
                adb = openedAdb;
            }
            openedAdb.setListener(new AdbConnection.Listener() {
                @Override
                public void onAuthRequested() {
                    android.util.Log.i(TAG, "ADB AUTH token received: accept dialog on Sender");
                    log(str(R.string.log_accept_usb_debug));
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

            stage(str(R.string.stage_authorizing_adb));
            log("Sending ADB CNXN v1.0.1, maxdata=" + AdbProtocol.CONNECT_MAXDATA);
            openedAdb.connect();
            android.util.Log.i(TAG, "ADB CNXN ready");
            log("ADB connected");
            if (stopped) {
                return;
            }

            stage(str(R.string.stage_pushing_server));
            byte[] server = readAsset("scrcpy-server.jar");
            SyncClient.push(openedAdb, ScrcpyOptions.SERVER_PATH, server, 33188);
            android.util.Log.i(TAG, "Server pushed");
            if (stopped) {
                return;
            }
            log("scrcpy-server " + ScrcpyOptions.SERVER_VERSION + " pushed (" + server.length + " bytes)");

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
            byte[] codecBytes = video.readFully(4);
            String codec = new String(codecBytes, StandardCharsets.US_ASCII);
            log("Video: " + codec + " / device: " + deviceName);
            if (!"h264".equals(codec)) {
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

            VideoDecoder createdDecoder = new VideoDecoder(surface, new VideoDecoder.Listener() {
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
                    AudioPlayer createdAudio = new AudioPlayer(openedAudio);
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
                String message = t.getMessage();
                if (message == null || message.trim().isEmpty()) {
                    message = t.toString();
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
                    log("Esperando " + service + ": " + e.getMessage());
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
                while (!stopped) {
                    byte[] chunk = stream.read();
                    if (chunk == null || chunk.length == 0) {
                        break;
                    }
                    // Device messages (clipboard/ack/uhid) are not used yet.
                }
            } catch (Exception ignored) {
            }
        }, "scrcpy-control-drain");
        drain.setDaemon(true);
        drain.start();
    }

    private String parseDeviceName(byte[] raw) {
        String banner = new String(raw, StandardCharsets.UTF_8).trim();
        int nul = banner.indexOf('\0');
        if (nul >= 0) {
            banner = banner.substring(0, nul);
        }
        if (banner.isEmpty()) {
            return usbDevice != null ? UsbAdb.displayName(usbDevice) : (tcpHost + ":" + tcpPort);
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
        log("FASE: " + text);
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
        synchronized (this) {
            stopped = true;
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
