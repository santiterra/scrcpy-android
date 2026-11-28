package org.scrcpyandroid.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;

import org.scrcpyandroid.R;
import org.scrcpyandroid.scrcpy.GamepadCalibration.Control;

import java.util.EnumSet;
import java.util.Set;

/**
 * Stylized gamepad diagram drawn on Canvas for the interactive calibration and
 * button-mapping dialog. Highlights the control currently being assigned and
 * subtly marks controls that already have a custom mapping.
 */
public class GamepadDiagramView extends View {

    private static final float ART_W = 320f;
    private static final float ART_H = 186f;

    private final Paint bodyFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint controlFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint controlStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mappedFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path bodyPath = new Path();
    private final Path arrowPath = new Path();
    private final RectF tempRect = new RectF();

    private final EnumSet<Control> mappedControls = EnumSet.noneOf(Control.class);
    private final EnumSet<Control> pressedControls = EnumSet.noneOf(Control.class);
    private boolean liveTestMode;
    private float liveLeftX;
    private float liveLeftY;
    private float liveRightX;
    private float liveRightY;
    private float liveLt;
    private float liveRt;
    @Nullable
    private Control activeControl;
    private float pulsePhase;
    private ValueAnimator animator;

    public GamepadDiagramView(Context context) {
        super(context);
        init(context);
    }

