package org.scrcpyandroid.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDialog;

import com.google.android.material.button.MaterialButton;

import org.scrcpyandroid.R;
import org.scrcpyandroid.scrcpy.GamepadCalibration;
import org.scrcpyandroid.scrcpy.GamepadCalibration.Binding;
import org.scrcpyandroid.scrcpy.GamepadCalibration.Control;
import org.scrcpyandroid.scrcpy.GamepadController;
import org.scrcpyandroid.scrcpy.HidGamepadState;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Minimalist Steam-style interactive button-mapping and analog calibration
 * dialog. Prompts control-by-control on a large visual gamepad diagram,
 * supports 2-button hold-to-skip, auto-calibrates trigger range and stick
 * centers on release, and auto-saves after every step.
 */
public final class CalibrationDialog extends AppCompatDialog {

    private static final Control[] STEPS = Control.values();
    private static final long SKIP_HOLD_MS = 650L;
    private static final long CLOSE_HOLD_MS = 700L;
    private static final long ADVANCE_DELAY_MS = 220L;

    private static final int[] FALLBACK_AXES = {
            MotionEvent.AXIS_X, MotionEvent.AXIS_Y,
            MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
            MotionEvent.AXIS_RX, MotionEvent.AXIS_RY,
            MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
            MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS,
            MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y
    };

    private final int deviceId;
    private final String deviceKey;
    private final boolean testOnly;
    private final GamepadController gamepad = new GamepadController();
    private final GamepadController previewGamepad = new GamepadController();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GamepadCalibration calibration;

    private final Set<Integer> heldKeys = new HashSet<>();
    private final Map<Integer, Float> restStick = new HashMap<>();
    private final Map<Integer, Float> restTrigger = new HashMap<>();

    private int stepIndex;
    private boolean advancing;
    private boolean waitingAllKeysUp;

    // Pending capture state for the active control
    private int pendingKeyCode = -1;
    private int latchedAxis = -1;
    private float latchedRest;
    private float latchedPeak;
    private boolean latchedPositive;

    // 2-button hold-to-skip state
    private boolean skipComboActive;
    private long skipComboStarted;

    // Hold-A-to-close state in test mode
    private boolean closeHoldActive;
    private long closeHoldStarted;

    private ProgressBar stepProgress;
    private TextView skipTip;
    private GamepadDiagramView diagramView;
    private TextView liveFeedback;
    private ProgressBar liveBar;
    private MaterialButton skipButton;

    public CalibrationDialog(@NonNull Context context, int deviceId, String deviceKey, String deviceName) {
        this(context, deviceId, deviceKey, deviceName, false);
    }

    public CalibrationDialog(@NonNull Context context, int deviceId, String deviceKey,
                             String deviceName, boolean testOnly) {
        super(context);
        this.deviceId = deviceId;
        this.deviceKey = deviceKey;
        this.testOnly = testOnly;
        this.calibration = GamepadCalibration.load(context, deviceKey);
        this.gamepad.setCalibration(new GamepadCalibration());
        setTitle(context.getString(testOnly ? R.string.cal_test_title : R.string.cal_title, deviceName));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (getWindow() != null) {
            float density = getContext().getResources().getDisplayMetrics().density;
            int screenW = getContext().getResources().getDisplayMetrics().widthPixels;
            int maxW = Math.round(760 * density);
            int width = Math.min((int) (screenW * 0.94f), maxW);
            getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.dialog_calibration);

        View root = findViewById(R.id.cal_root);
        ImageButton closeButton = root.findViewById(R.id.cal_close);
        stepProgress = root.findViewById(R.id.cal_step_progress);
        skipTip = root.findViewById(R.id.cal_skip_tip);
        diagramView = root.findViewById(R.id.cal_diagram);
        liveFeedback = root.findViewById(R.id.cal_live_feedback);
        liveBar = root.findViewById(R.id.cal_live_bar);
        skipButton = root.findViewById(R.id.cal_skip);
        MaterialButton resetButton = root.findViewById(R.id.cal_reset);

        closeButton.setOnClickListener(v -> dismiss());
        skipButton.setOnClickListener(v -> skipCurrentStep());
        resetButton.setOnClickListener(v -> {
            calibration.reset();
            calibration.save(getContext(), deviceKey);
            enterStep(0);
        });

        if (testOnly) {
            skipButton.setVisibility(View.GONE);
            resetButton.setVisibility(View.GONE);
            enterStep(STEPS.length);
        } else {
            enterStep(0);
        }
    }

