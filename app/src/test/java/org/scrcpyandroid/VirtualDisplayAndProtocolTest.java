package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.scrcpy.ControlWriter;
import org.scrcpyandroid.scrcpy.ScrcpySession;
import org.scrcpyandroid.scrcpy.VirtualDisplaySpec;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VirtualDisplayAndProtocolTest {

    @Test
    public void virtualDisplaySpecAlignsTo8AndCapsByMaxSize() {
        assertEquals("1920x1080/320", VirtualDisplaySpec.computeSpec(1920, 1080, 320, 0));
        // 2400x1080 capped at 1280 -> 1280x576 (already multiple of 8)
        assertEquals("1280x576/420", VirtualDisplaySpec.computeSpec(2400, 1080, 420, 1280));
        // Portrait capped at 1024 -> 1080x2340 -> w=473 -> aligned up to 480
        assertEquals("480x1024/640", VirtualDisplaySpec.computeSpec(1080, 2340, 999, 1024));
        // Minimum size & DPI floor
        assertEquals("256x256/120", VirtualDisplaySpec.computeSpec(100, 100, 80, 0));
    }

    @Test
    public void encodeStartAppUsesOneByteUnsignedLengthPrefix() {
        String pkg = "com.example.game";
        byte[] packet = ControlWriter.encodeStartApp(pkg);
        assertEquals(ControlWriter.TYPE_START_APP, packet[0] & 0xFF);
        int len = packet[1] & 0xFF;
        assertEquals(pkg.length(), len);
        assertEquals(2 + len, packet.length);
        assertEquals(pkg, new String(packet, 2, len, StandardCharsets.UTF_8));
    }

    @Test
    public void encodeResizeDisplayEncodesTwoUnsignedShorts() {
        byte[] packet = ControlWriter.encodeResizeDisplay(1920, 1080);
        assertEquals(5, packet.length);
        ByteBuffer b = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN);
        assertEquals(ControlWriter.TYPE_RESIZE_DISPLAY, b.get() & 0xFF);
        assertEquals(1920, b.getShort() & 0xFFFF);
        assertEquals(1080, b.getShort() & 0xFFFF);
    }

    @Test
    public void parseListAppsOutputExtractsUserAndSystemApps() {
        String output = "List of apps:\n"
                + " * YouTube                         com.google.android.youtube\n"
                + " - Settings                        com.android.settings\n"
                + " * My Game HD                      org.example.mygame\n"
                + "   \n";
        List<ScrcpySession.RemoteApp> apps = ScrcpySession.parseListAppsOutput(output);
        assertEquals(3, apps.size());
        assertEquals("YouTube", apps.get(0).name);
        assertEquals("com.google.android.youtube", apps.get(0).packageName);
        assertFalse(apps.get(0).system);

        assertEquals("Settings", apps.get(1).name);
        assertEquals("com.android.settings", apps.get(1).packageName);
        assertTrue(apps.get(1).system);

        assertEquals("My Game HD", apps.get(2).name);
        assertEquals("org.example.mygame", apps.get(2).packageName);
        assertFalse(apps.get(2).system);
    }
}
