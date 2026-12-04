package org.scrcpyandroid.scrcpy;

import android.content.Context;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads a physical gamepad connected to the Host (Bluetooth or USB) and
 * forwards it to the target as a virtual Xbox 360 HID gamepad (scrcpy UHID).
 *
 * The mapping is generic: it handles the common Android axis conventions used
 * by Xbox, DualShock/DualSense, 8BitDo, GameSir and generic controllers.
 */
public final class GamepadController {

    public interface Listener {
        void onGamepadAttached(String name);

        void onGamepadDetached();

        /** Diagnostic information about the physical controller's axes. */
        default void onGamepadInfo(String info) {
        }
    }

    public enum AxisMode {
        AUTO,
        XBOX,
        PLAYSTATION
    }

    private static final float STICK_DEADZONE = 0.04f;

    private final HidGamepadState state = new HidGamepadState();
    private final Map<Integer, InputDevice.MotionRange> ranges = new HashMap<>();

    private ControlWriter controls;
    private Listener listener;
    private Context appContext;
    private GamepadCalibration calibration = new GamepadCalibration();
    private volatile AxisMode axisMode = AxisMode.AUTO;
    private final Map<Integer, AxisMode> resolvedAxisModes = new ConcurrentHashMap<>();
    private boolean attached;
    private boolean previewMode;
    private InputDevice activeDevice;
    private int activeDeviceId = -1;
    private int layoutDeviceId = -1;
    private byte[] lastReport;

    private boolean leftTriggerDigital;
    private boolean rightTriggerDigital;
    private float leftTriggerAnalog;
    private float rightTriggerAnalog;

    // Android synthesizes KEYCODE_BUTTON_L2/R2 from the analog trigger axes
    // when they cross a threshold. When real axes exist, ignore those keycodes.
    private boolean hasLeftTriggerAxis;
    private boolean hasRightTriggerAxis;
    // A held DPAD key must not be cleared by a neutral AXIS_HAT event.
    private boolean dpadKeyHeld;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Enables automatic loading of the saved calibration per controller. */
    public void setContext(Context context) {
        this.appContext = context == null ? null : context.getApplicationContext();
    }

    public void setCalibration(GamepadCalibration calibration) {
        this.calibration = calibration == null ? new GamepadCalibration() : calibration;
    }

    public GamepadCalibration getCalibration() {
        return calibration;
    }

    /** Enables local state updates without an active UHID control stream (for calibration test mode). */
    public void setPreviewMode(boolean enabled) {
        this.previewMode = enabled;
        state.reset();
        leftTriggerDigital = false;
        rightTriggerDigital = false;
        leftTriggerAnalog = 0f;
        rightTriggerAnalog = 0f;
        dpadKeyHeld = false;
    }

    public HidGamepadState getState() {
        return state;
    }

    /** Raw normalized axes for the calibration UI. Order: LX, LY, RX, RY, LT, RT, RX2, RY2. */
    public float[] sampleRaw(MotionEvent event) {
        if (!isGamepadSource(event.getSource())) {
            return null;
        }
        InputDevice device = event.getDevice();
        updateLayout(device);
        int lxAxis = calibration.leftXAxis >= 0 ? calibration.leftXAxis : MotionEvent.AXIS_X;
        int lyAxis = calibration.leftYAxis >= 0 ? calibration.leftYAxis : MotionEvent.AXIS_Y;
        int ltAxis = detectLeftTriggerAxis(event);
        int rtAxis = detectRightTriggerAxis(event);
        return new float[]{
                axis(event, lxAxis, -1f, 1f),
                axis(event, lyAxis, -1f, 1f),
                axis(event, detectRightXAxis(event), -1f, 1f),
                axis(event, detectRightYAxis(event), -1f, 1f),
                ltAxis >= 0 ? axis(event, ltAxis, 0f, 1f) : 0f,
                rtAxis >= 0 ? axis(event, rtAxis, 0f, 1f) : 0f,
                axis(event, MotionEvent.AXIS_RX, -1f, 1f),
                axis(event, MotionEvent.AXIS_RY, -1f, 1f)
        };
    }

    /** Normalizes any single axis using the same range logic used during gameplay. */
    public float normalizeAxis(MotionEvent event, int axisCode, float minValue, float maxValue) {
        if (event == null) {
            return minValue < 0f ? 0f : minValue;
        }
        updateLayout(event.getDevice());
        return axis(event, axisCode, minValue, maxValue);
    }

