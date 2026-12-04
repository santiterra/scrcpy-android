package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.UsbSenderProfilesStore;
import org.scrcpyandroid.ui.PipHelper;

import static org.junit.Assert.*;

public class PipAndProfileTest {

    @Test
    public void testClampAspectRatio() {
        // Normal 16:9
        int[] r1 = PipHelper.clampAspectRatio(1920, 1080);
        assertEquals(1920, r1[0]);
        assertEquals(1080, r1[1]);

        // Too tall (e.g. 500x2000 -> ratio 0.25 < 0.42)
        int[] r2 = PipHelper.clampAspectRatio(500, 2000);
        assertEquals(420, r2[0]);
        assertEquals(1000, r2[1]);

        // Too wide (e.g. 3000x1000 -> ratio 3.0 > 2.38)
        int[] r3 = PipHelper.clampAspectRatio(3000, 1000);
        assertEquals(2380, r3[0]);
        assertEquals(1000, r3[1]);

        // Invalid
        int[] r4 = PipHelper.clampAspectRatio(0, 0);
        assertEquals(16, r4[0]);
        assertEquals(9, r4[1]);
    }

    @Test
    public void testProfileResolver() {
        assertEquals(2, UsbSenderProfilesStore.resolveInt(2, 0));
        assertEquals(0, UsbSenderProfilesStore.resolveInt(-1, 0));

        assertTrue(UsbSenderProfilesStore.resolveBoolean(Boolean.TRUE, false));
        assertFalse(UsbSenderProfilesStore.resolveBoolean(Boolean.FALSE, true));
        assertTrue(UsbSenderProfilesStore.resolveBoolean(null, true));
        assertFalse(UsbSenderProfilesStore.resolveBoolean(null, false));

        assertEquals("custom", UsbSenderProfilesStore.resolveString("custom", "global"));
        assertEquals("global", UsbSenderProfilesStore.resolveString(null, "global"));
    }
}
