package org.scrcpyandroid;

import android.view.KeyEvent;
import android.view.MotionEvent;

import org.junit.Test;
import org.scrcpyandroid.scrcpy.GamepadCalibration;
import org.scrcpyandroid.scrcpy.GamepadCalibration.Binding;
import org.scrcpyandroid.scrcpy.GamepadCalibration.Control;
import org.scrcpyandroid.scrcpy.GamepadController;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class GamepadCalibrationTest {

    @Test
    public void bindingSerializeAndParseRoundTrip() {
        Binding key = Binding.key(KeyEvent.KEYCODE_BUTTON_A);
        assertEquals(key, Binding.parse(key.serialize()));

        Binding axisPos = Binding.axis(MotionEvent.AXIS_HAT_X, true);
        assertEquals(axisPos, Binding.parse(axisPos.serialize()));

        Binding axisNeg = Binding.axis(MotionEvent.AXIS_HAT_Y, false);
        assertEquals(axisNeg, Binding.parse(axisNeg.serialize()));

        assertNull(Binding.parse(null));
        assertNull(Binding.parse(""));
        assertNull(Binding.parse("invalid:123"));
    }

    @Test
    public void clearAndResetControls() {
        GamepadCalibration cal = new GamepadCalibration();
        cal.setBinding(Control.BTN_A, Binding.key(KeyEvent.KEYCODE_BUTTON_B));
        cal.leftTriggerAxis = MotionEvent.AXIS_LTRIGGER;
        cal.leftTriggerRest = 0.05f;
        cal.leftTriggerFull = 0.95f;
        cal.rightXAxis = MotionEvent.AXIS_Z;
        cal.rightXInverted = true;

        assertTrue(cal.isControlMapped(Control.BTN_A));
        assertTrue(cal.isControlMapped(Control.TRIGGER_LT));
        assertTrue(cal.isControlMapped(Control.STICK_RIGHT_X));
        assertTrue(cal.hasButtonMappings());
        assertTrue(cal.hasAxisOverrides());

        cal.clearControl(Control.TRIGGER_LT);
        assertFalse(cal.isControlMapped(Control.TRIGGER_LT));
        assertEquals(-1, cal.leftTriggerAxis);
        assertEquals(0f, cal.leftTriggerRest, 0.0001f);
        assertEquals(1f, cal.leftTriggerFull, 0.0001f);

        cal.reset();
        assertFalse(cal.hasButtonMappings());
        assertFalse(cal.hasAxisOverrides());
        assertFalse(cal.isControlMapped(Control.BTN_A));
        assertFalse(cal.isControlMapped(Control.STICK_RIGHT_X));
        assertFalse(cal.rightXInverted);
    }

    @Test
    public void calibrateTriggerHandlesNormalAndInvertedRanges() {
        // Normal range: rest 0.1, full 0.9
        assertEquals(0f, GamepadController.calibrateTrigger(0.1f, 0.1f, 0.9f), 0.001f);
        assertEquals(0.5f, GamepadController.calibrateTrigger(0.5f, 0.1f, 0.9f), 0.001f);
        assertEquals(1f, GamepadController.calibrateTrigger(0.9f, 0.1f, 0.9f), 0.001f);

        // Inverted range: rest 1.0, full 0.0
        assertEquals(0f, GamepadController.calibrateTrigger(1.0f, 1.0f, 0.0f), 0.001f);
        assertEquals(0.5f, GamepadController.calibrateTrigger(0.5f, 1.0f, 0.0f), 0.001f);
        assertEquals(1f, GamepadController.calibrateTrigger(0.0f, 1.0f, 0.0f), 0.001f);
    }

    @Test
    public void calibrateTriggerClampsOutOfRangeValues() {
        // Normal range: rest 0.1, full 0.9
        assertEquals(0f, GamepadController.calibrateTrigger(-0.5f, 0.1f, 0.9f), 0.001f);
        assertEquals(0f, GamepadController.calibrateTrigger(0.05f, 0.1f, 0.9f), 0.001f);
        assertEquals(1f, GamepadController.calibrateTrigger(0.95f, 0.1f, 0.9f), 0.001f);
        assertEquals(1f, GamepadController.calibrateTrigger(2.0f, 0.1f, 0.9f), 0.001f);

        // Inverted range: rest 0.9, full 0.1
        assertEquals(0f, GamepadController.calibrateTrigger(1.5f, 0.9f, 0.1f), 0.001f);
        assertEquals(1f, GamepadController.calibrateTrigger(-0.2f, 0.9f, 0.1f), 0.001f);
    }

    @Test
    public void calibrateTriggerFallsBackToClampedRawWhenSpanIsTooSmall() {
        // |full - rest| < 0.05 falls back to clamping raw value to [0, 1].
        assertEquals(0.4f, GamepadController.calibrateTrigger(0.4f, 0.5f, 0.5f), 0.001f);
        assertEquals(0.4f, GamepadController.calibrateTrigger(0.4f, 0.5f, 0.54f), 0.001f);
        assertEquals(0.4f, GamepadController.calibrateTrigger(0.4f, 0.54f, 0.5f), 0.001f);
        assertEquals(0f, GamepadController.calibrateTrigger(-0.3f, 0.5f, 0.52f), 0.001f);
        assertEquals(1f, GamepadController.calibrateTrigger(1.4f, 0.5f, 0.52f), 0.001f);
    }
}