    private int detectRightXAxis(MotionEvent event) {
        return calibration.rightXAxis >= 0 ? calibration.rightXAxis
                : (getAxisMode(event.getDevice()) == AxisMode.XBOX
                        ? (hasAxis(event, MotionEvent.AXIS_RX) ? MotionEvent.AXIS_RX : MotionEvent.AXIS_Z)
                        : MotionEvent.AXIS_Z);
    }

    private int detectRightYAxis(MotionEvent event) {
        return calibration.rightYAxis >= 0 ? calibration.rightYAxis
                : (getAxisMode(event.getDevice()) == AxisMode.XBOX
                        ? (hasAxis(event, MotionEvent.AXIS_RY) ? MotionEvent.AXIS_RY : MotionEvent.AXIS_RZ)
                        : MotionEvent.AXIS_RZ);
    }

    private int detectLeftTriggerAxis(MotionEvent event) {
        if (calibration.leftTriggerAxis >= 0) return calibration.leftTriggerAxis;
        if (hasAxis(event, MotionEvent.AXIS_LTRIGGER)) return MotionEvent.AXIS_LTRIGGER;
        if (hasAxis(event, MotionEvent.AXIS_BRAKE)) return MotionEvent.AXIS_BRAKE;
        int rightX = detectRightXAxis(event);
        if (rightX != MotionEvent.AXIS_Z && hasAxis(event, MotionEvent.AXIS_Z)) {
            return MotionEvent.AXIS_Z;
        }
        if (rightX != MotionEvent.AXIS_RX && hasAxis(event, MotionEvent.AXIS_RX)) {
            return MotionEvent.AXIS_RX;
        }
        return -1;
    }

    private int detectRightTriggerAxis(MotionEvent event) {
        if (calibration.rightTriggerAxis >= 0) return calibration.rightTriggerAxis;
        if (hasAxis(event, MotionEvent.AXIS_RTRIGGER)) return MotionEvent.AXIS_RTRIGGER;
        if (hasAxis(event, MotionEvent.AXIS_GAS)) return MotionEvent.AXIS_GAS;
        int rightY = detectRightYAxis(event);
        if (rightY != MotionEvent.AXIS_RZ && hasAxis(event, MotionEvent.AXIS_RZ)) {
            return MotionEvent.AXIS_RZ;
        }
        if (rightY != MotionEvent.AXIS_RY && hasAxis(event, MotionEvent.AXIS_RY)) {
            return MotionEvent.AXIS_RY;
        }
        return -1;
    }

    public void setAxisMode(String mode) {
        if ("xbox".equalsIgnoreCase(mode)) {
            axisMode = AxisMode.XBOX;
        } else if ("playstation".equalsIgnoreCase(mode)) {
            axisMode = AxisMode.PLAYSTATION;
        } else {
            axisMode = AxisMode.AUTO;
        }
        resolvedAxisModes.clear();
    }

    public void setControls(ControlWriter controls) {
        if (this.controls != controls) {
            this.controls = controls;
            if (controls == null) {
                attached = false;
                lastReport = null;
            }
        }
    }

    public boolean isAttached() {
        return attached;
    }

    public void attach() {
        if (controls == null || attached) {
            return;
        }
        controls.sendUhidCreate(HidGamepadState.HID_ID, HidGamepadState.VENDOR_ID,
                HidGamepadState.PRODUCT_ID, HidGamepadState.NAME,
                HidGamepadState.REPORT_DESCRIPTOR);
        attached = true;
        state.reset();
        leftTriggerDigital = false;
        rightTriggerDigital = false;
        leftTriggerAnalog = 0f;
        rightTriggerAnalog = 0f;
        dpadKeyHeld = false;
        sendReport(true);
        if (listener != null) {
            listener.onGamepadAttached(activeDeviceName());
        }
    }

    public void detach() {
        if (attached && controls != null) {
            controls.sendUhidDestroy(HidGamepadState.HID_ID);
        }
        attached = false;
        lastReport = null;
        if (listener != null) {
            listener.onGamepadDetached();
        }
    }

    /** Attaches immediately if any gamepad is currently connected to the Host. */
    public boolean attachIfGamepadPresent(Context context) {
        InputManager inputManager = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
        if (inputManager == null) {
            return false;
        }
        for (int id : inputManager.getInputDeviceIds()) {
            InputDevice device = inputManager.getInputDevice(id);
            if (isGamepadDevice(device)) {
                activateDevice(device);
                attach();
                return true;
            }
        }
        return false;
    }

