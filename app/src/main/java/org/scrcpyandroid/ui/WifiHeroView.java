package org.scrcpyandroid.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.scrcpyandroid.R;

/**
 * Minimal animated Wi-Fi hero illustration (Host on top, Sender on bottom,
 * connected by a single clean 3-arc Wi-Fi signal in the middle).
 * Draws directly on Canvas and respects system reduced-motion settings.
 */
public class WifiHeroView extends BaseHeroView {

    public enum State {
        SEARCHING,
        PAIRING,
        CONNECTING,
        CONNECTED,
        ERROR
    }

    private static final float CENTER_X = 120f;
    private static final float ORIGIN_Y = 158f;
    private static final float[] ARC_RADII = {11f, 21f, 31f};
    private static final float ARC_START = 232f;
    private static final float ARC_SWEEP = 76f;

    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint slashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF[] arcRects = new RectF[ARC_RADII.length];

    private int idleArcColor;
    private int disconnectedColor;
    private int warningColor;
    private int connectingColor;
    private int connectedColor;
    private int errorColor;

    private State state = State.SEARCHING;

    public WifiHeroView(Context context) {
        super(context);
        init(context);
    }

    public WifiHeroView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public WifiHeroView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull Context context) {
        idleArcColor = ContextCompat.getColor(context, R.color.hero_cable_idle);
        disconnectedColor = ContextCompat.getColor(context, R.color.status_disconnected);
        warningColor = ContextCompat.getColor(context, R.color.status_warning);
        connectingColor = ContextCompat.getColor(context, R.color.status_connecting);
        connectedColor = ContextCompat.getColor(context, R.color.status_connected);
        errorColor = ContextCompat.getColor(context, R.color.status_error);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(3.6f);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(10f);
        haloPaint.setStrokeCap(Paint.Cap.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);

        slashPaint.setStyle(Paint.Style.STROKE);
        slashPaint.setStrokeWidth(3.4f);
        slashPaint.setStrokeCap(Paint.Cap.ROUND);

        for (int i = 0; i < ARC_RADII.length; i++) {
            float r = ARC_RADII[i];
            arcRects[i] = new RectF(
                    CENTER_X - r,
                    ORIGIN_Y - r,
                    CENTER_X + r,
                    ORIGIN_Y + r);
        }

        applyStateProperties(State.SEARCHING);
    }

    public void setState(@NonNull State newState) {
        if (this.state == newState && (!shouldAnimate() || isAnimating() || !animationsEnabled())) {
            return;
        }
        applyStateProperties(newState);
        syncAnim();
        invalidate();
    }

    private void applyStateProperties(@NonNull State newState) {
        this.state = newState;
        int cdRes;
        switch (newState) {
            case PAIRING:
                accentColor = warningColor;
                cdRes = R.string.wifi_hero_cd_pairing;
                break;
            case CONNECTING:
                accentColor = connectingColor;
                cdRes = R.string.wifi_hero_cd_connecting;
                break;
            case CONNECTED:
                accentColor = connectedColor;
                cdRes = R.string.wifi_hero_cd_connected;
                break;
            case ERROR:
                accentColor = errorColor;
                cdRes = R.string.wifi_hero_cd_error;
                break;
            case SEARCHING:
            default:
                accentColor = disconnectedColor;
                cdRes = R.string.wifi_hero_cd_searching;
                break;
        }
        setContentDescription(getContext().getString(cdRes));
    }

    @Override
    protected boolean shouldAnimate() {
        return state != State.ERROR;
    }

    @Override
    protected long getAnimationDurationMs() {
        switch (state) {
            case PAIRING:
                return 1600L;
            case CONNECTING:
                return 950L;
            case CONNECTED:
                return 2200L;
            case SEARCHING:
            default:
                return 2400L;
        }
    }

    @Override
    protected boolean isSenderReady() {
        return state == State.CONNECTED;
    }

    @Override
    protected boolean shouldDrawReadyCheckmark() {
        return false;
    }

    @Override
    protected void onDrawConnection(@NonNull Canvas canvas, float animProgress) {
        boolean animate = animationsEnabled();
        switch (state) {
            case SEARCHING:
                drawSearching(canvas, animProgress, animate);
                break;
            case PAIRING:
                drawPulse(canvas, animProgress, animate, warningColor);
                break;
            case CONNECTING:
                drawWave(canvas, animProgress, animate, connectingColor);
                break;
            case CONNECTED:
                drawConnected(canvas, animProgress, animate);
                break;
            case ERROR:
                drawError(canvas);
                break;
        }
    }

    private void drawSearching(@NonNull Canvas canvas, float animProgress, boolean animate) {
        // Subtle idle base silhouette matching UsbHeroView's hero_cable_idle tone
        arcPaint.setColor(idleArcColor);
        for (RectF rect : arcRects) {
            canvas.drawArc(rect, ARC_START, ARC_SWEEP, false, arcPaint);
        }

        dotPaint.setColor(withAlpha(disconnectedColor, 210));
        canvas.drawCircle(CENTER_X, ORIGIN_Y, 3.6f, dotPaint);

        for (int i = 0; i < arcRects.length; i++) {
            int alpha;
            if (animate) {
                float phase = (animProgress - i * 0.22f + 1f) % 1f;
                float wave = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * phase));
                alpha = Math.round(235f * wave);
            } else {
                alpha = 200 - i * 40;
            }
            if (alpha > 0) {
                arcPaint.setColor(withAlpha(disconnectedColor, alpha));
                canvas.drawArc(arcRects[i], ARC_START, ARC_SWEEP, false, arcPaint);
            }
        }
    }

    private void drawWave(@NonNull Canvas canvas, float animProgress, boolean animate, int color) {
        dotPaint.setColor(withAlpha(color, 210));
        canvas.drawCircle(CENTER_X, ORIGIN_Y, 3.6f, dotPaint);

        for (int i = 0; i < arcRects.length; i++) {
            int alpha;
            if (animate) {
                float phase = (animProgress - i * 0.22f + 1f) % 1f;
                float wave = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * phase));
                alpha = Math.round(45f + 205f * wave);
            } else {
                alpha = 200 - i * 40;
            }
            arcPaint.setColor(withAlpha(color, alpha));
            canvas.drawArc(arcRects[i], ARC_START, ARC_SWEEP, false, arcPaint);
        }
    }

    private void drawPulse(@NonNull Canvas canvas, float animProgress, boolean animate, int color) {
        int alpha = animate
                ? Math.round(90f + 150f * (float) Math.sin(animProgress * Math.PI))
                : 200;
        dotPaint.setColor(withAlpha(color, alpha));
        canvas.drawCircle(CENTER_X, ORIGIN_Y, 3.8f, dotPaint);

        arcPaint.setColor(withAlpha(color, alpha));
        for (RectF rect : arcRects) {
            canvas.drawArc(rect, ARC_START, ARC_SWEEP, false, arcPaint);
        }
    }

    private void drawConnected(@NonNull Canvas canvas, float animProgress, boolean animate) {
        int haloAlpha = animate
                ? Math.round(28f + 14f * (float) Math.sin(animProgress * 2.0 * Math.PI))
                : 32;
        haloPaint.setColor(withAlpha(connectedColor, haloAlpha));
        for (RectF rect : arcRects) {
            canvas.drawArc(rect, ARC_START, ARC_SWEEP, false, haloPaint);
        }

        arcPaint.setColor(connectedColor);
        for (RectF rect : arcRects) {
            canvas.drawArc(rect, ARC_START, ARC_SWEEP, false, arcPaint);
        }

        dotPaint.setColor(connectedColor);
        canvas.drawCircle(CENTER_X, ORIGIN_Y, 3.8f, dotPaint);
    }

    private void drawError(@NonNull Canvas canvas) {
        arcPaint.setColor(withAlpha(errorColor, 115));
        for (RectF rect : arcRects) {
            canvas.drawArc(rect, ARC_START, ARC_SWEEP, false, arcPaint);
        }
        dotPaint.setColor(withAlpha(errorColor, 130));
        canvas.drawCircle(CENTER_X, ORIGIN_Y, 3.6f, dotPaint);

        slashPaint.setColor(errorColor);
        canvas.drawLine(CENTER_X - 19f, ORIGIN_Y - 28f, CENTER_X + 19f, ORIGIN_Y + 4f, slashPaint);
    }
}
