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
                throw new IOException("adb push failed: " + message);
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

    public static long statSize(AdbConnection adb, String remotePath) throws IOException, InterruptedException {
        AdbStream stream = adb.open("sync:");
        try {
            StreamReader reader = new StreamReader(stream);
            byte[] pathBytes = remotePath.getBytes(StandardCharsets.UTF_8);

            byte[] send = new byte[8 + pathBytes.length];
            send[0] = 'S';
            send[1] = 'T';
            send[2] = 'A';
            send[3] = 'T';
            putIntLittleEndian(send, 4, pathBytes.length);
            System.arraycopy(pathBytes, 0, send, 8, pathBytes.length);
            stream.write(send);

            byte[] tag = reader.readFully(4);
            long result;
            if (tag[0] == 'S' && tag[1] == 'T' && tag[2] == 'A' && tag[3] == 'T') {
                byte[] resp = new byte[16];
                System.arraycopy(tag, 0, resp, 0, 4);
                reader.readFully(resp, 4, 12);
                result = parseStatSize(resp);
            } else {
                if (tag[0] == 'F' && tag[1] == 'A' && tag[2] == 'I' && tag[3] == 'L') {
                    int errLen = reader.readIntLittleEndian();
                    if (errLen > 0 && errLen <= 4096) {
                        reader.readFully(errLen);
                    }
                }
                result = parseStatSize(tag);
            }

            byte[] quit = new byte[8];
            quit[0] = 'Q';
            quit[1] = 'U';
            quit[2] = 'I';
            quit[3] = 'T';
            stream.write(quit);

            return result;
        } finally {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }

    public static long parseStatSize(byte[] response) {
        if (response == null || response.length < 16) {
            return -1L;
        }
        if (response[0] != 'S' || response[1] != 'T' || response[2] != 'A' || response[3] != 'T') {
            return -1L;
        }
        int mode = (response[4] & 0xFF) | ((response[5] & 0xFF) << 8) | ((response[6] & 0xFF) << 16) | ((response[7] & 0xFF) << 24);
        int size = (response[8] & 0xFF) | ((response[9] & 0xFF) << 8) | ((response[10] & 0xFF) << 16) | ((response[11] & 0xFF) << 24);
        int mtime = (response[12] & 0xFF) | ((response[13] & 0xFF) << 8) | ((response[14] & 0xFF) << 16) | ((response[15] & 0xFF) << 24);

        if (mode == 0 && size == 0 && mtime == 0) {
            return -1L;
        }
        return size & 0xFFFFFFFFL;
    }
}
