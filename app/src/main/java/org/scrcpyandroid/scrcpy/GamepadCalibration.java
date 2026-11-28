package org.scrcpyandroid.scrcpy;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Per-controller button/trigger/stick mapping and analog calibration.
 *
 * <p>Stores both custom physical-to-virtual control assignments (buttons,
 * D-pad, triggers, sticks) and analog calibration (stick rest centers, axis
 * polarity, trigger rest/full travel). Any control left unset falls back to
 * automatic detection in {@link GamepadController}.</p>
 */
public final class GamepadCalibration {

    private static final String PREFS = "scrcpy_gamepad_cal";

    /** All mappable logical controls on the virtual Xbox 360 gamepad. */
    public enum Control {
        BTN_A("btn_a", HidGamepadState.BTN_SOUTH, Kind.BUTTON),
        BTN_B("btn_b", HidGamepadState.BTN_EAST, Kind.BUTTON),
        BTN_X("btn_x", HidGamepadState.BTN_WEST, Kind.BUTTON),
        BTN_Y("btn_y", HidGamepadState.BTN_NORTH, Kind.BUTTON),
        BTN_LB("btn_lb", HidGamepadState.BTN_LEFT_SHOULDER, Kind.BUTTON),
        BTN_RB("btn_rb", HidGamepadState.BTN_RIGHT_SHOULDER, Kind.BUTTON),
        TRIGGER_LT("trig_lt", 0, Kind.TRIGGER),
        TRIGGER_RT("trig_rt", 0, Kind.TRIGGER),
        STICK_LEFT_X("stick_lx", 0, Kind.STICK),
        STICK_LEFT_Y("stick_ly", 0, Kind.STICK),
        BTN_L3("btn_l3", HidGamepadState.BTN_LEFT_STICK, Kind.BUTTON),
        STICK_RIGHT_X("stick_rx", 0, Kind.STICK),
        STICK_RIGHT_Y("stick_ry", 0, Kind.STICK),
        BTN_R3("btn_r3", HidGamepadState.BTN_RIGHT_STICK, Kind.BUTTON),
        BTN_START("btn_start", HidGamepadState.BTN_START, Kind.BUTTON),
        BTN_SELECT("btn_select", HidGamepadState.BTN_BACK, Kind.BUTTON),
        BTN_GUIDE("btn_guide", HidGamepadState.BTN_GUIDE, Kind.BUTTON),
        DPAD_UP("dpad_up", HidGamepadState.BTN_DPAD_UP, Kind.DPAD),
        DPAD_DOWN("dpad_down", HidGamepadState.BTN_DPAD_DOWN, Kind.DPAD),
        DPAD_LEFT("dpad_left", HidGamepadState.BTN_DPAD_LEFT, Kind.DPAD),
        DPAD_RIGHT("dpad_right", HidGamepadState.BTN_DPAD_RIGHT, Kind.DPAD);

        public enum Kind {
            BUTTON,
            DPAD,
            TRIGGER,
            STICK
        }

        public final String prefKey;
        public final int hidBit;
        public final Kind kind;

        Control(String prefKey, int hidBit, Kind kind) {
            this.prefKey = prefKey;
            this.hidBit = hidBit;
            this.kind = kind;
        }

        public boolean isDigitalControl() {
            return kind == Kind.BUTTON || kind == Kind.DPAD;
        }
    }

    /** A physical input bound to a digital button or D-pad direction. */
    public static final class Binding {
        public static final int TYPE_KEY = 1;
        public static final int TYPE_AXIS_POS = 2;
        public static final int TYPE_AXIS_NEG = 3;

        public final int type;
        public final int code;

        private Binding(int type, int code) {
            this.type = type;
            this.code = code;
        }

        public static Binding key(int keyCode) {
            return new Binding(TYPE_KEY, keyCode);
        }

        public static Binding axis(int axis, boolean positive) {
            return new Binding(positive ? TYPE_AXIS_POS : TYPE_AXIS_NEG, axis);
        }

        public String serialize() {
            switch (type) {
                case TYPE_KEY:
                    return "k:" + code;
                case TYPE_AXIS_POS:
                    return "a+:" + code;
                case TYPE_AXIS_NEG:
                    return "a-:" + code;
                default:
                    return "";
            }
        }

