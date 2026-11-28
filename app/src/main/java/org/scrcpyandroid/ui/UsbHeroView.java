package org.scrcpyandroid.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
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

/**
 * Animated USB connection hero illustration (Host on top, Sender on bottom,
 * connected by an S-curved vertical cable). Draws directly on Canvas with zero
 * external dependencies and respects system reduced-motion settings.
 */
public class UsbHeroView extends View {

    public enum State {
        IDLE,
        FOUND,
        READY
    }

    private static final float ART_WIDTH = 240f;
    private static final float ART_HEIGHT = 292f;

    private final Paint deviceBodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint deviceScreenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint deviceLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint screenTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint cableBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cableHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cableFlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plugPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint scanRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scanDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint okCirclePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint okCheckPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path cablePath = new Path();
    private final Path checkPath = new Path();
    private final RectF hostBody = new RectF(88f, 26f, 152f, 112f);
    private final RectF hostScreen = new RectF(93f, 32f, 147f, 106f);
    private final RectF hostLine = new RectF(103f, 42f, 137f, 46f);
    private final RectF senderBody = new RectF(88f, 174f, 152f, 260f);
    private final RectF senderScreen = new RectF(93f, 180f, 147f, 254f);
    private final RectF senderLine = new RectF(103f, 190f, 137f, 194f);

    private final DashPathEffect idleCableDash = new DashPathEffect(new float[]{3f, 9f}, 0f);
    private final DashPathEffect scanRingDash = new DashPathEffect(new float[]{4f, 7f}, 0f);

    private String hostLabel;
    private String senderLabel;
    private int idleCableColor;
    private int mutedColor;
    private int defaultLineColor = 0xFF3B4250;

    private State state = State.IDLE;
    private int accentColor;
    private float animProgress;
    private ValueAnimator animator;

    public UsbHeroView(Context context) {
        super(context);
        init(context);
    }