    public void onInputDeviceAdded(InputDevice device) {
        if (!isGamepadDevice(device)) {
            return;
        }
        if (activeDeviceId == -1) {
            activateDevice(device);
            attach();
        } else if (device.getId() != activeDeviceId) {
            // Another controller is available; the last one that sends an
            // event becomes active. Keep the current one until then.
        }
    }

    public void onInputDeviceRemoved(int deviceId) {
        resolvedAxisModes.remove(deviceId);
        if (deviceId != activeDeviceId) {
            return;
        }
        activeDeviceId = -1;
        activeDevice = null;
        layoutDeviceId = -1;
        ranges.clear();
        state.reset();
        leftTriggerDigital = false;
        rightTriggerDigital = false;
        leftTriggerAnalog = 0f;
        rightTriggerAnalog = 0f;
        hasLeftTriggerAxis = false;
        hasRightTriggerAxis = false;
        dpadKeyHeld = false;
        // Keep the virtual pad alive while a session exists: the user may
        // reconnect the controller. Android will simply see a neutral pad.
        sendReport(true);
        if (listener != null) {
            listener.onGamepadDetached();
        }
    }

    public static boolean isGamepadDevice(InputDevice device) {
        if (device == null) {
            return false;
        }
        int sources = device.getSources();
        return isFromSource(sources, InputDevice.SOURCE_GAMEPAD)
                || isFromSource(sources, InputDevice.SOURCE_JOYSTICK);
    }

    private static boolean isFromSource(int source, int required) {
        return (source & required) == required;
    }

    private static boolean isGamepadSource(int source) {
        // SOURCE_DPAD, SOURCE_KEYBOARD and SOURCE_GAMEPAD all share
        // SOURCE_CLASS_BUTTON, so a bitwise OR test also accepts keyboards.
        return isFromSource(source, InputDevice.SOURCE_GAMEPAD)
                || isFromSource(source, InputDevice.SOURCE_JOYSTICK)
                || isFromSource(source, InputDevice.SOURCE_DPAD);
    }

    /** Re-reads the axis layout after a controller re-enumerates (BT <-> USB). */
    public void onInputDeviceChanged(InputDevice device) {
        if (device == null) {
            return;
        }
        resolvedAxisModes.remove(device.getId());
        if (device.getId() != activeDeviceId) {
            return;
        }
        layoutDeviceId = -1;
        updateLayout(device);
    }

    private void activateDevice(InputDevice device) {
        if (device == null) {
            return;
        }
        activeDevice = device;
        activeDeviceId = device.getId();
        if (appContext != null) {
            calibration = GamepadCalibration.load(appContext, GamepadCalibration.keyOf(device));
        }
        // Reset the state when switching controllers so no button remains stuck.
        state.reset();
        leftTriggerDigital = false;
        rightTriggerDigital = false;
        leftTriggerAnalog = 0f;
        rightTriggerAnalog = 0f;
        dpadKeyHeld = false;
        lastReport = null;
        updateLayout(device);
        if (attached && listener != null) {
            listener.onGamepadAttached(activeDeviceName());
        }
    }