        public static Binding parse(String raw) {
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            try {
                if (raw.startsWith("k:")) {
                    return key(Integer.parseInt(raw.substring(2)));
                }
                if (raw.startsWith("a+:")) {
                    return axis(Integer.parseInt(raw.substring(3)), true);
                }
                if (raw.startsWith("a-:")) {
                    return axis(Integer.parseInt(raw.substring(3)), false);
                }
            } catch (NumberFormatException ignored) {
                return null;
            }
            return null;
        }

        public String describe() {
            switch (type) {
                case TYPE_KEY:
                    return formatKeyCode(code);
                case TYPE_AXIS_POS:
                    return formatAxis(code) + " +";
                case TYPE_AXIS_NEG:
                    return formatAxis(code) + " −";
                default:
                    return "";
            }
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Binding)) return false;
            Binding other = (Binding) o;
            return type == other.type && code == other.code;
        }

        @Override
        public int hashCode() {
            return 31 * type + code;
        }
    }

    public float leftCenterX;
    public float leftCenterY;
    public float rightCenterX;
    public float rightCenterY;

    public float leftTriggerRest;
    public float leftTriggerFull = 1f;
    public float rightTriggerRest;
    public float rightTriggerFull = 1f;

    /** -1 means "use automatic detection". */
    public int leftXAxis = -1;
    public int leftYAxis = -1;
    public int rightXAxis = -1;
    public int rightYAxis = -1;
    public boolean leftXInverted;
    public boolean leftYInverted;
    public boolean rightXInverted;
    public boolean rightYInverted;

    public int leftTriggerAxis = -1;
    public int rightTriggerAxis = -1;
    /** Optional digital keycode fallback for triggers (-1 = unset). */
    public int leftTriggerKeyCode = -1;
    public int rightTriggerKeyCode = -1;

    private final EnumMap<Control, Binding> bindings = new EnumMap<>(Control.class);

    public static String keyOf(InputDevice device) {
        if (device == null) {
            return "default";
        }
        String name = device.getName() == null ? "unknown" : device.getName();
        return device.getVendorId() + ":" + device.getProductId() + ":"
                + name.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static String key(String deviceKey, String field) {
        return deviceKey + "." + field;
    }

    public Binding getBinding(Control control) {
        return bindings.get(control);
    }

    public void setBinding(Control control, Binding binding) {
        if (control == null || !control.isDigitalControl()) {
            return;
        }
        if (binding == null) {
            bindings.remove(control);
        } else {
            bindings.put(control, binding);
        }
    }

    public void clearControl(Control control) {
        if (control == null) {
            return;
        }
        if (control.isDigitalControl()) {
            bindings.remove(control);
            return;
        }
        switch (control) {
            case TRIGGER_LT:
                leftTriggerAxis = -1;
                leftTriggerKeyCode = -1;
                leftTriggerRest = 0f;
                leftTriggerFull = 1f;
                break;
            case TRIGGER_RT:
                rightTriggerAxis = -1;
                rightTriggerKeyCode = -1;
                rightTriggerRest = 0f;
                rightTriggerFull = 1f;
                break;
            case STICK_LEFT_X:
                leftXAxis = -1;
                leftCenterX = 0f;
                leftXInverted = false;
                break;
            case STICK_LEFT_Y:
                leftYAxis = -1;
                leftCenterY = 0f;
                leftYInverted = false;
                break;
            case STICK_RIGHT_X:
                rightXAxis = -1;
                rightCenterX = 0f;
                rightXInverted = false;
                break;
            case STICK_RIGHT_Y:
                rightYAxis = -1;
                rightCenterY = 0f;
                rightYInverted = false;
                break;
            default:
                break;
        }
    }

    public Map<Control, Binding> getBindings() {
        return bindings;
    }

    public boolean hasButtonMappings() {
        return !bindings.isEmpty() || leftTriggerKeyCode >= 0 || rightTriggerKeyCode >= 0;
    }

    public boolean hasDpadMappings() {
        return bindings.containsKey(Control.DPAD_UP)
                || bindings.containsKey(Control.DPAD_DOWN)
                || bindings.containsKey(Control.DPAD_LEFT)
                || bindings.containsKey(Control.DPAD_RIGHT);
    }

    public boolean isControlMapped(Control control) {
        if (control.isDigitalControl()) {
            return bindings.containsKey(control);
        }
        switch (control) {
            case TRIGGER_LT:
                return leftTriggerAxis >= 0 || leftTriggerKeyCode >= 0;
            case TRIGGER_RT:
                return rightTriggerAxis >= 0 || rightTriggerKeyCode >= 0;
            case STICK_LEFT_X:
                return leftXAxis >= 0;
            case STICK_LEFT_Y:
                return leftYAxis >= 0;
            case STICK_RIGHT_X:
                return rightXAxis >= 0;
            case STICK_RIGHT_Y:
                return rightYAxis >= 0;
            default:
                return false;
        }
    }

    /** Human-readable summary of the current physical assignment, or null if automatic. */
    public String describeControl(Control control) {
        if (control.isDigitalControl()) {
            Binding b = bindings.get(control);
            return b != null ? b.describe() : null;
        }
        switch (control) {
            case TRIGGER_LT:
                if (leftTriggerAxis >= 0) {
                    return String.format(Locale.US, "%s (%.2f→%.2f)",
                            formatAxis(leftTriggerAxis), leftTriggerRest, leftTriggerFull);
                }
                if (leftTriggerKeyCode >= 0) {
                    return formatKeyCode(leftTriggerKeyCode);
                }
                return null;
            case TRIGGER_RT:
                if (rightTriggerAxis >= 0) {
                    return String.format(Locale.US, "%s (%.2f→%.2f)",
                            formatAxis(rightTriggerAxis), rightTriggerRest, rightTriggerFull);
                }
                if (rightTriggerKeyCode >= 0) {
                    return formatKeyCode(rightTriggerKeyCode);
                }
                return null;
            case STICK_LEFT_X:
                return leftXAxis >= 0
                        ? formatAxis(leftXAxis) + (leftXInverted ? " (inv)" : "") : null;
            case STICK_LEFT_Y:
                return leftYAxis >= 0
                        ? formatAxis(leftYAxis) + (leftYInverted ? " (inv)" : "") : null;
            case STICK_RIGHT_X:
                return rightXAxis >= 0
                        ? formatAxis(rightXAxis) + (rightXInverted ? " (inv)" : "") : null;
            case STICK_RIGHT_Y:
                return rightYAxis >= 0
                        ? formatAxis(rightYAxis) + (rightYInverted ? " (inv)" : "") : null;
            default:
                return null;
        }
    }

    public static GamepadCalibration load(Context context, String deviceKey) {
        GamepadCalibration cal = new GamepadCalibration();
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        cal.leftCenterX = p.getFloat(key(deviceKey, "lcx"), 0f);
        cal.leftCenterY = p.getFloat(key(deviceKey, "lcy"), 0f);
        cal.rightCenterX = p.getFloat(key(deviceKey, "rcx"), 0f);
        cal.rightCenterY = p.getFloat(key(deviceKey, "rcy"), 0f);
        cal.leftTriggerRest = p.getFloat(key(deviceKey, "ltr"), 0f);
        cal.leftTriggerFull = p.getFloat(key(deviceKey, "ltf"), 1f);
        cal.rightTriggerRest = p.getFloat(key(deviceKey, "rtr"), 0f);
        cal.rightTriggerFull = p.getFloat(key(deviceKey, "rtf"), 1f);
        cal.leftXAxis = p.getInt(key(deviceKey, "lx"), -1);
        cal.leftYAxis = p.getInt(key(deviceKey, "ly"), -1);
        cal.rightXAxis = p.getInt(key(deviceKey, "rx"), -1);
        cal.rightYAxis = p.getInt(key(deviceKey, "ry"), -1);
        cal.leftXInverted = p.getBoolean(key(deviceKey, "lxi"), false);
        cal.leftYInverted = p.getBoolean(key(deviceKey, "lyi"), false);
        cal.rightXInverted = p.getBoolean(key(deviceKey, "rxi"), false);
        cal.rightYInverted = p.getBoolean(key(deviceKey, "ryi"), false);
        cal.leftTriggerAxis = p.getInt(key(deviceKey, "la"), -1);
        cal.rightTriggerAxis = p.getInt(key(deviceKey, "ra"), -1);
        cal.leftTriggerKeyCode = p.getInt(key(deviceKey, "lk"), -1);
        cal.rightTriggerKeyCode = p.getInt(key(deviceKey, "rk"), -1);
        for (Control c : Control.values()) {
            if (!c.isDigitalControl()) {
                continue;
            }
            Binding b = Binding.parse(p.getString(key(deviceKey, c.prefKey), null));
            if (b != null) {
                cal.bindings.put(c, b);
            }
        }
        return cal;
    }

    public void save(Context context, String deviceKey) {
        SharedPreferences.Editor e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putFloat(key(deviceKey, "lcx"), leftCenterX);
        e.putFloat(key(deviceKey, "lcy"), leftCenterY);
        e.putFloat(key(deviceKey, "rcx"), rightCenterX);
        e.putFloat(key(deviceKey, "rcy"), rightCenterY);
        e.putFloat(key(deviceKey, "ltr"), leftTriggerRest);
        e.putFloat(key(deviceKey, "ltf"), leftTriggerFull);
        e.putFloat(key(deviceKey, "rtr"), rightTriggerRest);
        e.putFloat(key(deviceKey, "rtf"), rightTriggerFull);
        e.putInt(key(deviceKey, "lx"), leftXAxis);
        e.putInt(key(deviceKey, "ly"), leftYAxis);
        e.putInt(key(deviceKey, "rx"), rightXAxis);
        e.putInt(key(deviceKey, "ry"), rightYAxis);
        e.putBoolean(key(deviceKey, "lxi"), leftXInverted);
        e.putBoolean(key(deviceKey, "lyi"), leftYInverted);
        e.putBoolean(key(deviceKey, "rxi"), rightXInverted);
        e.putBoolean(key(deviceKey, "ryi"), rightYInverted);
        e.putInt(key(deviceKey, "la"), leftTriggerAxis);
        e.putInt(key(deviceKey, "ra"), rightTriggerAxis);
        e.putInt(key(deviceKey, "lk"), leftTriggerKeyCode);
        e.putInt(key(deviceKey, "rk"), rightTriggerKeyCode);
        for (Control c : Control.values()) {
            if (!c.isDigitalControl()) {
                continue;
            }
            Binding b = bindings.get(c);
            if (b != null) {
                e.putString(key(deviceKey, c.prefKey), b.serialize());
            } else {
                e.remove(key(deviceKey, c.prefKey));
            }
        }
        e.apply();
    }

    public void reset() {
        leftCenterX = 0f;
        leftCenterY = 0f;
        rightCenterX = 0f;
        rightCenterY = 0f;
        leftTriggerRest = 0f;
        leftTriggerFull = 1f;
        rightTriggerRest = 0f;
        rightTriggerFull = 1f;
        leftXAxis = -1;
        leftYAxis = -1;
        rightXAxis = -1;
        rightYAxis = -1;
        leftXInverted = false;
        leftYInverted = false;
        rightXInverted = false;
        rightYInverted = false;
        leftTriggerAxis = -1;
        rightTriggerAxis = -1;
        leftTriggerKeyCode = -1;
        rightTriggerKeyCode = -1;
        bindings.clear();
    }

    public boolean hasAxisOverrides() {
        return leftXAxis >= 0 || leftYAxis >= 0 || rightXAxis >= 0 || rightYAxis >= 0
                || leftTriggerAxis >= 0 || rightTriggerAxis >= 0;
    }

    public static String formatKeyCode(int keyCode) {
        String name = KeyEvent.keyCodeToString(keyCode);
        if (name == null || name.isEmpty()) {
            return "KEY_" + keyCode;
        }
        if (name.startsWith("KEYCODE_BUTTON_")) {
            return name.substring("KEYCODE_BUTTON_".length());
        }
        if (name.startsWith("KEYCODE_")) {
            return name.substring("KEYCODE_".length());
        }
        return name;
    }

    public static String formatAxis(int axis) {
        switch (axis) {
            case MotionEvent.AXIS_X: return "X";
            case MotionEvent.AXIS_Y: return "Y";
            case MotionEvent.AXIS_Z: return "Z";
            case MotionEvent.AXIS_RZ: return "RZ";
            case MotionEvent.AXIS_RX: return "RX";
            case MotionEvent.AXIS_RY: return "RY";
            case MotionEvent.AXIS_LTRIGGER: return "LTRIGGER";
            case MotionEvent.AXIS_RTRIGGER: return "RTRIGGER";
            case MotionEvent.AXIS_HAT_X: return "HAT_X";
            case MotionEvent.AXIS_HAT_Y: return "HAT_Y";
            case MotionEvent.AXIS_BRAKE: return "BRAKE";
            case MotionEvent.AXIS_GAS: return "GAS";
            default: return "AXIS_" + axis;
        }
    }
}
