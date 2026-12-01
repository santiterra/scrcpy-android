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

import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;

import org.scrcpyandroid.R;

/**
 * Shared artboard, Host/Sender device illustration, measurement, and
 * {@link ValueAnimator} lifecycle base class for connection hero views.
 */
public abstract class BaseHeroView extends View {

    protected static final float ART_WIDTH = 240f;
    protected static final float ART_HEIGHT = 292f;
    private static final float TARGET_HEIGHT_DP = 220f;

    protected final Paint deviceBodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint deviceScreenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint deviceLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint screenTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    protected final Paint okCirclePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint okCheckPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    protected final RectF hostBody = new RectF(88f, 26f, 152f, 112f);
    protected final RectF hostScreen = new RectF(93f, 32f, 147f, 106f);
    protected final RectF hostLine = new RectF(103f, 42f, 137f, 46f);
    protected final RectF senderBody = new RectF(88f, 174f, 152f, 260f);
    protected final RectF senderScreen = new RectF(93f, 180f, 147f, 254f);
    protected final RectF senderLine = new RectF(103f, 190f, 137f, 194f);

    private final Path checkPath = new Path();

    protected String hostLabel;
    protected String senderLabel;
    protected int mutedColor;
    protected int defaultLineColor = 0xFF3B4250;
    protected int accentColor;

    private float animProgress;
    @Nullable
    private ValueAnimator animator;

    public BaseHeroView(Context context) {
        super(context);
        initBase(context);
    }

    public BaseHeroView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        initBase(context);
    }

    public BaseHeroView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initBase(context);
    }

    private void initBase(@NonNull Context context) {
        hostLabel = context.getString(R.string.hero_host);
        senderLabel = context.getString(R.string.hero_sender);
        mutedColor = resolveAttrColor(
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF5F6368);
        accentColor = ContextCompat.getColor(context, R.color.status_disconnected);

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

        okCirclePaint.setStyle(Paint.Style.FILL);

        okCheckPaint.setStyle(Paint.Style.STROKE);
        okCheckPaint.setColor(ContextCompat.getColor(context, R.color.on_brand));
        okCheckPaint.setStrokeWidth(2.2f);
        okCheckPaint.setStrokeCap(Paint.Cap.ROUND);
        okCheckPaint.setStrokeJoin(Paint.Join.ROUND);

        checkPath.moveTo(156f, 174f);
        checkPath.lineTo(160f, 178f);
        checkPath.lineTo(168f, 169f);
    }

    protected final float dp(float dp) {
        return dp * getResources().getDisplayMetrics().density;
    }

    protected final int resolveAttrColor(@AttrRes int attrRes, int fallbackColor) {
        return MaterialColors.getColor(getContext(), attrRes, fallbackColor);
    }

    protected static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    protected boolean animationsEnabled() {
        float scale = Settings.Global.getFloat(
                getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        return scale != 0f;
    }

    protected final boolean isAnimating() {
        return animator != null;
    }

    protected final void syncAnim() {
        stopAnim();
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE || !isShown()
                || !shouldAnimate() || !animationsEnabled()) {
            animProgress = 0f;
            return;
        }
        startAnim(getAnimationDurationMs());
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            syncAnim();
        } else {
            stopAnim();
        }
    }

    protected void startAnim(long durationMs) {
        stopAnim();
        if (durationMs <= 0L) {
            animProgress = 0f;
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(durationMs);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            animProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    protected void stopAnim() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncAnim();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            syncAnim();
        } else {
            stopAnim();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredHeight = Math.round(dp(TARGET_HEIGHT_DP));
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

        boolean ready = isSenderReady();

        // Host label & device (top)
        canvas.drawText(hostLabel, 120f, 14f, labelPaint);
        canvas.drawRoundRect(hostBody, 13f, 13f, deviceBodyPaint);
        canvas.drawRoundRect(hostScreen, 8f, 8f, deviceScreenPaint);
        deviceLinePaint.setColor(defaultLineColor);
        canvas.drawRoundRect(hostLine, 2f, 2f, deviceLinePaint);

        // Sender device (bottom) & label
        canvas.drawRoundRect(senderBody, 13f, 13f, deviceBodyPaint);
        canvas.drawRoundRect(senderScreen, 8f, 8f, deviceScreenPaint);
        deviceLinePaint.setColor(ready ? accentColor : defaultLineColor);
        canvas.drawRoundRect(senderLine, 2f, 2f, deviceLinePaint);
        if (ready) {
            screenTintPaint.setColor(withAlpha(accentColor, 32));
            canvas.drawRoundRect(senderScreen, 8f, 8f, screenTintPaint);
        }
        canvas.drawText(senderLabel, 120f, 280f, labelPaint);

        // Subclass connection artwork between Host and Sender
        onDrawConnection(canvas, animProgress);

        // Optional OK checkmark badge when ready
        if (shouldDrawReadyCheckmark()) {
            okCirclePaint.setColor(accentColor);
            canvas.drawCircle(162f, 174f, 11f, okCirclePaint);
            canvas.drawPath(checkPath, okCheckPaint);
        }

        canvas.restore();
    }

    protected abstract void onDrawConnection(@NonNull Canvas canvas, float animProgress);

    protected abstract boolean shouldAnimate();

    protected abstract long getAnimationDurationMs();

    protected abstract boolean isSenderReady();

    protected boolean shouldDrawReadyCheckmark() {
        return isSenderReady();
    }
}