    public UsbHeroView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public UsbHeroView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        hostLabel = context.getString(R.string.hero_host);
        senderLabel = context.getString(R.string.hero_sender);
        mutedColor = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF5F6368);
        idleCableColor = ContextCompat.getColor(context, R.color.hero_cable_idle);

        deviceBodyPaint.setStyle(Paint.Style.FILL);
        deviceBodyPaint.setColor(0xFF20232B);

        deviceScreenPaint.setStyle(Paint.Style.FILL);
        deviceScreenPaint.setColor(0xFF111318);

        deviceLinePaint.setStyle(Paint.Style.FILL);
        deviceLinePaint.setColor(defaultLineColor);

        screenTintPaint.setStyle(Paint.Style.FILL);

        labelPaint.setColor(mutedColor);
        labelPaint.setTextSize(10f);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setLetterSpacing(0.1f);
        labelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        cableBasePaint.setStyle(Paint.Style.STROKE);
        cableBasePaint.setStrokeWidth(4f);
        cableBasePaint.setStrokeCap(Paint.Cap.ROUND);

        cableHaloPaint.setStyle(Paint.Style.STROKE);
        cableHaloPaint.setStrokeWidth(12f);
        cableHaloPaint.setStrokeCap(Paint.Cap.ROUND);

        cableFlowPaint.setStyle(Paint.Style.STROKE);
        cableFlowPaint.setStrokeWidth(4.5f);
        cableFlowPaint.setStrokeCap(Paint.Cap.ROUND);

        plugPaint.setStyle(Paint.Style.FILL);

        scanRingPaint.setStyle(Paint.Style.STROKE);
        scanRingPaint.setStrokeWidth(1.6f);
        scanRingPaint.setPathEffect(scanRingDash);

        scanDotPaint.setStyle(Paint.Style.FILL);

        okCirclePaint.setStyle(Paint.Style.FILL);

        okCheckPaint.setStyle(Paint.Style.STROKE);
        okCheckPaint.setColor(Color.WHITE);
        okCheckPaint.setStrokeWidth(2.2f);
        okCheckPaint.setStrokeCap(Paint.Cap.ROUND);
        okCheckPaint.setStrokeJoin(Paint.Join.ROUND);

        cablePath.moveTo(120f, 112f);
        cablePath.cubicTo(106f, 130f, 134f, 156f, 120f, 174f);

        checkPath.moveTo(156f, 174f);
        checkPath.lineTo(160f, 178f);
        checkPath.lineTo(168f, 169f);

        accentColor = ContextCompat.getColor(context, R.color.status_disconnected);
    }

    public void setState(@NonNull State newState) {
        if (this.state == newState && animator != null) {
            return;
        }
        this.state = newState;
        int colorRes;
        if (newState == State.READY) {
            colorRes = R.color.status_connected;
        } else if (newState == State.FOUND) {
            colorRes = R.color.status_warning;
        } else {
            colorRes = R.color.status_disconnected;
        }
        accentColor = ContextCompat.getColor(getContext(), colorRes);
        restartAnimator();
        invalidate();
    }

    private boolean animationsEnabled() {
        float scale = Settings.Global.getFloat(
                getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        return scale > 0f;
    }

    private void restartAnimator() {
        stopAnimator();
        if (!isAttachedToWindow() || getVisibility() != VISIBLE || !animationsEnabled()) {
            return;
        }
        long duration;
        if (state == State.IDLE) {
            duration = 5000L;
        } else if (state == State.FOUND) {
            duration = 1100L;
        } else {
            duration = 1500L;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            animProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stopAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        restartAnimator();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            restartAnimator();
        } else {
            stopAnimator();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        int desiredHeight = Math.round(220 * density);
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        int desiredWidth = Math.round(height * (ART_WIDTH / ART_HEIGHT));
        int width = resolveSize(desiredWidth, widthMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth() / ART_WIDTH, getHeight() / ART_HEIGHT);
        float dx = (getWidth() - ART_WIDTH * scale) / 2f;
        float dy = (getHeight() - ART_HEIGHT * scale) / 2f;

        canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);

        // Host label & device (top)
        canvas.drawText(hostLabel, 120f, 14f, labelPaint);
        canvas.drawRoundRect(hostBody, 13f, 13f, deviceBodyPaint);
        canvas.drawRoundRect(hostScreen, 8f, 8f, deviceScreenPaint);
        deviceLinePaint.setColor(defaultLineColor);
        canvas.drawRoundRect(hostLine, 2f, 2f, deviceLinePaint);

        // Cable halo (READY only)
        if (state == State.READY) {
            cableHaloPaint.setColor(withAlpha(accentColor, 32));
            canvas.drawPath(cablePath, cableHaloPaint);
        }

        // Cable base
        if (state == State.IDLE) {
            cableBasePaint.setColor(idleCableColor);
            cableBasePaint.setPathEffect(idleCableDash);
        } else {
            cableBasePaint.setColor(withAlpha(accentColor, 76));
            cableBasePaint.setPathEffect(null);
        }
        canvas.drawPath(cablePath, cableBasePaint);

        // Cable flow dots (FOUND & READY)
        if (state == State.FOUND || state == State.READY) {
            cableFlowPaint.setColor(accentColor);
            float phase = -animProgress * 40f;
            cableFlowPaint.setPathEffect(new DashPathEffect(new float[]{2f, 18f}, phase));
            canvas.drawPath(cablePath, cableFlowPaint);
        }

        // Sender device (bottom) & label
        canvas.drawRoundRect(senderBody, 13f, 13f, deviceBodyPaint);
        canvas.drawRoundRect(senderScreen, 8f, 8f, deviceScreenPaint);
        deviceLinePaint.setColor(state == State.READY ? accentColor : defaultLineColor);
        canvas.drawRoundRect(senderLine, 2f, 2f, deviceLinePaint);
        if (state == State.READY) {
            screenTintPaint.setColor(withAlpha(accentColor, 32));
            canvas.drawRoundRect(senderScreen, 8f, 8f, screenTintPaint);
        }
        canvas.drawText(senderLabel, 120f, 280f, labelPaint);

        // Plugs
        plugPaint.setColor(state == State.IDLE ? withAlpha(accentColor, 64) : accentColor);
        canvas.drawCircle(120f, 112f, 5f, plugPaint);
        canvas.drawCircle(120f, 174f, 5f, plugPaint);

        // Scan ring (IDLE)
        if (state == State.IDLE) {
            scanRingPaint.setColor(accentColor);
            canvas.save();
            canvas.rotate(animProgress * 360f, 120f, 112f);
            canvas.drawCircle(120f, 112f, 15f, scanRingPaint);
            canvas.restore();

            float blink = (float) (0.3 + 0.7 * Math.abs(Math.sin(animProgress * Math.PI * 3.0)));
            scanDotPaint.setColor(withAlpha(accentColor, Math.round(blink * 255)));
            canvas.drawCircle(120f, 112f, 2.5f, scanDotPaint);
        }

        // OK badge (READY)
        if (state == State.READY) {
            okCirclePaint.setColor(accentColor);
            canvas.drawCircle(162f, 174f, 11f, okCirclePaint);
            canvas.drawPath(checkPath, okCheckPaint);
        }

        canvas.restore();
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
