package org.scrcpyandroid.adb;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/** ADB transport over TCP (used only for diagnostics and automated tests). */
public final class TcpAdbChannel implements AdbChannel {

    private final Socket socket;
    private final InputStream input;
    private final OutputStream output;
    private final Object writeLock = new Object();

    public TcpAdbChannel(Socket socket) throws IOException {
        this.socket = socket;
        this.input = socket.getInputStream();
        this.output = new BufferedOutputStream(socket.getOutputStream(), 32 * 1024);
    }

    @Override
    public void readx(byte[] buffer, int length) throws IOException {
        int offset = 0;
        while (offset < length) {
            int read = input.read(buffer, offset, length - offset);
            if (read < 0) {
                throw new IOException("TCP ADB connection closed");
            }
            offset += read;
        }
    }

    @Override
    public void writex(AdbMessage message) throws IOException {
        synchronized (writeLock) {
            output.write(message.getMessage());
            byte[] payload = message.getPayload();
            if (payload != null && payload.length > 0) {
                output.write(payload);
            }
            output.flush();
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