    public GamepadDiagramView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public GamepadDiagramView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        int surfaceVariant = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE5E9EC);
        int outline = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOutlineVariant, 0xFFB0B8C0);
        int onSurface = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurface, 0xFF1F2429);
        int onSurfaceVariant = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF5F6368);

        int brand = ContextCompat.getColor(context, R.color.brand);
        int onBrand = ContextCompat.getColor(context, R.color.on_brand);
        int padOn = ContextCompat.getColor(context, R.color.gamepad_pad_on);

        bodyFillPaint.setStyle(Paint.Style.FILL);
        bodyFillPaint.setColor(surfaceVariant);

        bodyStrokePaint.setStyle(Paint.Style.STROKE);
        bodyStrokePaint.setStrokeWidth(2.2f);
        bodyStrokePaint.setColor(outline);

        controlFillPaint.setStyle(Paint.Style.FILL);
        controlFillPaint.setColor(withAlpha(onSurface, 26));

        controlStrokePaint.setStyle(Paint.Style.STROKE);
        controlStrokePaint.setStrokeWidth(1.5f);
        controlStrokePaint.setColor(withAlpha(onSurfaceVariant, 120));

        mappedFillPaint.setStyle(Paint.Style.FILL);
        mappedFillPaint.setColor(withAlpha(padOn, 90));

        activeFillPaint.setStyle(Paint.Style.FILL);
        activeFillPaint.setColor(brand);

        activeHaloPaint.setStyle(Paint.Style.STROKE);
        activeHaloPaint.setStrokeWidth(3f);
        activeHaloPaint.setColor(brand);

        labelPaint.setColor(onSurfaceVariant);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        activeLabelPaint.setColor(onBrand);
        activeLabelPaint.setTextAlign(Paint.Align.CENTER);
        activeLabelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        arrowPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        arrowPaint.setStrokeWidth(2f);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        arrowPaint.setColor(brand);

        buildBodyPath();
    }

    private void buildBodyPath() {
        bodyPath.reset();
        // Clean modern controller silhouette centered in 320x186
        bodyPath.moveTo(96f, 44f);
        bodyPath.lineTo(224f, 44f);
        bodyPath.cubicTo(256f, 44f, 278f, 64f, 286f, 98f);
        bodyPath.cubicTo(294f, 134f, 288f, 166f, 266f, 174f);
        bodyPath.cubicTo(246f, 181f, 232f, 158f, 214f, 140f);
        bodyPath.lineTo(106f, 140f);
        bodyPath.cubicTo(88f, 158f, 74f, 181f, 54f, 174f);
        bodyPath.cubicTo(32f, 166f, 26f, 134f, 34f, 98f);
        bodyPath.cubicTo(42f, 64f, 64f, 44f, 96f, 44f);
        bodyPath.close();
    }

    public void setActiveControl(@Nullable Control control) {
        if (this.activeControl != control) {
            this.activeControl = control;
            updateAnimation();
            invalidate();
        }
    }

    public void setMappedControls(@Nullable Set<Control> mapped) {
        mappedControls.clear();
        if (mapped != null) {
            mappedControls.addAll(mapped);
        }
        invalidate();
    }

    /** Updates live pressed buttons, triggers, and stick positions in test mode. */
    public void setLiveState(@Nullable Set<Control> pressed,
                             float lx, float ly, float rx, float ry, float lt, float rt) {
        liveTestMode = true;
        pressedControls.clear();
        if (pressed != null) {
            pressedControls.addAll(pressed);
        }
        liveLeftX = lx;
        liveLeftY = ly;
        liveRightX = rx;
        liveRightY = ry;
        liveLt = lt;
        liveRt = rt;
        invalidate();
    }

    public void clearLiveState() {
        liveTestMode = false;
        pressedControls.clear();
        liveLeftX = 0f;
        liveLeftY = 0f;
        liveRightX = 0f;
        liveRightY = 0f;
        liveLt = 0f;
        liveRt = 0f;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    private void updateAnimation() {
        if (activeControl == null || !isAttachedToWindow() || isReducedMotion()) {
            stopAnimation();
            pulsePhase = 0.5f;
            return;
        }
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(1100L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                pulsePhase = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }
    }

    private void stopAnimation() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private boolean isReducedMotion() {
        try {
            return Settings.Global.getFloat(getContext().getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        if (w <= 0 || h <= 0) {
            return;
        }
        float scale = Math.min(w / ART_W, h / ART_H);
        float dx = getPaddingLeft() + (w - ART_W * scale) * 0.5f;
        float dy = getPaddingTop() + (h - ART_H * scale) * 0.5f;

        canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);

        // Triggers (LT / RT) behind shoulders
        drawRoundedControl(canvas, 68f, 6f, 114f, 24f, 7f, Control.TRIGGER_LT, "LT", 9.5f);
        drawRoundedControl(canvas, 206f, 6f, 252f, 24f, 7f, Control.TRIGGER_RT, "RT", 9.5f);

        // Bumpers (LB / RB)
        drawRoundedControl(canvas, 62f, 28f, 120f, 42f, 6f, Control.BTN_LB, "LB", 9f);
        drawRoundedControl(canvas, 200f, 28f, 258f, 42f, 6f, Control.BTN_RB, "RB", 9f);

        // Main controller body
        canvas.drawPath(bodyPath, bodyFillPaint);
        canvas.drawPath(bodyPath, bodyStrokePaint);

        // Left stick (upper-left)
        drawStick(canvas, 92f, 84f, 17f,
                Control.BTN_L3, Control.STICK_LEFT_X, Control.STICK_LEFT_Y, "L");

        // D-pad (lower-left)
        drawDpad(canvas, 126f, 118f);

        // Center buttons (Select, Guide, Start)
        drawCircleControl(canvas, 140f, 78f, 7.5f, Control.BTN_SELECT, "≪", 7.5f);
        drawCircleControl(canvas, 160f, 68f, 10f, Control.BTN_GUIDE, "⌂", 9.5f);
        drawCircleControl(canvas, 180f, 78f, 7.5f, Control.BTN_START, "≡", 8.5f);

        // Right stick (lower-right)
        drawStick(canvas, 194f, 118f, 17f,
                Control.BTN_R3, Control.STICK_RIGHT_X, Control.STICK_RIGHT_Y, "R");

        // Face buttons diamond (upper-right): Y top, X left, B right, A bottom
        drawCircleControl(canvas, 232f, 64f, 10f, Control.BTN_Y, "Y", 10f);
        drawCircleControl(canvas, 213f, 83f, 10f, Control.BTN_X, "X", 10f);
        drawCircleControl(canvas, 251f, 83f, 10f, Control.BTN_B, "B", 10f);
        drawCircleControl(canvas, 232f, 102f, 10f, Control.BTN_A, "A", 10f);

        canvas.restore();
    }

    private void drawRoundedControl(Canvas canvas, float l, float t, float r, float b,
                                    float radius, Control ctrl, String text, float textSize) {
        boolean isActive = activeControl == ctrl;
        boolean isPressed = liveTestMode && pressedControls.contains(ctrl);
        boolean isMapped = !liveTestMode && mappedControls.contains(ctrl);
        tempRect.set(l, t, r, b);
        if (isActive || isPressed) {
            if (isActive) {
                drawPulseRect(canvas, tempRect, radius);
            }
            canvas.drawRoundRect(tempRect, radius, radius, activeFillPaint);
        } else if (liveTestMode && (ctrl == Control.TRIGGER_LT || ctrl == Control.TRIGGER_RT)) {
            float amt = ctrl == Control.TRIGGER_LT ? liveLt : liveRt;
            canvas.drawRoundRect(tempRect, radius, radius, controlFillPaint);
            if (amt > 0.02f) {
                RectF fill = new RectF(l, t, l + (r - l) * Math.min(1f, amt), b);
                canvas.drawRoundRect(fill, radius, radius, activeFillPaint);
            }
            canvas.drawRoundRect(tempRect, radius, radius, controlStrokePaint);
        } else {
            canvas.drawRoundRect(tempRect, radius, radius,
                    isMapped ? mappedFillPaint : controlFillPaint);
            canvas.drawRoundRect(tempRect, radius, radius, controlStrokePaint);
        }
        boolean lightText = isActive || isPressed
                || (liveTestMode && ctrl == Control.TRIGGER_LT && liveLt > 0.5f)
                || (liveTestMode && ctrl == Control.TRIGGER_RT && liveRt > 0.5f);
        drawCenteredText(canvas, text, (l + r) * 0.5f, (t + b) * 0.5f, textSize, lightText);
    }

    private void drawCircleControl(Canvas canvas, float cx, float cy, float radius,
                                   Control ctrl, String text, float textSize) {
        boolean isActive = activeControl == ctrl;
        boolean isPressed = liveTestMode && pressedControls.contains(ctrl);
        boolean isMapped = !liveTestMode && mappedControls.contains(ctrl);
        if (isActive || isPressed) {
            if (isActive) {
                drawPulseCircle(canvas, cx, cy, radius);
            }
            canvas.drawCircle(cx, cy, radius, activeFillPaint);
        } else {
            canvas.drawCircle(cx, cy, radius, isMapped ? mappedFillPaint : controlFillPaint);
            canvas.drawCircle(cx, cy, radius, controlStrokePaint);
        }
        drawCenteredText(canvas, text, cx, cy, textSize, isActive || isPressed);
    }

    private void drawStick(Canvas canvas, float cx, float cy, float radius,
                           Control clickCtrl, Control xCtrl, Control yCtrl, String label) {
        boolean activeClick = activeControl == clickCtrl;
        boolean activeX = activeControl == xCtrl;
        boolean activeY = activeControl == yCtrl;
        boolean anyActive = activeClick || activeX || activeY;
        boolean isLeft = clickCtrl == Control.BTN_L3;
        boolean pressedClick = liveTestMode && pressedControls.contains(clickCtrl);
        float sx = liveTestMode ? (isLeft ? liveLeftX : liveRightX) : 0f;
        float sy = liveTestMode ? (isLeft ? liveLeftY : liveRightY) : 0f;
        boolean stickMoved = liveTestMode && (Math.abs(sx) > 0.08f || Math.abs(sy) > 0.08f);
        boolean anyMapped = !liveTestMode && (mappedControls.contains(clickCtrl)
                || mappedControls.contains(xCtrl)
                || mappedControls.contains(yCtrl));

        // Outer well
        canvas.drawCircle(cx, cy, radius, anyMapped && !anyActive ? mappedFillPaint : controlFillPaint);
        canvas.drawCircle(cx, cy, radius, controlStrokePaint);

        // Inner thumb cap (shifted slightly when prompting X/Y, or live-tracked in test mode)
        float maxOffset = radius * 0.42f;
        float capX = cx + (liveTestMode ? sx * maxOffset : (activeX ? 5f : 0f));
        float capY = cy + (liveTestMode ? sy * maxOffset : (activeY ? 5f : 0f));
        float capR = radius * 0.68f;
        if (anyActive || pressedClick || stickMoved) {
            if (anyActive) {
                drawPulseCircle(canvas, cx, cy, radius);
            }
            canvas.drawCircle(capX, capY, capR, activeFillPaint);
        } else {
            canvas.drawCircle(capX, capY, capR, controlFillPaint);
            canvas.drawCircle(capX, capY, capR, controlStrokePaint);
        }
        drawCenteredText(canvas, label, capX, capY, 10f, anyActive || pressedClick || stickMoved);

        // Direction arrow when prompting stick axis
        if (activeX) {
            drawDirectionArrow(canvas, cx + radius + 11f, cy, 0f);
        } else if (activeY) {
            drawDirectionArrow(canvas, cx, cy + radius + 11f, 90f);
        }
    }

    private void drawDpad(Canvas canvas, float cx, float cy) {
        float arm = 12f;
        float half = 5.5f;
        // Center hub
        tempRect.set(cx - half, cy - half, cx + half, cy + half);
        canvas.drawRect(tempRect, controlFillPaint);

        // Up
        drawDpadArm(canvas, cx - half, cy - half - arm, cx + half, cy - half, Control.DPAD_UP);
        // Down
        drawDpadArm(canvas, cx - half, cy + half, cx + half, cy + half + arm, Control.DPAD_DOWN);
        // Left
        drawDpadArm(canvas, cx - half - arm, cy - half, cx - half, cy + half, Control.DPAD_LEFT);
        // Right
        drawDpadArm(canvas, cx + half, cy - half, cx + half + arm, cy + half, Control.DPAD_RIGHT);
    }

    private void drawDpadArm(Canvas canvas, float l, float t, float r, float b, Control ctrl) {
        boolean isActive = activeControl == ctrl;
        boolean isPressed = liveTestMode && pressedControls.contains(ctrl);
        boolean isMapped = !liveTestMode && mappedControls.contains(ctrl);
        tempRect.set(l, t, r, b);
        if (isActive || isPressed) {
            if (isActive) {
                drawPulseRect(canvas, tempRect, 3f);
            }
            canvas.drawRoundRect(tempRect, 3f, 3f, activeFillPaint);
        } else {
            canvas.drawRoundRect(tempRect, 3f, 3f, isMapped ? mappedFillPaint : controlFillPaint);
            canvas.drawRoundRect(tempRect, 3f, 3f, controlStrokePaint);
        }
    }

    private void drawDirectionArrow(Canvas canvas, float tipX, float tipY, float angleDeg) {
        canvas.save();
        canvas.translate(tipX, tipY);
        canvas.rotate(angleDeg);
        arrowPath.reset();
        arrowPath.moveTo(4f, 0f);
        arrowPath.lineTo(-4f, -4.5f);
        arrowPath.lineTo(-4f, 4.5f);
        arrowPath.close();
        canvas.drawPath(arrowPath, arrowPaint);
        canvas.restore();
    }

    private void drawPulseCircle(Canvas canvas, float cx, float cy, float radius) {
        float expand = 2f + 6f * pulsePhase;
        int alpha = Math.round(200 * (1f - pulsePhase));
        activeHaloPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
        canvas.drawCircle(cx, cy, radius + expand, activeHaloPaint);
    }

    private void drawPulseRect(Canvas canvas, RectF rect, float radius) {
        float expand = 1.5f + 5f * pulsePhase;
        int alpha = Math.round(200 * (1f - pulsePhase));
        activeHaloPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
        RectF halo = new RectF(rect.left - expand, rect.top - expand,
                rect.right + expand, rect.bottom + expand);
        canvas.drawRoundRect(halo, radius + expand * 0.5f, radius + expand * 0.5f, activeHaloPaint);
    }

    private void drawCenteredText(Canvas canvas, String text, float cx, float cy,
                                  float textSize, boolean active) {
        Paint p = active ? activeLabelPaint : labelPaint;
        p.setTextSize(textSize);
        Paint.FontMetrics fm = p.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(text, cx, baseline, p);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
