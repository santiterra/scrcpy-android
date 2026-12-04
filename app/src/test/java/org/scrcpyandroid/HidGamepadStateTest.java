package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.scrcpy.HidGamepadState;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HidGamepadStateTest {

    private static int le16(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    @Test
    public void neutralReportUsesCenteredSticks() {
        HidGamepadState state = new HidGamepadState();
        byte[] report = state.buildReport();

        assertEquals(15, report.length);
        assertEquals(0x8000, le16(report, 0));
        assertEquals(0x8000, le16(report, 2));
        assertEquals(0x8000, le16(report, 4));
        assertEquals(0x8000, le16(report, 6));
        assertEquals(0, le16(report, 8));
        assertEquals(0, le16(report, 10));
        assertEquals(0, le16(report, 12));
        assertEquals(0, report[14]);
    }

    @Test
    public void sticksCoverFullRange() {
        HidGamepadState state = new HidGamepadState();
        state.setLeftStick(-1f, 1f);
        state.setRightStick(1f, -1f);
        byte[] report = state.buildReport();

        assertEquals(0, le16(report, 0));
        assertEquals(65535, le16(report, 2));
        assertEquals(65535, le16(report, 4));
        assertEquals(0, le16(report, 6));
    }

    @Test
    public void triggersCoverFullRange() {
        HidGamepadState state = new HidGamepadState();
        state.setTriggers(1f, 0.5f);
        byte[] report = state.buildReport();

        assertEquals(32767, le16(report, 8));
        assertEquals(Math.round(0.5f * 32767f), le16(report, 10));
    }

    @Test
    public void buttonsAndHatAreEncoded() {
        HidGamepadState state = new HidGamepadState();
        state.setButton(HidGamepadState.BTN_SOUTH, true);
        state.setButton(HidGamepadState.BTN_START, true);
        state.setButton(HidGamepadState.BTN_DPAD_UP, true);
        state.setButton(HidGamepadState.BTN_DPAD_LEFT, true);

        byte[] report = state.buildReport();

        assertEquals(HidGamepadState.BTN_SOUTH | HidGamepadState.BTN_START, le16(report, 12));
        assertEquals(8, report[14]); // up-left
    }

    @Test
    public void dpadBitsAbove16BitsNeverLeakIntoButtonWord() {
        HidGamepadState state = new HidGamepadState();
        state.setButton(HidGamepadState.BTN_DPAD_UP, true);
        state.setButton(HidGamepadState.BTN_DPAD_DOWN, true);
        state.setButton(HidGamepadState.BTN_DPAD_LEFT, true);
        state.setButton(HidGamepadState.BTN_DPAD_RIGHT, true);

        byte[] report = state.buildReport();
        assertEquals(0, le16(report, 12));

        state.setButton(HidGamepadState.BTN_GUIDE, true);
        report = state.buildReport();
        assertEquals(HidGamepadState.BTN_GUIDE, le16(report, 12));
    }

    @Test
    public void allEightHatDirectionsAndNeutralAreEncoded() {
        HidGamepadState state = new HidGamepadState();

        // Neutral
        assertEquals(0, state.buildReport()[14]);

        // 1=Up, 2=Up-Right, 3=Right, 4=Down-Right, 5=Down, 6=Down-Left, 7=Left, 8=Up-Left
        float[][] hatVectors = {
                {0f, -1f},   // 1: Up
                {1f, -1f},   // 2: Up-Right
                {1f, 0f},    // 3: Right
                {1f, 1f},    // 4: Down-Right
                {0f, 1f},    // 5: Down
                {-1f, 1f},   // 6: Down-Left
                {-1f, 0f},   // 7: Left
                {-1f, -1f},  // 8: Up-Left
        };
        for (int i = 0; i < hatVectors.length; i++) {
            state.reset();
            state.setHat(hatVectors[i][0], hatVectors[i][1]);
            assertEquals("Hat direction " + (i + 1), i + 1, state.buildReport()[14]);
        }

        // Same 8 directions via D-pad button masks.
        int[] dpadMasks = {
                HidGamepadState.BTN_DPAD_UP,
                HidGamepadState.BTN_DPAD_UP | HidGamepadState.BTN_DPAD_RIGHT,
                HidGamepadState.BTN_DPAD_RIGHT,
                HidGamepadState.BTN_DPAD_DOWN | HidGamepadState.BTN_DPAD_RIGHT,
                HidGamepadState.BTN_DPAD_DOWN,
                HidGamepadState.BTN_DPAD_DOWN | HidGamepadState.BTN_DPAD_LEFT,
                HidGamepadState.BTN_DPAD_LEFT,
                HidGamepadState.BTN_DPAD_UP | HidGamepadState.BTN_DPAD_LEFT,
        };
        for (int i = 0; i < dpadMasks.length; i++) {
            state.reset();
            state.setButton(dpadMasks[i], true);
            byte[] report = state.buildReport();
            assertEquals("D-pad direction " + (i + 1), i + 1, report[14]);
            assertEquals(0, le16(report, 12));
        }
    }

    @Test
    public void resetClearsAllState() {
        HidGamepadState state = new HidGamepadState();
        state.setLeftStick(-1f, 1f);
        state.setRightStick(0.8f, -0.7f);
        state.setTriggers(0.9f, 0.4f);
        state.setButton(HidGamepadState.BTN_SOUTH | HidGamepadState.BTN_DPAD_RIGHT, true);
        state.setHat(1f, -1f);

        state.reset();
        byte[] report = state.buildReport();

        assertEquals(0x8000, le16(report, 0));
        assertEquals(0x8000, le16(report, 2));
        assertEquals(0x8000, le16(report, 4));
        assertEquals(0x8000, le16(report, 6));
        assertEquals(0, le16(report, 8));
        assertEquals(0, le16(report, 10));
        assertEquals(0, le16(report, 12));
        assertEquals(0, report[14]);
        assertEquals(0, state.getButtons());
        assertEquals(0f, state.getHatX(), 0.0001f);
        assertEquals(0f, state.getHatY(), 0.0001f);
    }

    @Test
    public void outOfRangeAxesTriggersAndHatAreClamped() {
        HidGamepadState state = new HidGamepadState();
        state.setLeftStick(-2.5f, 3.0f);
        state.setRightStick(4.0f, -1.5f);
        state.setTriggers(-0.5f, 2.0f);
        state.setHat(-2.0f, 3.0f);

        byte[] report = state.buildReport();
        assertEquals(0, le16(report, 0));
        assertEquals(65535, le16(report, 2));
        assertEquals(65535, le16(report, 4));
        assertEquals(0, le16(report, 6));
        assertEquals(0, le16(report, 8));
        assertEquals(32767, le16(report, 10));
        assertEquals(-1f, state.getHatX(), 0.0001f);
        assertEquals(1f, state.getHatY(), 0.0001f);
    }

    @Test
    public void reportDescriptorLooksLikeAValidGamepad() {
        assertTrue(HidGamepadState.REPORT_DESCRIPTOR.length > 50);
        // Usage Page (Generic Desktop) + Usage (Gamepad)
        assertEquals(0x05, HidGamepadState.REPORT_DESCRIPTOR[0]);
        assertEquals(0x01, HidGamepadState.REPORT_DESCRIPTOR[1]);
        assertEquals(0x09, HidGamepadState.REPORT_DESCRIPTOR[2]);
        assertEquals(0x05, HidGamepadState.REPORT_DESCRIPTOR[3]);
        // Contains Output Report opcode (0x91, 0x02) for rumble
        boolean hasOutputReport = false;
        for (int i = 0; i < HidGamepadState.REPORT_DESCRIPTOR.length - 1; i++) {
            if (HidGamepadState.REPORT_DESCRIPTOR[i] == (byte) 0x91
                    && HidGamepadState.REPORT_DESCRIPTOR[i + 1] == 0x02) {
                hasOutputReport = true;
                break;
            }
        }
        assertTrue(hasOutputReport);
    }

    @Test
    public void parseRumbleOutputHandlesStandardAndXboxPackets() {
        int[] empty = HidGamepadState.parseRumbleOutput(null);
        assertEquals(0, empty[0]);
        assertEquals(0, empty[1]);

        int[] twoByte = HidGamepadState.parseRumbleOutput(new byte[]{(byte) 200, (byte) 80});
        assertEquals(200, twoByte[0]);
        assertEquals(80, twoByte[1]);

        int[] xbox = HidGamepadState.parseRumbleOutput(new byte[]{0x00, 0x08, 0x00, (byte) 255, 0x40, 0x00, 0x00, 0x00});
        assertEquals(255, xbox[0]);
        assertEquals(64, xbox[1]);

        int[] single = HidGamepadState.parseRumbleOutput(new byte[]{0x55});
        assertEquals(0x55, single[0]);
        assertEquals(0x55, single[1]);

        int[] stop = HidGamepadState.parseRumbleOutput(new byte[]{0, 0});
        assertEquals(0, stop[0]);
        assertEquals(0, stop[1]);
    }
}
