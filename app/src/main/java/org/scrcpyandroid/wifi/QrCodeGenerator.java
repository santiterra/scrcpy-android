package org.scrcpyandroid.wifi;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.nio.charset.StandardCharsets;

/**
 * Self-contained ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level L, Versions 2–6)
 * for PC-free Android 11+ Wireless Debugging QR pairing payloads.
 */
public final class QrCodeGenerator {

    // Version specs for ECC Level L (versions 2..6):
    // {totalCodewords, ecCodewordsPerBlock, numBlocks, alignmentCenter}
    private static final int[][] VERSION_SPECS = {
            {44, 10, 1, 18},   // Version 2 (25x25, max 32 bytes)
            {70, 15, 1, 22},   // Version 3 (29x29, max 53 bytes)
            {100, 20, 1, 26},  // Version 4 (33x33, max 78 bytes)
            {134, 26, 1, 30},  // Version 5 (37x37, max 106 bytes)
            {172, 18, 2, 34},  // Version 6 (41x41, max 134 bytes)
    };

    private static final int[] BYTE_CAPACITY_L = {32, 53, 78, 106, 134};
    private static final int ECC_FORMAT_BITS_L = 0x01; // Level L = 01

    private QrCodeGenerator() {
    }

    public static String formatAdbPairingPayload(String serviceName, String password) {
        return "WIFI:T:ADB;S:" + (serviceName != null ? serviceName : "")
                + ";P:" + (password != null ? password : "") + ";;";
    }

    public static boolean[][] encode(String text) {
        byte[] data = (text != null ? text : "").getBytes(StandardCharsets.UTF_8);
        int specIdx = -1;
        for (int i = 0; i < BYTE_CAPACITY_L.length; i++) {
            if (data.length <= BYTE_CAPACITY_L[i]) {
                specIdx = i;
                break;
            }
        }
        if (specIdx < 0) {
            throw new IllegalArgumentException("Payload too long for QR versions 2..6: " + data.length);
        }

        int version = specIdx + 2;
        int totalCodewords = VERSION_SPECS[specIdx][0];
        int ecPerBlock = VERSION_SPECS[specIdx][1];
        int numBlocks = VERSION_SPECS[specIdx][2];
        int alignCenter = VERSION_SPECS[specIdx][3];
        int dataCodewords = totalCodewords - ecPerBlock * numBlocks;

        // 1. Build bit stream: Byte mode (0100) + 8-bit length + bytes + terminator + padding
        byte[] dataBytes = buildDataCodewords(data, dataCodewords);

        // 2. Compute Reed-Solomon ECC and interleave blocks
        byte[] allCodewords = addEccAndInterleave(dataBytes, ecPerBlock, numBlocks);

        // 3. Draw function patterns into matrix
        int size = 17 + version * 4;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, size, version, alignCenter);
        drawCodewords(modules, isFunction, size, allCodewords);

