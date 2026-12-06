package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.wifi.QrCodeGenerator;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class QrCodeGeneratorTest {

    @Test
    public void testFormatAdbPairingPayload() {
        String payload = QrCodeGenerator.formatAdbPairingPayload("studio-12345", "pass-abc");
        assertEquals("WIFI:T:ADB;S:studio-12345;P:pass-abc;;", payload);
    }

    @Test
    public void testEncodeAdbPairingMatrixGeometry() {
        String payload = QrCodeGenerator.formatAdbPairingPayload("scrcpy-ab12cd34", "xy98zw76");
        boolean[][] matrix = QrCodeGenerator.encode(payload);
        assertNotNull(matrix);
        int size = matrix.length;
        // Version 3 is 29x29, Version 4 is 33x33 (standard ADB QR payload is ~42 bytes -> v3)
        assertTrue("Expected at least version 2 (25x25)", size >= 25);
        assertEquals("QR matrix must be square", size, matrix[0].length);
        assertEquals("QR size must follow 4*v + 17", 0, (size - 17) % 4);

        // Verify top-left, top-right, bottom-left 7x7 finder outer ring and 3x3 center
        verifyFinder(matrix, 0, 0);
        verifyFinder(matrix, 0, size - 7);
        verifyFinder(matrix, size - 7, 0);

        // Verify timing patterns alternate on row 6 and col 6 between separators
        for (int i = 8; i < size - 8; i++) {
            boolean expected = (i % 2 == 0);
            assertEquals("Row 6 timing at " + i, expected, matrix[6][i]);
            assertEquals("Col 6 timing at " + i, expected, matrix[i][6]);
        }

        // Verify dark module at (size - 8, 8)
        assertTrue("Dark module must be set", matrix[size - 8][8]);
    }

    @Test
    public void testEncodeIsDeterministicAcrossVersions() {
        String shortPayload = "WIFI:T:ADB;S:a;P:b;;"; // Version 2 (25x25)
        boolean[][] m1 = QrCodeGenerator.encode(shortPayload);
        boolean[][] m2 = QrCodeGenerator.encode(shortPayload);
        assertEquals(25, m1.length);
        for (int r = 0; r < m1.length; r++) {
            assertArrayEquals(m1[r], m2[r]);
        }

        // Longer payload -> higher version (v4/v5/v6)
        String longPayload = "WIFI:T:ADB;S:scrcpy-android-very-long-service-name-123456;P:passphrase-0123456789;;";
        boolean[][] large = QrCodeGenerator.encode(longPayload);
        assertTrue("Long payload should select larger QR version", large.length > m1.length);
        assertEquals(large.length, large[0].length);
    }

    private static void verifyFinder(boolean[][] m, int top, int left) {
        for (int r = 0; r < 7; r++) {
            for (int c = 0; c < 7; c++) {
                boolean border = r == 0 || r == 6 || c == 0 || c == 6;
                boolean center = r >= 2 && r <= 4 && c >= 2 && c <= 4;
                boolean expected = border || center;
                if (expected) {
                    assertTrue("Finder dark at (" + (top + r) + "," + (left + c) + ")", m[top + r][left + c]);
                } else {
                    assertFalse("Finder light at (" + (top + r) + "," + (left + c) + ")", m[top + r][left + c]);
                }
            }
        }
    }
}
