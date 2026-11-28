package org.scrcpyandroid.adb;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Minimal implementation of the ADB sync protocol (push only). */
public final class SyncClient {

    private SyncClient() {
    }

    /**
     * Pushes {@code data} to {@code remotePath}. The mode is the decimal value
     * of the Unix mode_t (33188 == 0100644).
     */
    public static void push(AdbConnection adb, String remotePath, byte[] data, int mode)
            throws IOException, InterruptedException {
        AdbStream stream = adb.open("sync:");
        try {
            StreamReader reader = new StreamReader(stream);
            String pathAndMode = remotePath + "," + mode;
            byte[] pathBytes = pathAndMode.getBytes(StandardCharsets.UTF_8);

            byte[] send = new byte[8 + pathBytes.length];
            send[0] = 'S';
            send[1] = 'E';
            send[2] = 'N';
            send[3] = 'D';
            putIntLittleEndian(send, 4, pathBytes.length);
            System.arraycopy(pathBytes, 0, send, 8, pathBytes.length);
            stream.write(send);

            int chunkSize = Math.max(1024, Math.min(adb.getMaxData() - 8, 64 * 1024));
            int offset = 0;
            while (offset < data.length) {
                int count = Math.min(chunkSize, data.length - offset);
                byte[] chunk = new byte[8 + count];
                chunk[0] = 'D';
                chunk[1] = 'A';
                chunk[2] = 'T';
                chunk[3] = 'A';
                putIntLittleEndian(chunk, 4, count);
                System.arraycopy(data, offset, chunk, 8, count);
                stream.write(chunk);
                offset += count;
            }

            byte[] done = new byte[8];
            done[0] = 'D';
            done[1] = 'O';
            done[2] = 'N';
            done[3] = 'E';
            putIntLittleEndian(done, 4, 0);
            stream.write(done);

            String id = new String(reader.readFully(4), StandardCharsets.US_ASCII);
            int responseLength = reader.readIntLittleEndian();
            if ("OKAY".equals(id)) {
                if (responseLength > 0) {
                    reader.readFully(responseLength);
                }
            } else {
                String message = responseLength > 0
                        ? new String(reader.readFully(responseLength), StandardCharsets.UTF_8)
                        : id;
                throw new IOException("adb push falló: " + message);
            }

            byte[] quit = new byte[8];
            quit[0] = 'Q';
            quit[1] = 'U';
            quit[2] = 'I';
            quit[3] = 'T';
            stream.write(quit);
        } finally {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void putIntLittleEndian(byte[] buffer, int offset, int value) {
        buffer[offset] = (byte) value;
        buffer[offset + 1] = (byte) (value >>> 8);
        buffer[offset + 2] = (byte) (value >>> 16);
        buffer[offset + 3] = (byte) (value >>> 24);
    }
}