        // 4. Choose lowest-penalty mask (0..7)
        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(modules, isFunction, size, mask);
            drawFormatBits(modules, isFunction, size, mask);
            int penalty = computePenalty(modules, size);
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                bestMask = mask;
            }
            applyMask(modules, isFunction, size, mask); // undo
        }

        applyMask(modules, isFunction, size, bestMask);
        drawFormatBits(modules, isFunction, size, bestMask);
        return modules;
    }

    private static byte[] buildDataCodewords(byte[] data, int dataCodewords) {
        int totalBits = dataCodewords * 8;
        int[] bits = new int[totalBits];
        int pos = 0;

        // Mode indicator: Byte (0100)
        pos = appendBits(bits, pos, 0b0100, 4);
        // Character count indicator: 8 bits (for versions 1..9)
        pos = appendBits(bits, pos, data.length, 8);
        for (byte b : data) {
            pos = appendBits(bits, pos, b & 0xFF, 8);
        }
        // Terminator (up to 4 zero bits)
        int term = Math.min(4, totalBits - pos);
        pos += term;
        // Pad to byte boundary
        while (pos % 8 != 0) {
            pos++;
        }

        byte[] result = new byte[dataCodewords];
        int byteIdx = 0;
        for (int i = 0; i < pos; i += 8) {
            int val = 0;
            for (int b = 0; b < 8; b++) {
                val = (val << 1) | bits[i + b];
            }
            result[byteIdx++] = (byte) val;
        }
        int padToggle = 0;
        while (byteIdx < dataCodewords) {
            result[byteIdx++] = (byte) (padToggle == 0 ? 0xEC : 0x11);
            padToggle ^= 1;
        }
        return result;
    }

    private static int appendBits(int[] bits, int pos, int value, int count) {
        for (int i = count - 1; i >= 0; i--) {
            bits[pos++] = (value >>> i) & 1;
        }
        return pos;
    }

    private static byte[] addEccAndInterleave(byte[] data, int ecPerBlock, int numBlocks) {
        int blockDataLen = data.length / numBlocks;
        byte[][] dataBlocks = new byte[numBlocks][blockDataLen];
        byte[][] eccBlocks = new byte[numBlocks][ecPerBlock];
        byte[] gen = reedSolomonGenerator(ecPerBlock);

        for (int b = 0; b < numBlocks; b++) {
            System.arraycopy(data, b * blockDataLen, dataBlocks[b], 0, blockDataLen);
            eccBlocks[b] = reedSolomonRemainder(dataBlocks[b], gen);
        }

        byte[] out = new byte[data.length + ecPerBlock * numBlocks];
        int idx = 0;
        for (int i = 0; i < blockDataLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                out[idx++] = dataBlocks[b][i];
            }
        }
        for (int i = 0; i < ecPerBlock; i++) {
            for (int b = 0; b < numBlocks; b++) {
                out[idx++] = eccBlocks[b][i];
            }
        }
        return out;
    }

    private static byte[] reedSolomonGenerator(int degree) {
        byte[] coeffs = new byte[degree];
        coeffs[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < coeffs.length; j++) {
                coeffs[j] = (byte) gfMultiply(coeffs[j] & 0xFF, root);
                if (j + 1 < coeffs.length) {
                    coeffs[j] ^= coeffs[j + 1];
                }
            }
            root = gfMultiply(root, 0x02);
        }
        return coeffs;
    }

    private static byte[] reedSolomonRemainder(byte[] data, byte[] gen) {
        byte[] rem = new byte[gen.length];
        for (byte b : data) {
            int factor = (b ^ rem[0]) & 0xFF;
            System.arraycopy(rem, 1, rem, 0, rem.length - 1);
            rem[rem.length - 1] = 0;
            for (int i = 0; i < rem.length; i++) {
                rem[i] ^= (byte) gfMultiply(gen[i] & 0xFF, factor);
            }
        }
        return rem;
    }

    private static int gfMultiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void drawFunctionPatterns(
            boolean[][] modules, boolean[][] isFunction, int size, int version, int alignCenter) {
        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFunction(modules, isFunction, 6, i, i % 2 == 0);
            setFunction(modules, isFunction, i, 6, i % 2 == 0);
        }
        // Finder patterns + separators (9x9 area clipped to bounds)
        drawFinder(modules, isFunction, size, 3, 3);
        drawFinder(modules, isFunction, size, size - 4, 3);
        drawFinder(modules, isFunction, size, 3, size - 4);
        // Alignment pattern (single center for versions 2..6)
        drawAlignment(modules, isFunction, alignCenter, alignCenter);
        // Reserve format info areas (filled after masking)
        drawFormatBits(modules, isFunction, size, 0);
        // Dark module
        setFunction(modules, isFunction, 4 * version + 9, 8, true);
    }

    private static void drawFinder(boolean[][] modules, boolean[][] isFunction, int size, int cy, int cx) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int y = cy + dy;
                int x = cx + dx;
                if (y >= 0 && y < size && x >= 0 && x < size) {
                    int dist = Math.max(Math.abs(dx), Math.abs(dy));
                    setFunction(modules, isFunction, y, x, dist != 2 && dist != 4);
                }
            }
        }
    }

    private static void drawAlignment(boolean[][] modules, boolean[][] isFunction, int cy, int cx) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunction(modules, isFunction, cy + dy, cx + dx, dist != 1);
            }
        }
    }

    private static void drawFormatBits(boolean[][] modules, boolean[][] isFunction, int size, int mask) {
        int data = (ECC_FORMAT_BITS_L << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        // First copy around top-left finder
        for (int i = 0; i <= 5; i++) {
            setFunction(modules, isFunction, i, 8, ((bits >>> i) & 1) != 0);
        }
        setFunction(modules, isFunction, 7, 8, ((bits >>> 6) & 1) != 0);
        setFunction(modules, isFunction, 8, 8, ((bits >>> 7) & 1) != 0);
        setFunction(modules, isFunction, 8, 7, ((bits >>> 8) & 1) != 0);
        for (int i = 9; i < 15; i++) {
            setFunction(modules, isFunction, 8, 14 - i, ((bits >>> i) & 1) != 0);
        }

        // Second copy along top-right and bottom-left
        for (int i = 0; i < 8; i++) {
            setFunction(modules, isFunction, 8, size - 1 - i, ((bits >>> i) & 1) != 0);
        }
        for (int i = 8; i < 15; i++) {
            setFunction(modules, isFunction, size - 15 + i, 8, ((bits >>> i) & 1) != 0);
        }
    }

    private static void drawCodewords(boolean[][] modules, boolean[][] isFunction, int size, byte[] data) {
        int bitIdx = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vert = 0; vert < size; vert++) {
                boolean upward = (((right + 1) & 2) == 0);
                int y = upward ? (size - 1 - vert) : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!isFunction[y][x]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = ((data[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        modules[y][x] = dark;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] modules, boolean[][] isFunction, int size, int mask) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (isFunction[y][x]) {
                    continue;
                }
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: invert = (x * y) % 2 + (x * y) % 3 == 0; break;
                    case 6: invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                    case 7: invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0; break;
                    default: invert = false;
                }
                if (invert) {
                    modules[y][x] = !modules[y][x];
                }
            }
        }
    }

    private static int computePenalty(boolean[][] modules, int size) {
        int penalty = 0;
        // Rule 1: adjacent same-color runs >= 5
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (modules[y][x] == modules[y][x - 1]) {
                    run++;
                    if (run == 5) penalty += 3;
                    else if (run > 5) penalty += 1;
                } else {
                    run = 1;
                }
            }
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (modules[y][x] == modules[y - 1][x]) {
                    run++;
                    if (run == 5) penalty += 3;
                    else if (run > 5) penalty += 1;
                } else {
                    run = 1;
                }
            }
        }
        // Rule 2: 2x2 same-color blocks
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean c = modules[y][x];
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) {
                    penalty += 3;
                }
            }
        }
        // Rule 4: dark/light balance
        int dark = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (modules[y][x]) dark++;
            }
        }
        int total = size * size;
        int k = Math.abs(dark * 20 - total * 10) / total;
        penalty += k * 10;
        return penalty;
    }

    private static void setFunction(boolean[][] modules, boolean[][] isFunction, int y, int x, boolean dark) {
        modules[y][x] = dark;
        isFunction[y][x] = true;
    }

    public static Bitmap renderBitmap(boolean[][] matrix, int sizePx) {
        if (matrix == null || matrix.length == 0) {
            return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        }
        int modCount = matrix.length;
        int quietZone = 4;
        int totalModules = modCount + quietZone * 2;
        int cellSize = Math.max(1, sizePx / totalModules);
        int finalSize = cellSize * totalModules;

        Bitmap bmp = Bitmap.createBitmap(finalSize, finalSize, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.WHITE);

        Paint paint = new Paint();
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.FILL);
        paint.setAntiAlias(false);

        for (int r = 0; r < modCount; r++) {
            for (int c = 0; c < modCount; c++) {
                if (matrix[r][c]) {
                    int left = (c + quietZone) * cellSize;
                    int top = (r + quietZone) * cellSize;
                    canvas.drawRect(left, top, left + cellSize, top + cellSize, paint);
                }
            }
        }
        return bmp;
    }
}
