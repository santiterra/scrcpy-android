package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.scrcpy.GamepadController;
import org.scrcpyandroid.scrcpy.GamepadSlotManager;
import org.scrcpyandroid.scrcpy.HidGamepadState;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GamepadMultiSlotTest {

    @Test
    public void testGamepadSlotManagerAssignmentAndRelease() {
        GamepadSlotManager manager = new GamepadSlotManager();
        assertEquals(0, manager.getActiveCount());

        // Assign first device
        int hid1 = manager.assignSlot(100);
        assertEquals(3, hid1);
        assertEquals(3, manager.getHidId(100));
        assertEquals(100, manager.getDeviceIdForHid(3));
        assertEquals(1, manager.getActiveCount());

        // Reassigning same device returns same slot
        assertEquals(3, manager.assignSlot(100));
        assertEquals(1, manager.getActiveCount());

        // Assign devices up to max slots (4 slots: 3, 4, 5, 6)
        int hid2 = manager.assignSlot(101);
        int hid3 = manager.assignSlot(102);
        int hid4 = manager.assignSlot(103);

        assertEquals(4, hid2);
        assertEquals(5, hid3);
        assertEquals(6, hid4);
        assertEquals(4, manager.getActiveCount());

        // 5th device should be rejected (-1)
        assertEquals(-1, manager.assignSlot(104));

        // Release device 101 (slot 4)
        assertEquals(4, manager.releaseDevice(101));
        assertEquals(3, manager.getActiveCount());
        assertEquals(-1, manager.getHidId(101));

        // Assigning new device 105 should reuse freed slot 4
        assertEquals(4, manager.assignSlot(105));
        assertEquals(4, manager.getActiveCount());

        // Release all
        List<Integer> released = manager.releaseAll();
        assertEquals(4, released.size());
        assertEquals(0, manager.getActiveCount());
        assertEquals(-1, manager.getHidId(100));
    }

    @Test
    public void testDeadzoneApplication() {
        // Deadzone 0.04f (4%)
        float dz = 0.04f;
        // Inside deadzone -> 0
        assertEquals(0f, GamepadController.applyDeadzone(0.02f, dz), 0.0001f);
        assertEquals(0f, GamepadController.applyDeadzone(-0.03f, dz), 0.0001f);
        assertEquals(0f, GamepadController.applyDeadzone(0f, dz), 0.0001f);

        // Outside deadzone -> scaled smoothly
        // value 1.0 -> 1.0
        assertEquals(1f, GamepadController.applyDeadzone(1.0f, dz), 0.0001f);
        assertEquals(-1f, GamepadController.applyDeadzone(-1.0f, dz), 0.0001f);

        // Edge of deadzone -> 0
        assertEquals(0f, GamepadController.applyDeadzone(0.04f, dz), 0.0001f);
    }

    @Test
    public void testToolbarComboShortcut() {
        // shouldFireCombo(boolean startDown, boolean selectDown, long holdMs)
        // Requires both down and hold >= 600ms
        assertFalse(GamepadController.shouldFireCombo(true, false, 700L));
        assertFalse(GamepadController.shouldFireCombo(false, true, 700L));
        assertFalse(GamepadController.shouldFireCombo(true, true, 500L));
        assertTrue(GamepadController.shouldFireCombo(true, true, 600L));
        assertTrue(GamepadController.shouldFireCombo(true, true, 1000L));
    }

    @Test
    public void testHidRumbleOutputParsing() {
        // Null or empty
        assertArrayEquals(new int[]{0, 0}, HidGamepadState.parseRumbleOutput(null));
        assertArrayEquals(new int[]{0, 0}, HidGamepadState.parseRumbleOutput(new byte[0]));

        // 1-byte rumble
        assertArrayEquals(new int[]{120, 120}, HidGamepadState.parseRumbleOutput(new byte[]{(byte) 120}));

        // 2-byte rumble (left, right)
        assertArrayEquals(new int[]{50, 200}, HidGamepadState.parseRumbleOutput(new byte[]{(byte) 50, (byte) 200}));

        // Xbox 360 8-byte rumble packet (type 0x00, len 0x08, reserved, left, right, ...)
        byte[] xboxPacket = new byte[]{0x00, 0x08, 0x00, (byte) 150, (byte) 255, 0x00, 0x00, 0x00};
        assertArrayEquals(new int[]{150, 255}, HidGamepadState.parseRumbleOutput(xboxPacket));
    }
}
