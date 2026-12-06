package org.scrcpyandroid.scrcpy;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads physical gamepads connected to the Host (Bluetooth or USB) and
 * forwards them to the target as virtual Xbox 360 HID gamepads (scrcpy UHID)
 * supporting up to 4 simultaneous slots.
 */
public final class GamepadController {

    public interface Listener {
        void onGamepadAttached(String name);

        void onGamepadDetached();

        /** Diagnostic information about the physical controller's axes. */
        default void onGamepadInfo(String info) {
        }

        default void onToolbarShortcut() {
        }

        default void onActiveGamepadsChanged(int count, String primaryName) {
        }
    }

    public enum AxisMode {
        AUTO,
        XBOX,
        PLAYSTATION
    }

    public static final class SlotState {
        public final int hidId;
        public final HidGamepadState state = new HidGamepadState();
        public GamepadCalibration calibration = new GamepadCalibration();
        public final Map<Integer, InputDevice.MotionRange> ranges = new HashMap<>();
        public String deviceName = "Gamepad";
        public int layoutDeviceId = -1;
        public boolean uhidCreated;

        public boolean leftTriggerDigital;
        public boolean rightTriggerDigital;
        public float leftTriggerAnalog;
        public float rightTriggerAnalog;
        public boolean hasLeftTriggerAxis;
        public boolean hasRightTriggerAxis;
        public boolean dpadKeyHeld;

        public boolean startPressed;
        public boolean selectPressed;
        public long comboDownTimeMs;
        public boolean comboFired;
        public Runnable comboRunnable;

        public byte[] lastReport;

        public SlotState(int hidId) {
            this.hidId = hidId;
        }
    }

    private final GamepadSlotManager slotManager = new GamepadSlotManager();
    private final ConcurrentHashMap<Integer, SlotState> slots = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, AxisMode> resolvedAxisModes = new ConcurrentHashMap<>();
    private final SlotState previewSlot = new SlotState(HidGamepadState.HID_ID);

    private ControlWriter controls;
    private Listener listener;
    private Context appContext;
    private volatile AxisMode axisMode = AxisMode.AUTO;
    private boolean previewMode;
    private float stickDeadzone = 0.04f;
    private boolean rumbleEnabled = true;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setContext(Context context) {
        this.appContext = context == null ? null : context.getApplicationContext();
    }

    public void setCalibration(GamepadCalibration calibration) {
        GamepadCalibration resolved = calibration == null ? new GamepadCalibration() : calibration;
        previewSlot.calibration = resolved;
        for (SlotState slot : slots.values()) {
            slot.calibration = resolved;
        }
    }

    public GamepadCalibration getCalibration() {
        return previewSlot.calibration;
    }

    /** Enables local state updates without an active UHID control stream (for calibration test mode). */
    public void setPreviewMode(boolean enabled) {
        this.previewMode = enabled;
        previewSlot.state.reset();
        previewSlot.leftTriggerDigital = false;
        previewSlot.rightTriggerDigital = false;
        previewSlot.leftTriggerAnalog = 0f;
        previewSlot.rightTriggerAnalog = 0f;
        previewSlot.dpadKeyHeld = false;
    }

    public HidGamepadState getState() {
        if (previewMode || slots.isEmpty()) {
            return previewSlot.state;
        }
        return slots.values().iterator().next().state;
    }

    public float normalizeAxis(MotionEvent event, int axisCode, float minValue, float maxValue) {
        if (event == null) {
            return minValue < 0f ? 0f : minValue;
        }
        SlotState slot = previewMode ? previewSlot : slots.get(event.getDeviceId());
        if (slot == null) {
            slot = previewSlot;
        }
        updateLayout(slot, event.getDevice());
        return axis(slot, event, axisCode, minValue, maxValue);
    }

    public void sendDebugState() {
        if (controls == null) {
            return;
        }
        SlotState slot = slots.isEmpty() ? previewSlot : slots.values().iterator().next();
        if (slots.isEmpty()) {
            controls.sendUhidCreate(slot.hidId, HidGamepadState.VENDOR_ID,
                    HidGamepadState.PRODUCT_ID, HidGamepadState.NAME,
                    HidGamepadState.REPORT_DESCRIPTOR);
        }
        slot.state.setLeftStick(0.75f, 0f);
        slot.state.setRightStick(0f, 0.75f);
        slot.state.setTriggers(1f, 0f);
        slot.state.setButton(HidGamepadState.BTN_SOUTH, true);
        slot.state.setButton(HidGamepadState.BTN_START, true);
        sendReport(slot, true);
    }

