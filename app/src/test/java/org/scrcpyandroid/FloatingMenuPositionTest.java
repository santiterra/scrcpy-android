package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.ui.FloatingMenuPosition;

import static org.junit.Assert.*;

public class FloatingMenuPositionTest {

    @Test
    public void testClampX() {
        float res = FloatingMenuPosition.clampX(10f, 0, 0, 1000, 50, 10);
        assertEquals(10f, res, 0.001f);

        // below min
        res = FloatingMenuPosition.clampX(-50f, 10, 10, 1000, 50, 10);
        assertEquals(20f, res, 0.001f); // insetLeft (10) + margin (10) = 20

        // above max
        res = FloatingMenuPosition.clampX(2000f, 10, 10, 1000, 50, 10);
        assertEquals(930f, res, 0.001f); // 1000 - 10 - 50 - 10 = 930
    }

    @Test
    public void testClampY() {
        float res = FloatingMenuPosition.clampY(500f, 20, 20, 2000, 50, 10);
        assertEquals(500f, res, 0.001f);

        res = FloatingMenuPosition.clampY(-100f, 20, 20, 2000, 50, 10);
        assertEquals(30f, res, 0.001f); // 20 + 10
    }

    @Test
    public void testSnapToEnd() {
        // parent 1000, btn 50, inset 0
        // left boundary 0, right boundary 950, midpoint (0 + 950 + 50) / 2 = 500
        assertFalse(FloatingMenuPosition.snapToEnd(400f, 0, 0, 1000, 50));
        assertTrue(FloatingMenuPosition.snapToEnd(600f, 0, 0, 1000, 50));
    }

    @Test
    public void testSnappedX() {
        float left = FloatingMenuPosition.snappedX(false, 10, 10, 1000, 50, 10);
        assertEquals(20f, left, 0.001f);

        float right = FloatingMenuPosition.snappedX(true, 10, 10, 1000, 50, 10);
        assertEquals(930f, right, 0.001f);
    }

    @Test
    public void testFractionRoundTrip() {
        int insetTop = 10;
        int insetBottom = 10;
        int parentH = 1000;
        int btnH = 50;
        int margin = 10;

        float y = 500f;
        float frac = FloatingMenuPosition.yToFraction(y, insetTop, insetBottom, parentH, btnH, margin);
        float roundTripY = FloatingMenuPosition.fractionToY(frac, insetTop, insetBottom, parentH, btnH, margin);
        assertEquals(y, roundTripY, 0.001f);
    }

    @Test
    public void testEdgeCases() {
        // Small parent where min > max
        float clamped = FloatingMenuPosition.clampX(50f, 100, 100, 200, 50, 10);
        assertEquals(110f, clamped, 0.001f);

        float frac = FloatingMenuPosition.yToFraction(50f, 100, 100, 200, 50, 10);
        assertEquals(0f, frac, 0.001f);
    }
}
