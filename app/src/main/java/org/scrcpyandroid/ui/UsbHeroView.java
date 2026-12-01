package org.scrcpyandroid.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.scrcpyandroid.R;

/**
 * Animated USB connection hero illustration (Host on top, Sender on bottom,
 * connected by an S-curved vertical cable). Draws directly on Canvas with zero
 * external dependencies and respects system reduced-motion settings.
 */
public class UsbHeroView extends BaseHeroView {

    public enum State {
        IDLE,
        FOUND,
        READY
    }

    private final Paint cableBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cableHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cableFlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plugPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint scanRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scanDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path cablePath = new Path();
    private final android.graphics.PathMeasure cableMeasure = new android.graphics.PathMeasure();
    private float cableLength;
    private final float[] flowPos = new float[2];
    private final DashPathEffect idleCableDash = new DashPathEffect(new float[]{3f, 9f}, 0f);
    private final DashPathEffect scanRingDash = new DashPathEffect(new float[]{4f, 7f}, 0f);

    private int idleCableColor;
    private State state = State.IDLE;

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

    private void init(@NonNull Context context) {
        idleCableColor = ContextCompat.getColor(context, R.color.hero_cable_idle);

        cableBasePaint.setStyle(Paint.Style.STROKE);
        cableBasePaint.setStrokeWidth(4f);
        cableBasePaint.setStrokeCap(Paint.Cap.ROUND);

        cableHaloPaint.setStyle(Paint.Style.STROKE);
        cableHaloPaint.setStrokeWidth(12f);
        cableHaloPaint.setStrokeCap(Paint.Cap.ROUND);

        cableFlowPaint.setStyle(Paint.Style.FILL);
        cableFlowPaint.setStrokeWidth(4.5f);
        cableFlowPaint.setStrokeCap(Paint.Cap.ROUND);

        plugPaint.setStyle(Paint.Style.FILL);

        scanRingPaint.setStyle(Paint.Style.STROKE);
        scanRingPaint.setStrokeWidth(1.6f);
        scanRingPaint.setPathEffect(scanRingDash);

        scanDotPaint.setStyle(Paint.Style.FILL);

        cablePath.moveTo(120f, 112f);
        cablePath.cubicTo(106f, 130f, 134f, 156f, 120f, 174f);
        cableMeasure.setPath(cablePath, false);
        cableLength = cableMeasure.getLength();

        accentColor = ContextCompat.getColor(context, R.color.status_disconnected);
    }

    public void setState(@NonNull State newState) {
        if (this.state == newState && (isAnimating() || !animationsEnabled())) {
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
        syncAnim();
        invalidate();
    }

    @Override
    protected boolean shouldAnimate() {
        return true;
    }

    @Override
    protected long getAnimationDurationMs() {
        if (state == State.IDLE) {
            return 5000L;
        } else if (state == State.FOUND) {
            return 1100L;
        }
        return 1500L;
    }

    @Override
    protected boolean isSenderReady() {
        return state == State.READY;
    }

    @Override
    protected void onDrawConnection(@NonNull Canvas canvas, float animProgress) {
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
            float spacing = cableLength / 4f;
            float offset = (animProgress * cableLength) % spacing;
            for (float d = offset; d < cableLength; d += spacing) {
                cableMeasure.getPosTan(d, flowPos, null);
                canvas.drawCircle(flowPos[0], flowPos[1], 2.4f, cableFlowPaint);
            }
        }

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
    }
}