    private String activeDeviceName() {
        if (activeDevice != null) {
            String name = activeDevice.getName();
            if (name != null && !name.trim().isEmpty()) {
                return name;
            }
        }
        return appContext != null ? appContext.getString(org.scrcpyandroid.R.string.gamepad_default_name) : "Gamepad";
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (!isGamepadSource(event.getSource())) {
            return false;
        }
        InputDevice device = event.getDevice();
        if (device != null && device.getId() != activeDeviceId) {
            activateDevice(device);
        }
        updateLayout(device);
        if (!previewMode) {
            attach();
            if (!attached) {
                return true;
            }
        }

        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int keyCode = event.getKeyCode();
        boolean changed = false;

        // 1. Check custom digital button/D-pad/trigger bindings first.
        boolean matchedCustomKey = false;
        if (calibration.hasButtonMappings()) {
            for (Map.Entry<GamepadCalibration.Control, GamepadCalibration.Binding> entry
                    : calibration.getBindings().entrySet()) {
                GamepadCalibration.Binding binding = entry.getValue();
                if (binding != null
                        && binding.type == GamepadCalibration.Binding.TYPE_KEY
                        && binding.code == keyCode) {
                    GamepadCalibration.Control ctrl = entry.getKey();
                    if (ctrl.kind == GamepadCalibration.Control.Kind.DPAD) {
                        dpadKeyHeld = down;
                    }
                    state.setButton(ctrl.hidBit, down);
                    matchedCustomKey = true;
                    changed = true;
                }
            }
            if (calibration.leftTriggerAxis < 0 && calibration.leftTriggerKeyCode == keyCode) {
                leftTriggerDigital = down;
                updateTriggers();
                matchedCustomKey = true;
                changed = true;
            }
            if (calibration.rightTriggerAxis < 0 && calibration.rightTriggerKeyCode == keyCode) {
                rightTriggerDigital = down;
                updateTriggers();
                matchedCustomKey = true;
                changed = true;
            }
        }

        // 2. Fall back to default mapping if this physical key wasn't bound to
        //    a custom target and its default target wasn't reassigned elsewhere.
        if (!matchedCustomKey) {
            GamepadCalibration.Control defaultControl = defaultControlForKey(keyCode);
            if (defaultControl != null && calibration.isControlMapped(defaultControl)) {
                // Default target was explicitly reassigned to another physical input.
                changed = false;
            } else {
                changed = handleDefaultKey(keyCode, down);
            }
        }

        if (changed) {
            sendReport(false);
        }
        return true;
    }

