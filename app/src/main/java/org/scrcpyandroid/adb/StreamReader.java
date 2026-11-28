package org.scrcpyandroid.adb;

import java.io.EOFException;
import java.io.IOException;

/** Turns the message-oriented AdbStream into a byte stream. */
public final class StreamReader {

    private final AdbStream stream;
    private byte[] buffer;
    private int position;
    private int length;

    public StreamReader(AdbStream stream) {
        this.stream = stream;
    }

    public AdbStream getStream() {
        return stream;
    }

    public void readFully(byte[] destination, int offset, int count) throws IOException, InterruptedException {
        int done = 0;
        while (done < count) {
            if (position >= length) {
                byte[] chunk = stream.read();
                if (chunk == null || chunk.length == 0) {
                    throw new EOFException("ADB stream closed");
                }
                buffer = chunk;
                position = 0;
                length = chunk.length;
            }
            int copy = Math.min(count - done, length - position);
            System.arraycopy(buffer, position, destination, offset + done, copy);
            position += copy;
            done += copy;
        }
    }

    public byte[] readFully(int count) throws IOException, InterruptedException {
        byte[] result = new byte[count];
        readFully(result, 0, count);
        return result;
    }

    public int readIntLittleEndian() throws IOException, InterruptedException {
        byte[] b = readFully(4);
        return (b[0] & 0xFF) | ((b[1] & 0xFF) << 8) | ((b[2] & 0xFF) << 16) | ((b[3] & 0xFF) << 24);
    }
}