    private String defaultGamepadName() {
        return appContext != null
                ? appContext.getString(org.scrcpyandroid.R.string.gamepad_default_name)
                : "Gamepad";
    }

    public void setStickDeadzone(float deadzone) {
        this.stickDeadzone = Math.max(0f, Math.min(0.25f, deadzone));
    }

    public void setRumbleEnabled(boolean enabled) {
        this.rumbleEnabled = enabled;
    }

    public static float applyDeadzone(float value, float deadzone) {
        float dz = Math.max(0f, Math.min(0.25f, deadzone));
        if (value > -dz && value < dz) {
            return 0f;
        }
        return value > 0
                ? (value - dz) / (1f - dz)
                : (value + dz) / (1f - dz);
    }

    public static boolean shouldFireCombo(boolean startDown, boolean selectDown, long holdMs) {
        return startDown && selectDown && holdMs >= 600L;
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
            ControlWriter previous = this.controls;
            this.controls = controls;
            if (controls == null) {
                destroyAllSlots(previous);
            }
        }
    }

    public boolean isAttached() {
        return slotManager.getActiveCount() > 0;
    }

    public void attach() {
        if (appContext != null) {
            attachIfGamepadPresent(appContext);
        }
    }

    public void detach() {
        destroyAllSlots(this.controls);
    }

    private synchronized void destroyAllSlots(ControlWriter writer) {
        for (SlotState s : slots.values()) {
            synchronized (s) {
                if (s.comboRunnable != null) {
                    mainHandler.removeCallbacks(s.comboRunnable);
                    s.comboRunnable = null;
                }
                s.uhidCreated = false;
            }
        }
        java.util.List<Integer> released = slotManager.releaseAll();
        if (writer != null) {
            for (int hidId : released) {
                writer.sendUhidDestroy(hidId);
            }
        }
        slots.clear();
        if (listener != null) {
            listener.onGamepadDetached();
            listener.onActiveGamepadsChanged(0, "");
        }
    }

    public boolean attachIfGamepadPresent(Context context) {
        InputManager inputManager = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
        if (inputManager == null) {
            return false;
        }
        boolean attachedAny = false;
        for (int id : inputManager.getInputDeviceIds()) {
            InputDevice device = inputManager.getInputDevice(id);
            if (isGamepadDevice(device)) {
                onInputDeviceAdded(device);
                attachedAny = true;
            }
        }
        return attachedAny;
    }

    public void onInputDeviceAdded(InputDevice device) {
        if (!isGamepadDevice(device)) {
            return;
        }
        int deviceId = device.getId();
        int hidId = slotManager.assignSlot(deviceId);
        if (hidId == -1) {
            return;
        }

        final boolean[] isNewSlot = new boolean[1];
        SlotState slot = slots.computeIfAbsent(deviceId, id -> {
            isNewSlot[0] = true;
            SlotState s = new SlotState(hidId);
            if (appContext != null) {
                s.calibration = GamepadCalibration.load(appContext, GamepadCalibration.keyOf(device));
            }
            s.deviceName = device.getName() != null && !device.getName().trim().isEmpty()
                    ? device.getName() : defaultGamepadName();
            updateLayout(s, device);
            return s;
        });

        boolean createdNow = false;
        synchronized (slot) {
            if (controls != null && !slot.uhidCreated) {
                controls.sendUhidCreate(hidId, HidGamepadState.VENDOR_ID,
                        HidGamepadState.PRODUCT_ID, slot.deviceName,
                        HidGamepadState.REPORT_DESCRIPTOR);
                slot.state.reset();
                slot.uhidCreated = true;
                sendReport(slot, true);
                createdNow = true;
            }
        }

        if ((isNewSlot[0] || createdNow) && listener != null) {
            listener.onGamepadAttached(slot.deviceName);
            notifyActiveGamepadsChanged();
        }
    }

    public void onInputDeviceRemoved(int deviceId) {
        resolvedAxisModes.remove(deviceId);
        SlotState slot = slots.remove(deviceId);
        if (slot != null) {
            synchronized (slot) {
                if (slot.comboRunnable != null) {
                    mainHandler.removeCallbacks(slot.comboRunnable);
                    slot.comboRunnable = null;
                }
                slot.uhidCreated = false;
            }
        }
        int hidId = slotManager.releaseDevice(deviceId);
        if (hidId != -1 && controls != null) {
            controls.sendUhidDestroy(hidId);
        }

        if (slot != null && listener != null) {
            listener.onGamepadDetached();
            notifyActiveGamepadsChanged();
        }
    }

    public void onInputDeviceChanged(InputDevice device) {
        if (device == null) {
            return;
        }
        int deviceId = device.getId();
        resolvedAxisModes.remove(deviceId);
        SlotState slot = slots.get(deviceId);
        if (slot != null) {
            slot.layoutDeviceId = -1;
            updateLayout(slot, device);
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
        return isFromSource(source, InputDevice.SOURCE_GAMEPAD)
                || isFromSource(source, InputDevice.SOURCE_JOYSTICK)
                || isFromSource(source, InputDevice.SOURCE_DPAD);
    }

    private SlotState getOrCreateSlotForEvent(InputDevice device) {
        if (previewMode) {
            return previewSlot;
        }
        int deviceId = device != null ? device.getId() : -1;
        if (deviceId == -1) {
            if (!slots.isEmpty()) {
                return slots.values().iterator().next();
            }
            return null;
        }
        SlotState slot = slots.get(deviceId);
        if (slot == null) {
            onInputDeviceAdded(device);
            slot = slots.get(deviceId);
        }
        return slot;
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (!isGamepadSource(event.getSource())) {
            return false;
        }
        InputDevice device = event.getDevice();
        SlotState slot = getOrCreateSlotForEvent(device);
        if (slot == null) {
            return false;
        }
        updateLayout(slot, device);
        if (device != null && !previewMode && controls != null) {
            if (!slot.uhidCreated) {
                onInputDeviceAdded(device);
                slot = slots.get(device.getId());
                if (slot == null) {
                    return false;
                }
            }
        }

        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int keyCode = event.getKeyCode();
        boolean changed = false;

        boolean matchedCustomKey = false;
        if (slot.calibration.hasButtonMappings()) {
            for (Map.Entry<GamepadCalibration.Control, GamepadCalibration.Binding> entry
                    : slot.calibration.getBindings().entrySet()) {
                GamepadCalibration.Binding binding = entry.getValue();
                if (binding != null
                        && binding.type == GamepadCalibration.Binding.TYPE_KEY
                        && binding.code == keyCode) {
                    GamepadCalibration.Control ctrl = entry.getKey();
                    if (ctrl.kind == GamepadCalibration.Control.Kind.DPAD) {
                        slot.dpadKeyHeld = down;
                    }
                    if (ctrl == GamepadCalibration.Control.BTN_START) {
                        slot.startPressed = down;
                        checkCombo(slot);
                    } else if (ctrl == GamepadCalibration.Control.BTN_SELECT) {
                        slot.selectPressed = down;
                        checkCombo(slot);
                    }
                    slot.state.setButton(ctrl.hidBit, down);
                    matchedCustomKey = true;
                    changed = true;
                }
            }
            if (slot.calibration.leftTriggerAxis < 0 && slot.calibration.leftTriggerKeyCode == keyCode) {
                slot.leftTriggerDigital = down;
                updateTriggers(slot);
                matchedCustomKey = true;
                changed = true;
            }
            if (slot.calibration.rightTriggerAxis < 0 && slot.calibration.rightTriggerKeyCode == keyCode) {
                slot.rightTriggerDigital = down;
                updateTriggers(slot);
                matchedCustomKey = true;
                changed = true;
            }
        }

        if (!matchedCustomKey) {
            GamepadCalibration.Control defaultControl = defaultControlForKey(keyCode);
            if (defaultControl != null && slot.calibration.isControlMapped(defaultControl)) {
                changed = false;
            } else {
                changed = handleDefaultKey(slot, keyCode, down);
            }
        }

        if (changed) {
            sendReport(slot, false);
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

    private boolean handleDefaultKey(SlotState slot, int keyCode, boolean down) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A:
                slot.state.setButton(HidGamepadState.BTN_SOUTH, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
                slot.state.setButton(HidGamepadState.BTN_EAST, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_C:
                slot.state.setButton(0x0004, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                slot.state.setButton(HidGamepadState.BTN_WEST, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                slot.state.setButton(HidGamepadState.BTN_NORTH, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_Z:
                slot.state.setButton(0x0020, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
                slot.state.setButton(HidGamepadState.BTN_LEFT_SHOULDER, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_R1:
                slot.state.setButton(HidGamepadState.BTN_RIGHT_SHOULDER, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
                if (!slot.hasLeftTriggerAxis) {
                    slot.leftTriggerDigital = down;
                    updateTriggers(slot);
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_R2:
                if (!slot.hasRightTriggerAxis) {
                    slot.rightTriggerDigital = down;
                    updateTriggers(slot);
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
                slot.state.setButton(HidGamepadState.BTN_LEFT_STICK, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                slot.state.setButton(HidGamepadState.BTN_RIGHT_STICK, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_MENU:
                slot.startPressed = down;
                checkCombo(slot);
                slot.state.setButton(HidGamepadState.BTN_START, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BACK:
                slot.selectPressed = down;
                checkCombo(slot);
                slot.state.setButton(HidGamepadState.BTN_BACK, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_MODE:
            case KeyEvent.KEYCODE_HOME:
                slot.state.setButton(HidGamepadState.BTN_GUIDE, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                slot.dpadKeyHeld = down;
                slot.state.setButton(HidGamepadState.BTN_DPAD_UP, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                slot.dpadKeyHeld = down;
                slot.state.setButton(HidGamepadState.BTN_DPAD_DOWN, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                slot.dpadKeyHeld = down;
                slot.state.setButton(HidGamepadState.BTN_DPAD_LEFT, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                slot.dpadKeyHeld = down;
                slot.state.setButton(HidGamepadState.BTN_DPAD_RIGHT, down);
                return true;
            default:
                return mapGenericButton(slot, keyCode, down);
        }
    }

    private boolean mapGenericButton(SlotState slot, int keyCode, boolean down) {
        int number = -1;
        if (keyCode >= KeyEvent.KEYCODE_BUTTON_1 && keyCode <= KeyEvent.KEYCODE_BUTTON_16) {
            number = keyCode - KeyEvent.KEYCODE_BUTTON_1 + 1;
        }
        if (number < 0) {
            return false;
        }
        slot.state.setButton(1 << (number - 1), down);
        return true;
    }

    private void checkCombo(SlotState slot) {
        synchronized (slot) {
            boolean both = slot.startPressed && slot.selectPressed;
            if (both) {
                long now = android.os.SystemClock.uptimeMillis();
                if (slot.comboDownTimeMs == 0) {
                    slot.comboDownTimeMs = now;
                    slot.comboFired = false;
                    if (slot.comboRunnable != null) {
                        mainHandler.removeCallbacks(slot.comboRunnable);
                    }
                    slot.comboRunnable = () -> {
                        synchronized (slot) {
                            slot.comboRunnable = null;
                            if (slot.startPressed && slot.selectPressed && !slot.comboFired) {
                                long holdMs = android.os.SystemClock.uptimeMillis() - slot.comboDownTimeMs;
                                if (shouldFireCombo(slot.startPressed, slot.selectPressed, holdMs)) {
                                    slot.comboFired = true;
                                    if (listener != null) {
                                        listener.onToolbarShortcut();
                                    }
                                }
                            }
                        }
                    };
                    mainHandler.postDelayed(slot.comboRunnable, 600L);
                } else if (!slot.comboFired) {
                    long holdMs = now - slot.comboDownTimeMs;
                    if (shouldFireCombo(slot.startPressed, slot.selectPressed, holdMs)) {
                        slot.comboFired = true;
                        if (slot.comboRunnable != null) {
                            mainHandler.removeCallbacks(slot.comboRunnable);
                            slot.comboRunnable = null;
                        }
                        if (listener != null) {
                            listener.onToolbarShortcut();
                        }
                    }
                }
            } else {
                if (slot.comboRunnable != null) {
                    mainHandler.removeCallbacks(slot.comboRunnable);
                    slot.comboRunnable = null;
                }
                slot.comboDownTimeMs = 0;
                slot.comboFired = false;
            }
        }
    }

    public boolean handleMotionEvent(MotionEvent event) {
        if (!isGamepadSource(event.getSource())) {
            return false;
        }
        InputDevice device = event.getDevice();
        SlotState slot = getOrCreateSlotForEvent(device);
        if (slot == null) {
            return false;
        }
        updateLayout(slot, device);

        int leftXAxis = slot.calibration.leftXAxis >= 0 ? slot.calibration.leftXAxis : MotionEvent.AXIS_X;
        int leftYAxis = slot.calibration.leftYAxis >= 0 ? slot.calibration.leftYAxis : MotionEvent.AXIS_Y;
        float leftXRaw = axis(slot, event, leftXAxis, -1f, 1f);
        float leftYRaw = axis(slot, event, leftYAxis, -1f, 1f);

        AxisMode profile = getAxisMode(device);
        boolean hasRxRy = hasAxis(slot, event, MotionEvent.AXIS_RX)
                || hasAxis(slot, event, MotionEvent.AXIS_RY);
        boolean hasZRz = hasAxis(slot, event, MotionEvent.AXIS_Z)
                || hasAxis(slot, event, MotionEvent.AXIS_RZ);
        if (slot.ranges.isEmpty()) {
            hasRxRy = true;
        }
        boolean useRxForRight = profile == AxisMode.XBOX ? hasRxRy : !hasZRz;

        float rightXRaw;
        float rightYRaw;
        if (slot.calibration.rightXAxis >= 0) {
            rightXRaw = axis(slot, event, slot.calibration.rightXAxis, -1f, 1f);
        } else if (useRxForRight) {
            rightXRaw = axis(slot, event, MotionEvent.AXIS_RX, -1f, 1f);
        } else if (hasZRz) {
            rightXRaw = axis(slot, event, MotionEvent.AXIS_Z, -1f, 1f);
        } else {
            rightXRaw = 0f;
        }
        if (slot.calibration.rightYAxis >= 0) {
            rightYRaw = axis(slot, event, slot.calibration.rightYAxis, -1f, 1f);
        } else if (useRxForRight) {
            rightYRaw = axis(slot, event, MotionEvent.AXIS_RY, -1f, 1f);
        } else if (hasZRz) {
            rightYRaw = axis(slot, event, MotionEvent.AXIS_RZ, -1f, 1f);
        } else {
            rightYRaw = 0f;
        }

        int detectLt = detectLeftTriggerAxis(slot, event);
        int detectRt = detectRightTriggerAxis(slot, event);

        float leftTriggerRaw;
        float rightTriggerRaw;
        if (slot.calibration.leftTriggerAxis >= 0) {
            leftTriggerRaw = axis(slot, event, slot.calibration.leftTriggerAxis, 0f, 1f);
        } else if (slot.calibration.leftTriggerKeyCode >= 0) {
            leftTriggerRaw = 0f;
        } else if (detectLt >= 0) {
            leftTriggerRaw = axis(slot, event, detectLt, 0f, 1f);
        } else {
            leftTriggerRaw = 0f;
        }

        if (slot.calibration.rightTriggerAxis >= 0) {
            rightTriggerRaw = axis(slot, event, slot.calibration.rightTriggerAxis, 0f, 1f);
        } else if (slot.calibration.rightTriggerKeyCode >= 0) {
            rightTriggerRaw = 0f;
        } else if (detectRt >= 0) {
            rightTriggerRaw = axis(slot, event, detectRt, 0f, 1f);
        } else {
            rightTriggerRaw = 0f;
        }

        float leftX = applyDeadzone((leftXRaw - slot.calibration.leftCenterX)
                * (slot.calibration.leftXInverted ? -1f : 1f), stickDeadzone);
        float leftY = applyDeadzone((leftYRaw - slot.calibration.leftCenterY)
                * (slot.calibration.leftYInverted ? -1f : 1f), stickDeadzone);
        float rightX = applyDeadzone((rightXRaw - slot.calibration.rightCenterX)
                * (slot.calibration.rightXInverted ? -1f : 1f), stickDeadzone);
        float rightY = applyDeadzone((rightYRaw - slot.calibration.rightCenterY)
                * (slot.calibration.rightYInverted ? -1f : 1f), stickDeadzone);
        slot.leftTriggerAnalog = calibrateTrigger(leftTriggerRaw,
                slot.calibration.leftTriggerRest, slot.calibration.leftTriggerFull);
        slot.rightTriggerAnalog = calibrateTrigger(rightTriggerRaw,
                slot.calibration.rightTriggerRest, slot.calibration.rightTriggerFull);
        updateTriggers(slot);

        for (Map.Entry<GamepadCalibration.Control, GamepadCalibration.Binding> entry
                : slot.calibration.getBindings().entrySet()) {
            GamepadCalibration.Binding b = entry.getValue();
            if (b == null) {
                continue;
            }
            if (b.type == GamepadCalibration.Binding.TYPE_AXIS_POS) {
                float v = axis(slot, event, b.code, -1f, 1f);
                slot.state.setButton(entry.getKey().hidBit, v > 0.5f);
            } else if (b.type == GamepadCalibration.Binding.TYPE_AXIS_NEG) {
                float v = axis(slot, event, b.code, -1f, 1f);
                slot.state.setButton(entry.getKey().hidBit, v < -0.5f);
            }
        }

        float hatX = axis(slot, event, MotionEvent.AXIS_HAT_X, -1f, 1f);
        float hatY = axis(slot, event, MotionEvent.AXIS_HAT_Y, -1f, 1f);
        if (!slot.calibration.hasDpadMappings()) {
            if (!slot.dpadKeyHeld) {
                slot.state.setHat(hatX, hatY);
            }
        } else {
            slot.state.setHat(0f, 0f);
            if (!slot.dpadKeyHeld) {
                if (slot.calibration.getBinding(GamepadCalibration.Control.DPAD_UP) == null) {
                    slot.state.setButton(HidGamepadState.BTN_DPAD_UP, hatY < -0.5f);
                }
                if (slot.calibration.getBinding(GamepadCalibration.Control.DPAD_DOWN) == null) {
                    slot.state.setButton(HidGamepadState.BTN_DPAD_DOWN, hatY > 0.5f);
                }
                if (slot.calibration.getBinding(GamepadCalibration.Control.DPAD_LEFT) == null) {
                    slot.state.setButton(HidGamepadState.BTN_DPAD_LEFT, hatX < -0.5f);
                }
                if (slot.calibration.getBinding(GamepadCalibration.Control.DPAD_RIGHT) == null) {
                    slot.state.setButton(HidGamepadState.BTN_DPAD_RIGHT, hatX > 0.5f);
                }
            }
        }

        slot.state.setLeftStick(leftX, leftY);
        slot.state.setRightStick(rightX, rightY);
        sendReport(slot, false);
        return true;
    }

    private int detectRightXAxis(SlotState slot, MotionEvent event) {
        return slot.calibration.rightXAxis >= 0 ? slot.calibration.rightXAxis
                : (getAxisMode(event != null ? event.getDevice() : null) == AxisMode.XBOX
                        ? (hasAxis(slot, event, MotionEvent.AXIS_RX) ? MotionEvent.AXIS_RX : MotionEvent.AXIS_Z)
                        : MotionEvent.AXIS_Z);
    }

    private int detectRightYAxis(SlotState slot, MotionEvent event) {
        return slot.calibration.rightYAxis >= 0 ? slot.calibration.rightYAxis
                : (getAxisMode(event != null ? event.getDevice() : null) == AxisMode.XBOX
                        ? (hasAxis(slot, event, MotionEvent.AXIS_RY) ? MotionEvent.AXIS_RY : MotionEvent.AXIS_RZ)
                        : MotionEvent.AXIS_RZ);
    }

    private int detectLeftTriggerAxis(SlotState slot, MotionEvent event) {
        if (slot.calibration.leftTriggerAxis >= 0) return slot.calibration.leftTriggerAxis;
        if (hasAxis(slot, event, MotionEvent.AXIS_LTRIGGER)) return MotionEvent.AXIS_LTRIGGER;
        if (hasAxis(slot, event, MotionEvent.AXIS_BRAKE)) return MotionEvent.AXIS_BRAKE;
        int rightX = detectRightXAxis(slot, event);
        if (rightX != MotionEvent.AXIS_Z && hasAxis(slot, event, MotionEvent.AXIS_Z)) {
            return MotionEvent.AXIS_Z;
        }
        if (rightX != MotionEvent.AXIS_RX && hasAxis(slot, event, MotionEvent.AXIS_RX)) {
            return MotionEvent.AXIS_RX;
        }
        return -1;
    }

    private int detectRightTriggerAxis(SlotState slot, MotionEvent event) {
        if (slot.calibration.rightTriggerAxis >= 0) return slot.calibration.rightTriggerAxis;
        if (hasAxis(slot, event, MotionEvent.AXIS_RTRIGGER)) return MotionEvent.AXIS_RTRIGGER;
        if (hasAxis(slot, event, MotionEvent.AXIS_GAS)) return MotionEvent.AXIS_GAS;
        int rightY = detectRightYAxis(slot, event);
        if (rightY != MotionEvent.AXIS_RZ && hasAxis(slot, event, MotionEvent.AXIS_RZ)) {
            return MotionEvent.AXIS_RZ;
        }
        if (rightY != MotionEvent.AXIS_RY && hasAxis(slot, event, MotionEvent.AXIS_RY)) {
            return MotionEvent.AXIS_RY;
        }
        return -1;
    }

    private void updateTriggers(SlotState slot) {
        float left;
        if (slot.calibration.leftTriggerAxis >= 0) {
            left = slot.leftTriggerAnalog;
        } else if (slot.calibration.leftTriggerKeyCode >= 0) {
            left = slot.leftTriggerDigital ? 1f : 0f;
        } else {
            left = slot.hasLeftTriggerAxis ? slot.leftTriggerAnalog : (slot.leftTriggerDigital ? 1f : 0f);
        }
        float right;
        if (slot.calibration.rightTriggerAxis >= 0) {
            right = slot.rightTriggerAnalog;
        } else if (slot.calibration.rightTriggerKeyCode >= 0) {
            right = slot.rightTriggerDigital ? 1f : 0f;
        } else {
            right = slot.hasRightTriggerAxis ? slot.rightTriggerAnalog : (slot.rightTriggerDigital ? 1f : 0f);
        }
        slot.state.setTriggers(left, right);
    }

    private void sendReport(SlotState slot, boolean force) {
        if (controls == null) {
            return;
        }
        byte[] report = slot.state.buildReport();
        if (force || !Arrays.equals(report, slot.lastReport)) {
            controls.sendUhidInput(slot.hidId, report);
            slot.lastReport = report;
        }
    }

    public void handleUhidOutput(int hidId, byte[] data) {
        int deviceId = slotManager.getDeviceIdForHid(hidId);
        if (deviceId == -1) {
            return;
        }
        InputDevice device = InputDevice.getDevice(deviceId);
        if (!rumbleEnabled || device == null) {
            return;
        }
        int[] motors = HidGamepadState.parseRumbleOutput(data);
        int left = motors[0];
        int right = motors[1];
        int maxAmp = Math.max(left, right);

        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                android.os.VibratorManager vm = device.getVibratorManager();
                int[] vibratorIds = vm.getVibratorIds();
                if (vibratorIds.length > 0) {
                    if (maxAmp == 0) {
                        vm.cancel();
                    } else if (vibratorIds.length >= 2) {
                        vm.cancel();
                        android.os.CombinedVibration.ParallelCombination combo =
                                android.os.CombinedVibration.startParallel();
                        if (left > 0) {
                            combo.addVibrator(vibratorIds[0],
                                    android.os.VibrationEffect.createOneShot(250, left));
                        }
                        if (right > 0) {
                            combo.addVibrator(vibratorIds[1],
                                    android.os.VibrationEffect.createOneShot(250, right));
                        }
                        vm.vibrate(combo.combine());
                    } else {
                        vm.vibrate(android.os.CombinedVibration.createParallel(
                                android.os.VibrationEffect.createOneShot(250, maxAmp)));
                    }
                }
            } else {
                @SuppressWarnings("deprecation")
                android.os.Vibrator vibrator = device.getVibrator();
                if (vibrator.hasVibrator()) {
                    if (maxAmp == 0) {
                        vibrator.cancel();
                    } else {
                        vibrator.vibrate(android.os.VibrationEffect.createOneShot(250, maxAmp));
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void notifyActiveGamepadsChanged() {
        if (listener != null) {
            int count = slotManager.getActiveCount();
            String primaryName = defaultGamepadName();
            for (SlotState slot : slots.values()) {
                primaryName = slot.deviceName;
                break;
            }
            listener.onActiveGamepadsChanged(count, primaryName);
        }
    }

    private AxisMode getAxisMode(InputDevice device) {
        if (axisMode != AxisMode.AUTO) {
            return axisMode;
        }
        InputDevice target = device != null ? device : (slots.isEmpty() ? null : InputDevice.getDevice(slotManager.getDeviceIdForHid(3)));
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

        if (vendor == 0x045E) {
            return AxisMode.XBOX;
        }
        if (vendor == 0x054C || vendor == 0x057E) {
            return AxisMode.PLAYSTATION;
        }
        if (hasAxisForMode(null, device, MotionEvent.AXIS_LTRIGGER)
                || hasAxisForMode(null, device, MotionEvent.AXIS_RTRIGGER)) {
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
        if (hasAxisForMode(null, device, MotionEvent.AXIS_RX)
                || hasAxisForMode(null, device, MotionEvent.AXIS_RY)) {
            return AxisMode.XBOX;
        }
        return AxisMode.PLAYSTATION;
    }

    private boolean hasAxisForMode(SlotState slot, InputDevice device, int axis) {
        if (device == null) {
            return slot != null && slot.ranges.containsKey(axis);
        }
        // Also query with the device's actual sources: many controllers
        // combine SOURCE_JOYSTICK with SOURCE_BUTTON/SOURCE_DPAD, and
        // getMotionRange(axis, SOURCE_JOYSTICK) returns null in that case.
        if (device.getMotionRange(axis, device.getSources()) != null) {
            return true;
        }
        if (device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null) {
            return true;
        }
        if (device.getMotionRange(axis, InputDevice.SOURCE_GAMEPAD) != null) {
            return true;
        }
        return slot != null && device.getId() == slot.layoutDeviceId && slot.ranges.containsKey(axis);
    }

    private void updateLayout(SlotState slot, InputDevice device) {
        if (device == null) {
            return;
        }
        int id = device.getId();
        if (id == slot.layoutDeviceId) {
            return;
        }
        slot.layoutDeviceId = id;
        slot.ranges.clear();
        for (InputDevice.MotionRange range : device.getMotionRanges()) {
            slot.ranges.put(range.getAxis(), range);
        }
        AxisMode resolved = resolveAxisMode(device);
        resolvedAxisModes.put(id, resolved);
        int rightXAxis = slot.calibration.rightXAxis >= 0 ? slot.calibration.rightXAxis
                : (resolved == AxisMode.XBOX
                        ? (hasAxisForMode(slot, device, MotionEvent.AXIS_RX) ? MotionEvent.AXIS_RX : MotionEvent.AXIS_Z)
                        : MotionEvent.AXIS_Z);
        int rightYAxis = slot.calibration.rightYAxis >= 0 ? slot.calibration.rightYAxis
                : (resolved == AxisMode.XBOX
                        ? (hasAxisForMode(slot, device, MotionEvent.AXIS_RY) ? MotionEvent.AXIS_RY : MotionEvent.AXIS_RZ)
                        : MotionEvent.AXIS_RZ);
        slot.hasLeftTriggerAxis = hasAxisForMode(slot, device, MotionEvent.AXIS_LTRIGGER)
                || hasAxisForMode(slot, device, MotionEvent.AXIS_BRAKE)
                || (rightXAxis != MotionEvent.AXIS_Z && rightYAxis != MotionEvent.AXIS_Z
                        && hasAxisForMode(slot, device, MotionEvent.AXIS_Z))
                || (rightXAxis != MotionEvent.AXIS_RX && rightYAxis != MotionEvent.AXIS_RX
                        && hasAxisForMode(slot, device, MotionEvent.AXIS_RX));
        slot.hasRightTriggerAxis = hasAxisForMode(slot, device, MotionEvent.AXIS_RTRIGGER)
                || hasAxisForMode(slot, device, MotionEvent.AXIS_GAS)
                || (rightXAxis != MotionEvent.AXIS_RZ && rightYAxis != MotionEvent.AXIS_RZ
                        && hasAxisForMode(slot, device, MotionEvent.AXIS_RZ))
                || (rightXAxis != MotionEvent.AXIS_RY && rightYAxis != MotionEvent.AXIS_RY
                        && hasAxisForMode(slot, device, MotionEvent.AXIS_RY));
    }

    private boolean hasAxis(SlotState slot, MotionEvent event, int axis) {
        InputDevice device = event != null ? event.getDevice() : null;
        if (device != null && event != null && device.getMotionRange(axis, event.getSource()) != null) {
            return true;
        }
        return slot != null && slot.ranges.containsKey(axis);
    }

    private float axis(SlotState slot, MotionEvent event, int axis, float minValue, float maxValue) {
        if (event == null) {
            return minValue < 0f ? 0f : minValue;
        }
        InputDevice device = event.getDevice();
        InputDevice.MotionRange range = device != null
                ? device.getMotionRange(axis, event.getSource()) : null;
        if (range == null && slot != null) {
            range = slot.ranges.get(axis);
        }
        if (range == null) {
            float raw = event.getAxisValue(axis);
            return Math.max(minValue, Math.min(maxValue, raw));
        }
        float value = event.getAxisValue(axis);
        float min = range.getMin();
        float max = range.getMax();
        if (max <= min) {
            return minValue < 0 ? 0f : minValue;
        }
        float normalized = (value - min) / (max - min);
        return minValue + normalized * (maxValue - minValue);
    }

    public static float calibrateTrigger(float value, float rest, float full) {
        float span = full - rest;
        if (Math.abs(span) < 0.05f) {
            return Math.max(0f, Math.min(1f, value));
        }
        return Math.max(0f, Math.min(1f, (value - rest) / span));
    }
}