    private void enterStep(int index) {
        handler.removeCallbacks(advanceRunnable);
        handler.removeCallbacks(skipComboTick);
        handler.removeCallbacks(closeHoldTick);
        stepIndex = index;
        advancing = false;
        pendingKeyCode = -1;
        latchedAxis = -1;
        skipComboActive = false;
        closeHoldActive = false;
        liveBar.setVisibility(View.INVISIBLE);
        liveBar.setProgress(0);

        if (stepIndex < STEPS.length) {
            Control ctrl = STEPS[stepIndex];
            stepProgress.setProgress((stepIndex * 100) / STEPS.length);
            skipTip.setText(R.string.cal_skip_tip);
            diagramView.clearLiveState();
            diagramView.setActiveControl(ctrl);
            liveFeedback.setText(R.string.cal_status_waiting);
            skipButton.setEnabled(true);
            skipButton.setVisibility(View.VISIBLE);
            refreshDiagramMapped();
        } else {
            stepProgress.setProgress(100);
            skipTip.setText(R.string.cal_test_tip);
            diagramView.setActiveControl(null);
            previewGamepad.setCalibration(calibration);
            previewGamepad.setPreviewMode(true);
            updateLivePreviewDiagram();
            liveFeedback.setText(testOnly ? R.string.cal_test_ready : R.string.cal_done_title);
            skipButton.setEnabled(false);
            skipButton.setVisibility(testOnly ? View.GONE : View.INVISIBLE);
        }
    }

    private void refreshDiagramMapped() {
        EnumSet<Control> mapped = EnumSet.noneOf(Control.class);
        for (Control ctrl : STEPS) {
            if (calibration.isControlMapped(ctrl)) {
                mapped.add(ctrl);
            }
        }
        diagramView.setMappedControls(mapped);
    }

    private void skipCurrentStep() {
        if (stepIndex >= STEPS.length || advancing) {
            return;
        }
        Control ctrl = STEPS[stepIndex];
        calibration.clearControl(ctrl);
        calibration.save(getContext(), deviceKey);
        pendingKeyCode = -1;
        latchedAxis = -1;
        skipComboActive = false;
        handler.removeCallbacks(skipComboTick);
        liveBar.setVisibility(View.INVISIBLE);
        enterStep(stepIndex + 1);
    }

    private void commitAndAdvance(String assignedLabel) {
        calibration.save(getContext(), deviceKey);
        advancing = true;
        pendingKeyCode = -1;
        latchedAxis = -1;
        liveBar.setVisibility(View.INVISIBLE);
        liveFeedback.setText(getContext().getString(R.string.cal_status_assigned, assignedLabel));
        refreshDiagramMapped();
        handler.removeCallbacks(advanceRunnable);
        handler.postDelayed(advanceRunnable, ADVANCE_DELAY_MS);
    }

    private final Runnable advanceRunnable = () -> enterStep(stepIndex + 1);

    private final Runnable skipComboTick = new Runnable() {
        @Override
        public void run() {
            if (!skipComboActive || stepIndex >= STEPS.length) {
                return;
            }
            long elapsed = SystemClock.uptimeMillis() - skipComboStarted;
            int pct = (int) Math.min(100L, (elapsed * 100L) / SKIP_HOLD_MS);
            liveBar.setVisibility(View.VISIBLE);
            liveBar.setProgress(pct);
            liveFeedback.setText(R.string.cal_status_skipping);
            if (elapsed >= SKIP_HOLD_MS) {
                waitingAllKeysUp = true;
                skipCurrentStep();
                return;
            }
            handler.postDelayed(this, 30L);
        }
    };

    private final Runnable closeHoldTick = new Runnable() {
        @Override
        public void run() {
            if (!closeHoldActive || stepIndex < STEPS.length) {
                return;
            }
            long elapsed = SystemClock.uptimeMillis() - closeHoldStarted;
            int pct = (int) Math.min(100L, (elapsed * 100L) / CLOSE_HOLD_MS);
            liveBar.setVisibility(View.VISIBLE);
            liveBar.setProgress(pct);
            liveFeedback.setText(R.string.cal_status_closing);
            if (elapsed >= CLOSE_HOLD_MS) {
                dismiss();
                return;
            }
            handler.postDelayed(this, 30L);
        }
    };

