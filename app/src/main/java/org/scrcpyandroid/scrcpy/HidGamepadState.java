package org.scrcpyandroid.scrcpy;

/**
 * State and HID report for the virtual gamepad created on the target. The
 * descriptor and the 15-byte report are the ones used by scrcpy 5.
 */
public final class HidGamepadState {

    public static final int HID_ID = 3;
    public static final int MAX_SLOTS = 4;
    public static final int VENDOR_ID = 0x045E; // Microsoft
    public static final int PRODUCT_ID = 0x028E; // Xbox 360 pad
    public static final String NAME = "Microsoft X-Box 360 Pad";

    public static final int BTN_SOUTH = 0x0001;
    public static final int BTN_EAST = 0x0002;
    public static final int BTN_WEST = 0x0008;
    public static final int BTN_NORTH = 0x0010;
    public static final int BTN_BACK = 0x0400;
    public static final int BTN_GUIDE = 0x1000;
    public static final int BTN_START = 0x0800;
    public static final int BTN_LEFT_STICK = 0x2000;
    public static final int BTN_RIGHT_STICK = 0x4000;
    public static final int BTN_LEFT_SHOULDER = 0x0040;
    public static final int BTN_RIGHT_SHOULDER = 0x0080;

    // D-pad is encoded as a hat switch, not as button bits.
    public static final int BTN_DPAD_UP = 0x10000;
    public static final int BTN_DPAD_DOWN = 0x20000;
    public static final int BTN_DPAD_LEFT = 0x40000;
    public static final int BTN_DPAD_RIGHT = 0x80000;

    public static final byte[] REPORT_DESCRIPTOR = new byte[]{
            // Usage Page (Generic Desktop), Usage (Gamepad)
            0x05, 0x01, 0x09, 0x05,
            // Collection (Application), Collection (Physical)
            (byte) 0xA1, 0x01, (byte) 0xA1, 0x00,
            // 4 axes: X, Y, Rx, Ry (0..65535)
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34,
            0x15, 0x00,
            0x27, (byte) 0xFF, (byte) 0xFF, 0x00, 0x00,
            0x75, 0x10, (byte) 0x95, 0x04, (byte) 0x81, 0x02,
            // 2 triggers: Z, Rz (0..32767)
            0x05, 0x01, 0x09, 0x32, 0x09, 0x35,
            0x15, 0x00, 0x26, (byte) 0xFF, 0x7F,
            0x75, 0x10, (byte) 0x95, 0x02, (byte) 0x81, 0x02,
            // 16 buttons
            0x05, 0x09, 0x19, 0x01, 0x29, 0x10,
            0x15, 0x00, 0x25, 0x01,
            (byte) 0x95, 0x10, 0x75, 0x01, (byte) 0x81, 0x02,
            // Hat switch (D-pad): 1..8, null 0
            0x05, 0x01, 0x09, 0x39,
            0x15, 0x01, 0x25, 0x08,
            0x75, 0x04, (byte) 0x95, 0x01, (byte) 0x81, 0x42,
            // 4-bit padding to byte boundary
            0x75, 0x04, (byte) 0x95, 0x01, (byte) 0x81, 0x03,
            // Output report: 2-byte rumble (left/heavy, right/light motor 0..255)
            0x05, 0x0F, 0x09, (byte) 0x97,
            0x15, 0x00, 0x26, (byte) 0xFF, 0x00,
            0x75, 0x08, (byte) 0x95, 0x02, (byte) 0x91, 0x02,
            // End collections
            (byte) 0xC0, (byte) 0xC0
    };

    /**
     * Parses a UHID rumble output report into {@code [leftMotor, rightMotor]} in {@code [0, 255]}.
     * Supports standard 2-byte rumble payloads and 8-byte Xbox 360 rumble packets.
     */
    public static int[] parseRumbleOutput(byte[] data) {
        if (data == null || data.length == 0) {
            return new int[]{0, 0};
        }
        if (data.length >= 8 && data[0] == 0x00 && data[1] == 0x08) {
            return new int[]{data[3] & 0xFF, data[4] & 0xFF};
        }
        if (data.length >= 2) {
            return new int[]{data[0] & 0xFF, data[1] & 0xFF};
        }
        int amp = data[0] & 0xFF;
        return new int[]{amp, amp};
    }

