package org.scrcpyandroid.adb.pairing;

import android.net.ssl.SSLSockets;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.scrcpyandroid.adb.AdbCrypto;
import org.scrcpyandroid.adb.AdbKeyCert;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * Client for Android 11+ ADB Wi-Fi pairing (TLS 1.3 + EKM + SPAKE2 + AES-128-GCM PeerInfo).
 *
 * <p>Requires Android 12+ (API 31+) on the Host for platform
 * {@link SSLSockets#exportKeyingMaterial}.
 */
public final class AdbPairingClient {

    public interface Callback {
        void onSuccess(@Nullable String deviceGuid);

        void onError(@NonNull Exception error);
    }

    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int EKM_LENGTH = 64;
    private static final String ADB_EKM_LABEL = "adb-label\0";

    private AdbPairingClient() {
    }

    /** Returns {@code true} if the Host OS supports platform TLS 1.3 keying material export. */
    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    /**
     * Pairs with a Sender's ADB wireless pairing endpoint synchronously.
     *
     * @return the peer's {@code ADB_DEVICE_GUID} string if provided, or {@code null}
     */
    @Nullable
    public static String pairBlocking(@NonNull String host,
                                      int port,
                                      @NonNull String pairingCode,
                                      @NonNull AdbCrypto crypto)
            throws IOException, GeneralSecurityException {
        return pairBlockingInternal(host, port, pairingCode, crypto, new java.util.concurrent.atomic.AtomicBoolean(false), new java.util.concurrent.atomic.AtomicReference<>());
    }

    @Nullable
    private static String pairBlockingInternal(@NonNull String host,
                                               int port,
                                               @NonNull String pairingCode,
                                               @NonNull AdbCrypto crypto,
                                               @NonNull java.util.concurrent.atomic.AtomicBoolean cancelled,
                                               @NonNull java.util.concurrent.atomic.AtomicReference<Socket> activeSocket)
            throws IOException, GeneralSecurityException {
        if (!isSupported()) {
            throw new GeneralSecurityException(
                    "ADB Wi-Fi pairing requires Android 12 (API 31) or higher on Host");
        }
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("host must not be empty");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port out of range [1, 65535]: " + port);
        }
        if (pairingCode == null || pairingCode.trim().isEmpty()) {
            throw new IllegalArgumentException("pairingCode must not be empty");
        }
        if (crypto == null) {
            throw new IllegalArgumentException("crypto must not be null");
        }

        String validHost = host.trim();
        KeyPair keyPair = crypto.getKeyPair();
        X509Certificate cert = AdbKeyCert.generateSelfSignedCert(
                keyPair, "adb", System.currentTimeMillis());
        SSLContext sslContext = AdbKeyCert.createClientSslContext(keyPair, cert);

        Socket rawSocket = new Socket();
        activeSocket.set(rawSocket);
        SSLSocket sslSocket = null;
        byte[] ekm = null;
        byte[] codeBytes = null;
        byte[] password = null;
        byte[] sharedSecret = null;
        try {
            if (cancelled.get()) {
                throw new IOException("Pairing cancelled");
            }
            rawSocket.connect(new InetSocketAddress(validHost, port), CONNECT_TIMEOUT_MS);
            rawSocket.setSoTimeout(READ_TIMEOUT_MS);
            rawSocket.setTcpNoDelay(true);

            if (cancelled.get()) {
                throw new IOException("Pairing cancelled");
            }
            sslSocket = (SSLSocket) sslContext.getSocketFactory()
                    .createSocket(rawSocket, validHost, port, true);
            activeSocket.set(sslSocket);
            sslSocket.setEnabledProtocols(new String[] { "TLSv1.3" });
            sslSocket.setUseClientMode(true);
            sslSocket.startHandshake();

            if (cancelled.get()) {
                throw new IOException("Pairing cancelled");
            }
            ekm = exportAdbKeyingMaterial(sslSocket);
            if (ekm == null || ekm.length != EKM_LENGTH) {
                throw new GeneralSecurityException("Failed to export 64-byte TLS keying material");
            }

            codeBytes = pairingCode.trim().getBytes(StandardCharsets.UTF_8);
            password = new byte[codeBytes.length + ekm.length];
            System.arraycopy(codeBytes, 0, password, 0, codeBytes.length);
            System.arraycopy(ekm, 0, password, codeBytes.length, ekm.length);

            Spake2Context spake2 = new Spake2Context(Spake2Context.Role.CLIENT, password);
            byte[] ourSpakeMsg = spake2.generateMessage();

            InputStream in = sslSocket.getInputStream();
            OutputStream out = sslSocket.getOutputStream();

            if (cancelled.get()) {
                throw new IOException("Pairing cancelled");
            }
            writePacket(out, PairingPacketHeader.TYPE_SPAKE2_MSG, ourSpakeMsg);

            PairingPacketHeader serverSpakeHeader = PairingPacketHeader.readFrom(in);
            if (serverSpakeHeader.type != PairingPacketHeader.TYPE_SPAKE2_MSG) {
                throw new IOException("Expected SPAKE2_MSG packet, got type=" + serverSpakeHeader.type);
            }
            byte[] serverSpakeMsg = readFully(in, serverSpakeHeader.payloadSize);
            sharedSecret = spake2.processMessage(serverSpakeMsg);

            PairingCipher cipher = new PairingCipher(sharedSecret);

            byte[] ourPeerInfo = PeerInfo.encode(
                    PeerInfo.ADB_RSA_PUB_KEY, crypto.getAdbPublicKeyPayload());
            byte[] encryptedOurPeerInfo = cipher.encrypt(ourPeerInfo);
            if (cancelled.get()) {
                throw new IOException("Pairing cancelled");
            }
            writePacket(out, PairingPacketHeader.TYPE_PEER_INFO, encryptedOurPeerInfo);

            PairingPacketHeader serverInfoHeader = PairingPacketHeader.readFrom(in);
            if (serverInfoHeader.type != PairingPacketHeader.TYPE_PEER_INFO) {
                throw new IOException("Expected PEER_INFO packet, got type=" + serverInfoHeader.type);
            }
            byte[] encryptedServerInfo = readFully(in, serverInfoHeader.payloadSize);
            byte[] decryptedServerInfo = cipher.decrypt(encryptedServerInfo);
            PeerInfo peerInfo = PeerInfo.decode(decryptedServerInfo);
            if (peerInfo.type == PeerInfo.ADB_DEVICE_GUID) {
                return peerInfo.dataAsString();
            }
            return null;
        } finally {
            if (ekm != null) java.util.Arrays.fill(ekm, (byte) 0);
            if (codeBytes != null) java.util.Arrays.fill(codeBytes, (byte) 0);
            if (password != null) java.util.Arrays.fill(password, (byte) 0);
            if (sharedSecret != null) java.util.Arrays.fill(sharedSecret, (byte) 0);

            if (sslSocket != null) {
                try {
                    sslSocket.close();
                } catch (IOException ignored) {
                }
            } else {
                try {
                    rawSocket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** Runs {@link #pairBlocking} on a daemon worker thread. */
    public static java.io.Closeable pairAsync(@NonNull String host,
                                 int port,
                                 @NonNull String pairingCode,
                                 @NonNull AdbCrypto crypto,
                                 @NonNull Callback callback) {
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<Socket> activeSocket = new java.util.concurrent.atomic.AtomicReference<>();

        Thread thread = new Thread(() -> {
            try {
                String guid = pairBlockingInternal(host, port, pairingCode, crypto, cancelled, activeSocket);
                if (!cancelled.get()) {
                    callback.onSuccess(guid);
                }
            } catch (Exception e) {
                if (!cancelled.get()) {
                    callback.onError(e);
                }
            }
        }, "adb-pairing");
        thread.setDaemon(true);
        thread.start();

        return () -> {
            if (cancelled.compareAndSet(false, true)) {
                Socket sock = activeSocket.get();
                if (sock != null) {
                    try {
                        sock.close();
                    } catch (IOException ignored) {}
                }
            }
        };
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @Nullable
    private static byte[] exportAdbKeyingMaterial(SSLSocket sslSocket) throws IOException {
        return SSLSockets.exportKeyingMaterial(sslSocket, ADB_EKM_LABEL, null, EKM_LENGTH);
    }

    private static void writePacket(OutputStream out, byte type, byte[] payload) throws IOException {
        byte[] header = PairingPacketHeader.encode(type, payload.length);
        out.write(header);
        out.write(payload);
        out.flush();
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(buf, offset, length - offset);
            if (read < 0) {
                throw new EOFException("Unexpected EOF reading pairing packet payload");
            }
            offset += read;
        }
        return buf;
    }
}