    private void updateLivePreviewDiagram() {
        HidGamepadState st = previewGamepad.getState();
        int btns = st.getButtons();
        EnumSet<Control> pressed = EnumSet.noneOf(Control.class);
        for (Control ctrl : STEPS) {
            if (ctrl.hidBit != 0 && (btns & ctrl.hidBit) != 0) {
                pressed.add(ctrl);
            }
        }
        if (st.getHatY() < -0.5f) pressed.add(Control.DPAD_UP);
        if (st.getHatY() > 0.5f) pressed.add(Control.DPAD_DOWN);
        if (st.getHatX() < -0.5f) pressed.add(Control.DPAD_LEFT);
        if (st.getHatX() > 0.5f) pressed.add(Control.DPAD_RIGHT);

        diagramView.setLiveState(pressed,
                st.getLeftX(), st.getLeftY(),
                st.getRightX(), st.getRightY(),
                st.getLeftTrigger(), st.getRightTrigger());

        boolean aDown = (btns & HidGamepadState.BTN_SOUTH) != 0;
        if (aDown) {
            if (!closeHoldActive) {
                closeHoldActive = true;
                closeHoldStarted = SystemClock.uptimeMillis();
                handler.removeCallbacks(closeHoldTick);
                handler.post(closeHoldTick);
            }
        } else if (closeHoldActive) {
            closeHoldActive = false;
            handler.removeCallbacks(closeHoldTick);
            liveBar.setVisibility(View.INVISIBLE);
            liveFeedback.setText(testOnly ? R.string.cal_test_ready : R.string.cal_done_title);
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(@NonNull MotionEvent ev) {
        if (onMotion(ev)) {
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        if (onKey(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** Captures gamepad button presses for assignment, skip combo, or live test mode. */
    public boolean onKey(KeyEvent event) {
        if (event.getDevice() == null || event.getDevice().getId() != deviceId) {
            return false;
        }
        if (stepIndex >= STEPS.length) {
            previewGamepad.handleKeyEvent(event);
            updateLivePreviewDiagram();
            return true;
        }
        int action = event.getAction();
        int keyCode = event.getKeyCode();

        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() > 0) {
                return true;
            }
            heldKeys.add(keyCode);

            if (stepIndex >= STEPS.length || advancing || waitingAllKeysUp) {
                return true;
            }

            if (heldKeys.size() >= 2) {
                pendingKeyCode = -1;
                latchedAxis = -1;
                if (!skipComboActive) {
                    skipComboActive = true;
                    skipComboStarted = SystemClock.uptimeMillis();
                    handler.removeCallbacks(skipComboTick);
                    handler.post(skipComboTick);
                }
                return true;
            }

            Control ctrl = STEPS[stepIndex];
            if (ctrl.kind == Control.Kind.BUTTON
                    || ((ctrl.kind == Control.Kind.DPAD || ctrl.kind == Control.Kind.TRIGGER)
                    && latchedAxis < 0)) {
                pendingKeyCode = keyCode;
                liveFeedback.setText(getContext().getString(
                        R.string.cal_status_detected, GamepadCalibration.formatKeyCode(keyCode)));
            }
            return true;
        }

        if (action == KeyEvent.ACTION_UP) {
            heldKeys.remove(keyCode);

            if (skipComboActive) {
                skipComboActive = false;
                handler.removeCallbacks(skipComboTick);
                liveBar.setVisibility(View.INVISIBLE);
                if (!heldKeys.isEmpty()) {
                    waitingAllKeysUp = true;
                }
                if (stepIndex < STEPS.length && !advancing) {
                    liveFeedback.setText(R.string.cal_status_waiting);
                }
                return true;
            }

            if (waitingAllKeysUp) {
                if (heldKeys.isEmpty()) {
                    waitingAllKeysUp = false;
                }
                return true;
            }

            if (stepIndex < STEPS.length && !advancing && pendingKeyCode == keyCode) {
                Control ctrl = STEPS[stepIndex];
                if (ctrl.kind == Control.Kind.BUTTON
                        || (ctrl.kind == Control.Kind.DPAD && latchedAxis < 0)) {
                    Binding binding = Binding.key(keyCode);
                    calibration.setBinding(ctrl, binding);
                    commitAndAdvance(binding.describe());
                } else if (ctrl.kind == Control.Kind.TRIGGER && latchedAxis < 0) {
                    applyDigitalTrigger(ctrl, keyCode);
                    commitAndAdvance(GamepadCalibration.formatKeyCode(keyCode));
                }
            }
            return true;
        }

        return true;
    }

    /** Captures analog axes for triggers, sticks, hat-based D-pads, or live test mode. */
    public boolean onMotion(MotionEvent event) {
        if (event.getDevice() == null || event.getDevice().getId() != deviceId) {
            return false;
        }
        if (stepIndex >= STEPS.length) {
            previewGamepad.handleMotionEvent(event);
            updateLivePreviewDiagram();
            return true;
        }
        List<Integer> axes = collectAxes(event.getDevice());
        updateRestBaselines(event, axes);

        if (stepIndex >= STEPS.length || advancing || waitingAllKeysUp || skipComboActive) {
            return true;
        }

        Control ctrl = STEPS[stepIndex];
        switch (ctrl.kind) {
            case DPAD:
                handleDpadMotion(event, axes, ctrl);
                break;
            case TRIGGER:
                handleTriggerMotion(event, axes, ctrl);
                break;
            case STICK:
                handleStickMotion(event, axes, ctrl);
                break;
            default:
                break;
        }
        return true;
    }

    private void handleDpadMotion(MotionEvent event, List<Integer> axes, Control ctrl) {
        if (latchedAxis < 0) {
            int bestAxis = -1;
            float bestDelta = 0.60f;
            boolean bestPos = true;
            for (int axis : axes) {
                if (isExcludedForDpad(axis)) {
                    continue;
                }
                float rest = getRestStick(axis);
                float val = gamepad.normalizeAxis(event, axis, -1f, 1f);
                float delta = val - rest;
                if (Math.abs(delta) >= bestDelta) {
                    bestDelta = Math.abs(delta);
                    bestAxis = axis;
                    bestPos = delta > 0f;
                }
            }
            if (bestAxis >= 0) {
                latchedAxis = bestAxis;
                latchedRest = getRestStick(bestAxis);
                latchedPositive = bestPos;
                pendingKeyCode = -1;
                Binding preview = Binding.axis(latchedAxis, latchedPositive);
                liveFeedback.setText(getContext().getString(
                        R.string.cal_status_detected, preview.describe()));
            }
        } else {
            float val = gamepad.normalizeAxis(event, latchedAxis, -1f, 1f);
            if (Math.abs(val - latchedRest) < 0.25f) {
                Binding binding = Binding.axis(latchedAxis, latchedPositive);
                calibration.setBinding(ctrl, binding);
                commitAndAdvance(binding.describe());
            }
        }
    }

    private void handleTriggerMotion(MotionEvent event, List<Integer> axes, Control ctrl) {
        if (latchedAxis < 0) {
            int bestAxis = -1;
            float bestDelta = 0.30f;
            float bestVal = 0f;
            float bestRest = 0f;
            for (int axis : axes) {
                if (isExcludedForTrigger(axis, ctrl)) {
                    continue;
                }
                float rest = getRestTrigger(axis);
                float val = gamepad.normalizeAxis(event, axis, 0f, 1f);
                float delta = Math.abs(val - rest);
                if (delta >= bestDelta) {
                    bestDelta = delta;
                    bestAxis = axis;
                    bestVal = val;
                    bestRest = rest;
                }
            }
            if (bestAxis >= 0) {
                latchedAxis = bestAxis;
                latchedRest = bestRest;
                latchedPeak = bestVal;
                pendingKeyCode = -1;
                updateTriggerLiveUi(bestAxis, bestVal);
            }
        } else {
            float val = gamepad.normalizeAxis(event, latchedAxis, 0f, 1f);
            float curTravel = Math.abs(val - latchedRest);
            float peakTravel = Math.abs(latchedPeak - latchedRest);
            if (curTravel > peakTravel) {
                latchedPeak = val;
                peakTravel = curTravel;
            }
            updateTriggerLiveUi(latchedAxis, val);

            if (peakTravel >= 0.30f && curTravel <= Math.max(0.12f, peakTravel * 0.25f)) {
                applyAnalogTrigger(ctrl, latchedAxis, latchedRest, latchedPeak);
                String desc = calibration.describeControl(ctrl);
                commitAndAdvance(desc != null ? desc : GamepadCalibration.formatAxis(latchedAxis));
            }
        }
    }

    private void updateTriggerLiveUi(int axis, float currentVal) {
        float peakTravel = Math.max(0.30f, Math.abs(latchedPeak - latchedRest));
        int pct = Math.round(Math.min(1f, Math.abs(currentVal - latchedRest) / peakTravel) * 100f);
        liveBar.setVisibility(View.VISIBLE);
        liveBar.setProgress(pct);
        String label = String.format(Locale.US, "%s (%.2f→%.2f)",
                GamepadCalibration.formatAxis(axis), latchedRest, latchedPeak);
        liveFeedback.setText(getContext().getString(R.string.cal_status_detected, label));
    }

    private void handleStickMotion(MotionEvent event, List<Integer> axes, Control ctrl) {
        if (latchedAxis < 0) {
            int bestAxis = -1;
            float bestDelta = 0.55f;
            float bestRest = 0f;
            boolean bestPos = true;
            for (int axis : axes) {
                if (isExcludedForStick(axis, ctrl)) {
                    continue;
                }
                float rest = getRestStick(axis);
                float val = gamepad.normalizeAxis(event, axis, -1f, 1f);
                float delta = val - rest;
                if (Math.abs(delta) >= bestDelta) {
                    bestDelta = Math.abs(delta);
                    bestAxis = axis;
                    bestRest = rest;
                    bestPos = delta > 0f;
                }
            }
            if (bestAxis >= 0) {
                latchedAxis = bestAxis;
                latchedRest = bestRest;
                latchedPositive = bestPos;
                updateStickLiveUi(bestAxis, bestDelta);
            }
        } else {
            float val = gamepad.normalizeAxis(event, latchedAxis, -1f, 1f);
            float travel = Math.abs(val - latchedRest);
            updateStickLiveUi(latchedAxis, travel);

            if (travel < 0.22f) {
                applyStickAxis(ctrl, latchedAxis, latchedRest, !latchedPositive);
                String desc = calibration.describeControl(ctrl);
                commitAndAdvance(desc != null ? desc : GamepadCalibration.formatAxis(latchedAxis));
            }
        }
    }

    private void updateStickLiveUi(int axis, float travel) {
        liveBar.setVisibility(View.VISIBLE);
        liveBar.setProgress(Math.round(Math.min(1f, travel) * 100f));
        String label = GamepadCalibration.formatAxis(axis) + (latchedPositive ? "" : " (inv)");
        liveFeedback.setText(getContext().getString(R.string.cal_status_detected, label));
    }

    private boolean isExcludedForDpad(int axis) {
        if (axis == MotionEvent.AXIS_LTRIGGER || axis == MotionEvent.AXIS_RTRIGGER
                || axis == MotionEvent.AXIS_BRAKE || axis == MotionEvent.AXIS_GAS) {
            return true;
        }
        if (axis == calibration.leftTriggerAxis || axis == calibration.rightTriggerAxis) {
            return true;
        }
        if (axis == calibration.leftXAxis || axis == calibration.leftYAxis
                || axis == calibration.rightXAxis || axis == calibration.rightYAxis) {
            return true;
        }
        return false;
    }

    private boolean isExcludedForTrigger(int axis, Control ctrl) {
        if (axis == MotionEvent.AXIS_HAT_X || axis == MotionEvent.AXIS_HAT_Y) {
            return true;
        }
        if (ctrl == Control.TRIGGER_LT && calibration.rightTriggerAxis == axis) {
            return true;
        }
        if (ctrl == Control.TRIGGER_RT && calibration.leftTriggerAxis == axis) {
            return true;
        }
        return false;
    }

    private boolean isExcludedForStick(int axis, Control ctrl) {
        if (axis == MotionEvent.AXIS_HAT_X || axis == MotionEvent.AXIS_HAT_Y) {
            return true;
        }
        if (axis == calibration.leftTriggerAxis || axis == calibration.rightTriggerAxis) {
            return true;
        }
        if (ctrl != Control.STICK_LEFT_X && axis == calibration.leftXAxis) return true;
        if (ctrl != Control.STICK_LEFT_Y && axis == calibration.leftYAxis) return true;
        if (ctrl != Control.STICK_RIGHT_X && axis == calibration.rightXAxis) return true;
        if (ctrl != Control.STICK_RIGHT_Y && axis == calibration.rightYAxis) return true;
        return false;
    }

    private void applyAnalogTrigger(Control ctrl, int axis, float rest, float full) {
        if (ctrl == Control.TRIGGER_LT) {
            calibration.leftTriggerAxis = axis;
            calibration.leftTriggerKeyCode = -1;
            calibration.leftTriggerRest = rest;
            calibration.leftTriggerFull = full;
        } else if (ctrl == Control.TRIGGER_RT) {
            calibration.rightTriggerAxis = axis;
            calibration.rightTriggerKeyCode = -1;
            calibration.rightTriggerRest = rest;
            calibration.rightTriggerFull = full;
        }
    }

    private void applyDigitalTrigger(Control ctrl, int keyCode) {
        if (ctrl == Control.TRIGGER_LT) {
            calibration.leftTriggerAxis = -1;
            calibration.leftTriggerKeyCode = keyCode;
            calibration.leftTriggerRest = 0f;
            calibration.leftTriggerFull = 1f;
        } else if (ctrl == Control.TRIGGER_RT) {
            calibration.rightTriggerAxis = -1;
            calibration.rightTriggerKeyCode = keyCode;
            calibration.rightTriggerRest = 0f;
            calibration.rightTriggerFull = 1f;
        }
    }

    private void applyStickAxis(Control ctrl, int axis, float center, boolean inverted) {
        switch (ctrl) {
            case STICK_LEFT_X:
                calibration.leftXAxis = axis;
                calibration.leftCenterX = center;
                calibration.leftXInverted = inverted;
                break;
            case STICK_LEFT_Y:
                calibration.leftYAxis = axis;
                calibration.leftCenterY = center;
                calibration.leftYInverted = inverted;
                break;
            case STICK_RIGHT_X:
                calibration.rightXAxis = axis;
                calibration.rightCenterX = center;
                calibration.rightXInverted = inverted;
                break;
            case STICK_RIGHT_Y:
                calibration.rightYAxis = axis;
                calibration.rightCenterY = center;
                calibration.rightYInverted = inverted;
                break;
            default:
                break;
        }
    }

    private List<Integer> collectAxes(InputDevice device) {
        List<Integer> list = new ArrayList<>();
        if (device != null) {
            for (InputDevice.MotionRange range : device.getMotionRanges()) {
                int axis = range.getAxis();
                if (!list.contains(axis)) {
                    list.add(axis);
                }
            }
        }
        if (list.isEmpty()) {
            for (int axis : FALLBACK_AXES) {
                list.add(axis);
            }
        }
        return list;
    }

    private void updateRestBaselines(MotionEvent event, List<Integer> axes) {
        boolean refineQuietly = stepIndex < STEPS.length
                && STEPS[stepIndex].kind == Control.Kind.BUTTON
                && latchedAxis < 0;
        for (int axis : axes) {
            if (axis == MotionEvent.AXIS_HAT_X || axis == MotionEvent.AXIS_HAT_Y) {
                continue;
            }
            float stickVal = gamepad.normalizeAxis(event, axis, -1f, 1f);
            float trigVal = gamepad.normalizeAxis(event, axis, 0f, 1f);
            Float existingStick = restStick.get(axis);
            if (existingStick == null) {
                restStick.put(axis, stickVal);
            } else if (refineQuietly && Math.abs(stickVal - existingStick) < 0.15f) {
                restStick.put(axis, existingStick * 0.85f + stickVal * 0.15f);
            }
            Float existingTrig = restTrigger.get(axis);
            if (existingTrig == null) {
                restTrigger.put(axis, trigVal);
            } else if (refineQuietly && Math.abs(trigVal - existingTrig) < 0.15f) {
                restTrigger.put(axis, existingTrig * 0.85f + trigVal * 0.15f);
            }
        }
    }

    private float getRestStick(int axis) {
        if (axis == MotionEvent.AXIS_HAT_X || axis == MotionEvent.AXIS_HAT_Y) {
            return 0f;
        }
        Float v = restStick.get(axis);
        return v != null ? v : 0f;
    }

    private float getRestTrigger(int axis) {
        Float v = restTrigger.get(axis);
        return v != null ? v : 0f;
    }

    @Override
    public void dismiss() {
        handler.removeCallbacksAndMessages(null);
        super.dismiss();
    }
}