    private int buttons;
    private int leftX = 32768;
    private int leftY = 32768;
    private int rightX = 32768;
    private int rightY = 32768;
    private int leftTrigger;
    private int rightTrigger;
    private float hatX;
    private float hatY;

    public void reset() {
        buttons = 0;
        leftX = 32768;
        leftY = 32768;
        rightX = 32768;
        rightY = 32768;
        leftTrigger = 0;
        rightTrigger = 0;
        hatX = 0;
        hatY = 0;
    }

    public void setButton(int mask, boolean pressed) {
        if (pressed) {
            buttons |= mask;
        } else {
            buttons &= ~mask;
        }
    }

    public void setHat(float x, float y) {
        hatX = clamp(x);
        hatY = clamp(y);
    }

    public void setLeftStick(float x, float y) {
        leftX = axisToUnsigned(x);
        leftY = axisToUnsigned(y);
    }

    public void setRightStick(float x, float y) {
        rightX = axisToUnsigned(x);
        rightY = axisToUnsigned(y);
    }

    public void setTriggers(float left, float right) {
        leftTrigger = triggerToValue(left);
        rightTrigger = triggerToValue(right);
    }

    public byte[] buildReport() {
        byte[] report = new byte[15];
        putShortLittleEndian(report, 0, leftX);
        putShortLittleEndian(report, 2, leftY);
        putShortLittleEndian(report, 4, rightX);
        putShortLittleEndian(report, 6, rightY);
        putShortLittleEndian(report, 8, leftTrigger);
        putShortLittleEndian(report, 10, rightTrigger);
        putShortLittleEndian(report, 12, buttons & 0xFFFF);
        report[14] = (byte) hatValue();
        return report;
    }

    public int getButtons() {
        return buttons;
    }

    public float getLeftX() {
        return (leftX / 32767.5f) - 1f;
    }

    public float getLeftY() {
        return (leftY / 32767.5f) - 1f;
    }

    public float getRightX() {
        return (rightX / 32767.5f) - 1f;
    }

    public float getRightY() {
        return (rightY / 32767.5f) - 1f;
    }

    public float getLeftTrigger() {
        return leftTrigger / 32767f;
    }

    public float getRightTrigger() {
        return rightTrigger / 32767f;
    }

    public float getHatX() {
        return hatX;
    }

    public float getHatY() {
        return hatY;
    }

    private int hatValue() {
        boolean up = hatY < -0.5f || (buttons & BTN_DPAD_UP) != 0;
        boolean down = hatY > 0.5f || (buttons & BTN_DPAD_DOWN) != 0;
        boolean left = hatX < -0.5f || (buttons & BTN_DPAD_LEFT) != 0;
        boolean right = hatX > 0.5f || (buttons & BTN_DPAD_RIGHT) != 0;

        if (up) {
            if (left) {
                return 8;
            }
            if (right) {
                return 2;
            }
            return 1;
        }
        if (down) {
            if (left) {
                return 6;
            }
            if (right) {
                return 4;
            }
            return 5;
        }
        if (left) {
            return 7;
        }
        if (right) {
            return 3;
        }
        return 0;
    }

    private static float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }

    /** Android joystick axis [-1,1] -> HID unsigned [0,65535]. */
    private static int axisToUnsigned(float value) {
        float clamped = clamp(value);
        return Math.round((clamped + 1f) * 32767.5f);
    }

    /** Android trigger [0,1] -> HID [0,32767]. */
    private static int triggerToValue(float value) {
        float clamped = Math.max(0f, Math.min(1f, value));
        return Math.round(clamped * 32767f);
    }

    private static void putShortLittleEndian(byte[] buffer, int offset, int value) {
        buffer[offset] = (byte) value;
        buffer[offset + 1] = (byte) (value >>> 8);
    }
}
