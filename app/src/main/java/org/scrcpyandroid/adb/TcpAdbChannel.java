package org.scrcpyandroid.adb;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** ADB transport over TCP (plain TCP or upgraded in-place to TLS via STLS). */
public final class TcpAdbChannel implements AdbChannel {

    private final Socket socket;
    private volatile InputStream input;
    private volatile OutputStream output;
    private volatile SSLSocket sslSocket;
    private final Object readLock = new Object();
    private final Object writeLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public TcpAdbChannel(Socket socket) throws IOException {
        this.socket = socket;
        try {
            socket.setKeepAlive(true);
            socket.setTcpNoDelay(true);
        } catch (IOException ignored) {}
        // Keep raw InputStream unbuffered so STLS never swallows TLS ClientHello/ServerHello bytes.
        this.input = socket.getInputStream();
        this.output = new BufferedOutputStream(socket.getOutputStream(), 32 * 1024);
    }

    public void setSoTimeout(int timeoutMs) throws IOException {
        if (this.sslSocket != null) {
            this.sslSocket.setSoTimeout(timeoutMs);
        } else {
            this.socket.setSoTimeout(timeoutMs);
        }
    }

    /**
     * Upgrades the underlying TCP socket in-place to TLS 1.3 and swaps the channel streams.
     */
    public void upgradeToTls(SSLSocketFactory factory, String host, int port) throws IOException {
        synchronized (readLock) {
            synchronized (writeLock) {
                if (closed.get()) {
                    throw new IOException("Channel closed");
                }
                SSLSocket ssl = (SSLSocket) factory.createSocket(socket, host, port, true);
                this.sslSocket = ssl;
                if (closed.get()) {
                    try {
                        ssl.close();
                    } catch (IOException ignored) {}
                    throw new IOException("Channel closed");
                }
                String[] supported = ssl.getSupportedProtocols();
                if (supported != null) {
                    for (String protocol : supported) {
                        if ("TLSv1.3".equals(protocol)) {
                            ssl.setEnabledProtocols(new String[] { "TLSv1.3" });
                            break;
                        }
                    }
                }
                ssl.setUseClientMode(true);
                ssl.startHandshake();
                this.input = ssl.getInputStream();
                this.output = new BufferedOutputStream(ssl.getOutputStream(), 32 * 1024);
            }
        }
    }

    @Override
    public void readx(byte[] buffer, int length) throws IOException {
        synchronized (readLock) {
            InputStream in = this.input;
            int offset = 0;
            while (offset < length) {
                int read = in.read(buffer, offset, length - offset);
                if (read < 0) {
                    throw new IOException("TCP ADB connection closed");
                }
                offset += read;
            }
        }
    }

    @Override
    public void writex(AdbMessage message) throws IOException {
        synchronized (writeLock) {
            OutputStream out = this.output;
            out.write(message.getMessage());
            byte[] payload = message.getPayload();
            if (payload != null && payload.length > 0) {
                out.write(payload);
            }
            out.flush();
        }
    }

    @Override
    public void close() throws IOException {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        SSLSocket ssl = this.sslSocket;
        if (ssl != null) {
            try {
                ssl.close();
            } catch (IOException ignored) {
            }
        }
        socket.close();
    }
}