    private static GamepadCalibration.Control defaultControlForKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: return GamepadCalibration.Control.BTN_A;
            case KeyEvent.KEYCODE_BUTTON_B: return GamepadCalibration.Control.BTN_B;
            case KeyEvent.KEYCODE_BUTTON_X: return GamepadCalibration.Control.BTN_X;
            case KeyEvent.KEYCODE_BUTTON_Y: return GamepadCalibration.Control.BTN_Y;
            case KeyEvent.KEYCODE_BUTTON_L1: return GamepadCalibration.Control.BTN_LB;
            case KeyEvent.KEYCODE_BUTTON_R1: return GamepadCalibration.Control.BTN_RB;
            case KeyEvent.KEYCODE_BUTTON_L2: return GamepadCalibration.Control.TRIGGER_LT;
            case KeyEvent.KEYCODE_BUTTON_R2: return GamepadCalibration.Control.TRIGGER_RT;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return GamepadCalibration.Control.BTN_L3;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return GamepadCalibration.Control.BTN_R3;
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_MENU: return GamepadCalibration.Control.BTN_START;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BACK: return GamepadCalibration.Control.BTN_SELECT;
            case KeyEvent.KEYCODE_BUTTON_MODE:
            case KeyEvent.KEYCODE_HOME: return GamepadCalibration.Control.BTN_GUIDE;
            case KeyEvent.KEYCODE_DPAD_UP: return GamepadCalibration.Control.DPAD_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return GamepadCalibration.Control.DPAD_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return GamepadCalibration.Control.DPAD_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return GamepadCalibration.Control.DPAD_RIGHT;
            default: return null;
        }
    }

    private boolean handleDefaultKey(int keyCode, boolean down) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A:
                state.setButton(HidGamepadState.BTN_SOUTH, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
                state.setButton(HidGamepadState.BTN_EAST, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_C:
                state.setButton(0x0004, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                state.setButton(HidGamepadState.BTN_WEST, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                state.setButton(HidGamepadState.BTN_NORTH, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_Z:
                state.setButton(0x0020, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
                state.setButton(HidGamepadState.BTN_LEFT_SHOULDER, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_R1:
                state.setButton(HidGamepadState.BTN_RIGHT_SHOULDER, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
                if (listener != null) {
                    listener.onGamepadInfo("L2 key: axis=" + hasLeftTriggerAxis
                            + " analog=" + leftTriggerAnalog);
                }
                if (!hasLeftTriggerAxis) {
                    leftTriggerDigital = down;
                    updateTriggers();
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_R2:
                if (listener != null) {
                    listener.onGamepadInfo("R2 key: axis=" + hasRightTriggerAxis
                            + " analog=" + rightTriggerAnalog);
                }
                if (!hasRightTriggerAxis) {
                    rightTriggerDigital = down;
                    updateTriggers();
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
                state.setButton(HidGamepadState.BTN_LEFT_STICK, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                state.setButton(HidGamepadState.BTN_RIGHT_STICK, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_MENU:
                state.setButton(HidGamepadState.BTN_START, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BACK:
                state.setButton(HidGamepadState.BTN_BACK, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_MODE:
            case KeyEvent.KEYCODE_HOME:
                state.setButton(HidGamepadState.BTN_GUIDE, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                dpadKeyHeld = down;
                state.setButton(HidGamepadState.BTN_DPAD_UP, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                dpadKeyHeld = down;
                state.setButton(HidGamepadState.BTN_DPAD_DOWN, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                dpadKeyHeld = down;
                state.setButton(HidGamepadState.BTN_DPAD_LEFT, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                dpadKeyHeld = down;
                state.setButton(HidGamepadState.BTN_DPAD_RIGHT, down);
                return true;
            default:
                return mapGenericButton(keyCode, down);
        }
    }

    /**
     * Some generic controllers use KEYCODE_BUTTON_1..16 instead of the
     * named Xbox keys. Map them to the matching HID button bits.
     */
    private boolean mapGenericButton(int keyCode, boolean down) {
        int number = -1;
        if (keyCode >= KeyEvent.KEYCODE_BUTTON_1 && keyCode <= KeyEvent.KEYCODE_BUTTON_16) {
            number = keyCode - KeyEvent.KEYCODE_BUTTON_1 + 1;
        }
        if (number < 0) {
            return false;
        }
        state.setButton(1 << (number - 1), down);
        return true;
    }

    public boolean handleMotionEvent(MotionEvent event) {
        if (!isGamepadSource(event.getSource())) {
            return false;
        }
        InputDevice device = event.getDevice();
        if (device != null && device.getId() != activeDeviceId) {
            activateDevice(device);
        }
        if (!previewMode) {
            attach();
            if (!attached) {
                return true;
            }
        }

        updateLayout(device);

        int leftXAxis = calibration.leftXAxis >= 0 ? calibration.leftXAxis : MotionEvent.AXIS_X;
        int leftYAxis = calibration.leftYAxis >= 0 ? calibration.leftYAxis : MotionEvent.AXIS_Y;
        float leftXRaw = axis(event, leftXAxis, -1f, 1f);
        float leftYRaw = axis(event, leftYAxis, -1f, 1f);

        // Android has two common layouts depending on the controller family:
        //  - Xbox/GameSir/8BitDo XInput: right stick = RX/RY, triggers = Z/RZ
        //  - PlayStation/Switch: right stick = Z/RZ, triggers = RX/RY (or axes
        //    exposed as LTRIGGER/RTRIGGER by Android)
        // AUTO uses the device vendor/name and falls back to the Xbox layout
        // when both pairs exist. Individual axes can be overridden via
        // controller calibration.
        AxisMode profile = getAxisMode(device);
        boolean hasRxRy = hasAxis(event, MotionEvent.AXIS_RX)
                || hasAxis(event, MotionEvent.AXIS_RY);
        boolean hasZRz = hasAxis(event, MotionEvent.AXIS_Z)
                || hasAxis(event, MotionEvent.AXIS_RZ);
        if (ranges.isEmpty()) {
            hasRxRy = true;
        }
        boolean useRxForRight = profile == AxisMode.XBOX ? hasRxRy : !hasZRz;

        float rightXRaw;
        float rightYRaw;
        if (calibration.rightXAxis >= 0) {
            rightXRaw = axis(event, calibration.rightXAxis, -1f, 1f);
        } else if (useRxForRight) {
            rightXRaw = axis(event, MotionEvent.AXIS_RX, -1f, 1f);
        } else if (hasZRz) {
            rightXRaw = axis(event, MotionEvent.AXIS_Z, -1f, 1f);
        } else {
            rightXRaw = 0f;
        }
        if (calibration.rightYAxis >= 0) {
            rightYRaw = axis(event, calibration.rightYAxis, -1f, 1f);
        } else if (useRxForRight) {
            rightYRaw = axis(event, MotionEvent.AXIS_RY, -1f, 1f);
        } else if (hasZRz) {
            rightYRaw = axis(event, MotionEvent.AXIS_RZ, -1f, 1f);
        } else {
            rightYRaw = 0f;
        }

        float leftTriggerRaw;
        float rightTriggerRaw;
        if (calibration.leftTriggerAxis >= 0) {
            leftTriggerRaw = axis(event, calibration.leftTriggerAxis, 0f, 1f);
        } else if (calibration.leftTriggerKeyCode >= 0) {
            leftTriggerRaw = 0f;
        } else if (hasAxis(event, MotionEvent.AXIS_LTRIGGER)) {
            leftTriggerRaw = axis(event, MotionEvent.AXIS_LTRIGGER, 0f, 1f);
        } else if (hasAxis(event, MotionEvent.AXIS_BRAKE)) {
            leftTriggerRaw = axis(event, MotionEvent.AXIS_BRAKE, 0f, 1f);
        } else if (useRxForRight && hasZRz) {
            leftTriggerRaw = axis(event, MotionEvent.AXIS_Z, 0f, 1f);
        } else if (!useRxForRight && hasRxRy) {
            leftTriggerRaw = axis(event, MotionEvent.AXIS_RX, 0f, 1f);
        } else {
            leftTriggerRaw = 0f;
        }
        if (calibration.rightTriggerAxis >= 0) {
            rightTriggerRaw = axis(event, calibration.rightTriggerAxis, 0f, 1f);
        } else if (calibration.rightTriggerKeyCode >= 0) {
            rightTriggerRaw = 0f;
        } else if (hasAxis(event, MotionEvent.AXIS_RTRIGGER)) {
            rightTriggerRaw = axis(event, MotionEvent.AXIS_RTRIGGER, 0f, 1f);
        } else if (hasAxis(event, MotionEvent.AXIS_GAS)) {
            rightTriggerRaw = axis(event, MotionEvent.AXIS_GAS, 0f, 1f);
        } else if (useRxForRight && hasZRz) {
            rightTriggerRaw = axis(event, MotionEvent.AXIS_RZ, 0f, 1f);
        } else if (!useRxForRight && hasRxRy) {
            rightTriggerRaw = axis(event, MotionEvent.AXIS_RY, 0f, 1f);
        } else {
            rightTriggerRaw = 0f;
        }

        float leftX = applyDeadzone((leftXRaw - calibration.leftCenterX)
                * (calibration.leftXInverted ? -1f : 1f));
        float leftY = applyDeadzone((leftYRaw - calibration.leftCenterY)
                * (calibration.leftYInverted ? -1f : 1f));
        float rightX = applyDeadzone((rightXRaw - calibration.rightCenterX)
                * (calibration.rightXInverted ? -1f : 1f));
        float rightY = applyDeadzone((rightYRaw - calibration.rightCenterY)
                * (calibration.rightYInverted ? -1f : 1f));
        leftTriggerAnalog = calibrateTrigger(leftTriggerRaw,
                calibration.leftTriggerRest, calibration.leftTriggerFull);
        rightTriggerAnalog = calibrateTrigger(rightTriggerRaw,
                calibration.rightTriggerRest, calibration.rightTriggerFull);
        updateTriggers();

        // Evaluate custom axis-direction bindings (e.g. D-pad on HAT_X/HAT_Y).
        for (Map.Entry<GamepadCalibration.Control, GamepadCalibration.Binding> entry
                : calibration.getBindings().entrySet()) {
            GamepadCalibration.Binding b = entry.getValue();
            if (b == null) {
                continue;
            }
            if (b.type == GamepadCalibration.Binding.TYPE_AXIS_POS) {
                float v = axis(event, b.code, -1f, 1f);
                state.setButton(entry.getKey().hidBit, v > 0.5f);
            } else if (b.type == GamepadCalibration.Binding.TYPE_AXIS_NEG) {
                float v = axis(event, b.code, -1f, 1f);
                state.setButton(entry.getKey().hidBit, v < -0.5f);
            }
        }

        float hatX = axis(event, MotionEvent.AXIS_HAT_X, -1f, 1f);
        float hatY = axis(event, MotionEvent.AXIS_HAT_Y, -1f, 1f);
        if (!calibration.hasDpadMappings()) {
            if (!dpadKeyHeld) {
                state.setHat(hatX, hatY);
            }
        } else {
            state.setHat(0f, 0f);
            if (!dpadKeyHeld) {
                if (calibration.getBinding(GamepadCalibration.Control.DPAD_UP) == null) {
                    state.setButton(HidGamepadState.BTN_DPAD_UP, hatY < -0.5f);
                }
                if (calibration.getBinding(GamepadCalibration.Control.DPAD_DOWN) == null) {
                    state.setButton(HidGamepadState.BTN_DPAD_DOWN, hatY > 0.5f);
                }
                if (calibration.getBinding(GamepadCalibration.Control.DPAD_LEFT) == null) {
                    state.setButton(HidGamepadState.BTN_DPAD_LEFT, hatX < -0.5f);
                }
                if (calibration.getBinding(GamepadCalibration.Control.DPAD_RIGHT) == null) {
                    state.setButton(HidGamepadState.BTN_DPAD_RIGHT, hatX > 0.5f);
                }
            }
        }

        state.setLeftStick(leftX, leftY);
        state.setRightStick(rightX, rightY);
        sendReport(false);
        return true;
    }

    /** Sends a recognizable state used by the debug build to validate UHID. */
    public void sendDebugState() {
        attach();
        if (!attached) {
            return;
        }
        state.setLeftStick(0.75f, 0f);
        state.setRightStick(0f, 0.75f);
        state.setTriggers(1f, 0f);
        state.setButton(HidGamepadState.BTN_SOUTH, true);
        state.setButton(HidGamepadState.BTN_START, true);
        sendReport(false);
    }

    private void updateTriggers() {
        // Explicit trigger mapping overrides automatic axis/key detection.
        float left;
        if (calibration.leftTriggerAxis >= 0) {
            left = leftTriggerAnalog;
        } else if (calibration.leftTriggerKeyCode >= 0) {
            left = leftTriggerDigital ? 1f : 0f;
        } else {
            // The keycode L2/R2 is only a digital echo of the analog axis; mixing
            // it with max() makes partial trigger pulls read as fully pressed.
            left = hasLeftTriggerAxis ? leftTriggerAnalog : (leftTriggerDigital ? 1f : 0f);
        }
        float right;
        if (calibration.rightTriggerAxis >= 0) {
            right = rightTriggerAnalog;
        } else if (calibration.rightTriggerKeyCode >= 0) {
            right = rightTriggerDigital ? 1f : 0f;
        } else {
            right = hasRightTriggerAxis ? rightTriggerAnalog : (rightTriggerDigital ? 1f : 0f);
        }
        state.setTriggers(left, right);
    }

    private void sendReport(boolean force) {
        if (!attached || controls == null) {
            return;
        }
        byte[] report = state.buildReport();
        if (force || !Arrays.equals(report, lastReport)) {
            controls.sendUhidInput(HidGamepadState.HID_ID, report);
            lastReport = report;
        }
    }

    private AxisMode getAxisMode(InputDevice device) {
        if (axisMode != AxisMode.AUTO) {
            return axisMode;
        }
        InputDevice target = device != null ? device : activeDevice;
        if (target == null) {
            return resolveAxisMode(null);
        }
        int id = target.getId();
        return resolvedAxisModes.computeIfAbsent(id, k -> resolveAxisMode(target));
    }

    private AxisMode resolveAxisMode(InputDevice device) {
        if (axisMode != AxisMode.AUTO) {
            return axisMode;
        }
        String name = device == null || device.getName() == null
                ? "" : device.getName().toLowerCase(Locale.ROOT);
        int vendor = device == null ? 0 : device.getVendorId();

        // Vendor IDs are more reliable than the product name: an 8BitDo pad
        // in Switch mode reports vendor 0x057e (Nintendo), while the same pad
        // in XInput mode reports the Xbox vendor.
        if (vendor == 0x045E) {
            return AxisMode.XBOX;
        }
        if (vendor == 0x054C || vendor == 0x057E) {
            return AxisMode.PLAYSTATION;
        }
        // Standard Android gamepads expose LTRIGGER/RTRIGGER axes. Detect by
        // axes first so a GameSir in Android HID mode is not misclassified.
        if (hasAxisForMode(device, MotionEvent.AXIS_LTRIGGER)
                || hasAxisForMode(device, MotionEvent.AXIS_RTRIGGER)) {
            return AxisMode.XBOX;
        }
        if (name.contains("xbox") || name.contains("gamesir")
                || name.contains("8bitdo") || name.contains("xinput")) {
            return AxisMode.XBOX;
        }
        if (name.contains("dualshock") || name.contains("dualsense")
                || name.contains("playstation") || name.contains("switch")
                || name.contains("pro controller") || name.contains("joy-con")) {
            return AxisMode.PLAYSTATION;
        }
        // Unknown generic pad: if it exposes RX/RY, assume the Xbox layout;
        // if it only exposes Z/RZ, assume the PlayStation layout.
        if (hasAxisForMode(device, MotionEvent.AXIS_RX)
                || hasAxisForMode(device, MotionEvent.AXIS_RY)) {
            return AxisMode.XBOX;
        }
        return AxisMode.PLAYSTATION;
    }

    private static String axisName(int axis) {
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
            default: return "0x" + Integer.toHexString(axis);
        }
    }

    private boolean hasAxisForMode(InputDevice device, int axis) {
        if (device == null) {
            return ranges.containsKey(axis);
        }
        // Consultar también con las fuentes reales del dispositivo: muchos
        // mandos combinan SOURCE_JOYSTICK con SOURCE_BUTTON/SOURCE_DPAD, y
        // getMotionRange(axis, SOURCE_JOYSTICK) devuelve null en ese caso.
        if (device.getMotionRange(axis, device.getSources()) != null) {
            return true;
        }
        if (device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null) {
            return true;
        }
        if (device.getMotionRange(axis, InputDevice.SOURCE_GAMEPAD) != null) {
            return true;
        }
        return device.getId() == layoutDeviceId && ranges.containsKey(axis);
    }

    private void updateLayout(InputDevice device) {
        if (device == null) {
            return;
        }
        int id = device.getId();
        if (id == layoutDeviceId) {
            return;
        }
        layoutDeviceId = id;
        ranges.clear();
        StringBuilder axes = new StringBuilder();
        for (InputDevice.MotionRange range : device.getMotionRanges()) {
            ranges.put(range.getAxis(), range);
            axes.append(' ').append(axisName(range.getAxis()))
                    .append('[').append(range.getMin()).append("..").append(range.getMax()).append(']');
        }
        if (listener != null) {
            listener.onGamepadInfo("Mando: " + activeDeviceName()
                    + " fuentes=0x" + Integer.toHexString(device.getSources())
                    + " ejes:" + axes);
        }
        hasLeftTriggerAxis = hasAxisForMode(device, MotionEvent.AXIS_LTRIGGER)
                || hasAxisForMode(device, MotionEvent.AXIS_BRAKE)
                || ranges.containsKey(MotionEvent.AXIS_Z)
                || ranges.containsKey(MotionEvent.AXIS_RX);
        hasRightTriggerAxis = hasAxisForMode(device, MotionEvent.AXIS_RTRIGGER)
                || hasAxisForMode(device, MotionEvent.AXIS_GAS)
                || ranges.containsKey(MotionEvent.AXIS_RZ)
                || ranges.containsKey(MotionEvent.AXIS_RY);
        resolvedAxisModes.put(id, resolveAxisMode(device));
    }

    /**
     * Returns the axis normalized to [minValue, maxValue] using the range
     * declared by the device. Missing axes return 0 (or the minimum).
     */
    private boolean hasAxis(MotionEvent event, int axis) {
        InputDevice device = event.getDevice();
        if (device != null && device.getMotionRange(axis, event.getSource()) != null) {
            return true;
        }
        return ranges.containsKey(axis);
    }

    private float axis(MotionEvent event, int axis, float minValue, float maxValue) {
        InputDevice device = event.getDevice();
        InputDevice.MotionRange range = device != null
                ? device.getMotionRange(axis, event.getSource()) : null;
        if (range == null) {
            range = ranges.get(axis);
        }
        if (range == null) {
            // Some injected/virtual gamepads expose no MotionRange. Fall back
            // to the axis value directly (Android already normalizes it).
            float raw = event.getAxisValue(axis);
            return Math.max(minValue, Math.min(maxValue, raw));
        }
        float value = event.getAxisValue(axis);
        float min = range.getMin();
        float max = range.getMax();
        if (max <= min) {
            return minValue < 0 ? 0f : minValue;
        }
        float normalized = (value - min) / (max - min); // 0..1
        return minValue + normalized * (maxValue - minValue);
    }

    public static float calibrateTrigger(float value, float rest, float full) {
        float span = full - rest;
        if (Math.abs(span) < 0.05f) {
            return Math.max(0f, Math.min(1f, value));
        }
        return Math.max(0f, Math.min(1f, (value - rest) / span));
    }

    private static float applyDeadzone(float value) {
        if (value > -STICK_DEADZONE && value < STICK_DEADZONE) {
            return 0f;
        }
        return value > 0
                ? (value - STICK_DEADZONE) / (1f - STICK_DEADZONE)
                : (value + STICK_DEADZONE) / (1f - STICK_DEADZONE);
    }
}
