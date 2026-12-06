package org.scrcpyandroid.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.SurfaceView;

/** A SurfaceView that supports FIT, FILL, STRETCH scaling and Zoom/Pan. */
public class AspectSurfaceView extends SurfaceView {

    public enum ScaleMode {
        FIT,
        FILL,
        STRETCH
    }

    private int videoWidth;
    private int videoHeight;
    private ScaleMode scaleMode = ScaleMode.FIT;

    private float zoomScale = 1f;
    private float panX = 0f;
    private float panY = 0f;

    public AspectSurfaceView(Context context) {
        super(context);
    }

    public AspectSurfaceView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AspectSurfaceView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setVideoSize(int width, int height) {
        if (width <= 0 || height <= 0) {
            return;
        }
        if (videoWidth == width && videoHeight == height) {
            return;
        }
        videoWidth = width;
        videoHeight = height;
        requestLayout();
    }

    public int getVideoWidth() {
        return videoWidth;
    }

    public int getVideoHeight() {
        return videoHeight;
    }

    public ScaleMode getScaleMode() {
        return scaleMode;
    }

    public void setScaleMode(ScaleMode mode) {
        if (mode != null && this.scaleMode != mode) {
            this.scaleMode = mode;
            requestLayout();
        }
    }

    public ScaleMode cycleScaleMode() {
        switch (scaleMode) {
            case FIT:
                setScaleMode(ScaleMode.FILL);
                break;
            case FILL:
                setScaleMode(ScaleMode.STRETCH);
                break;
            case STRETCH:
            default:
                setScaleMode(ScaleMode.FIT);
                break;
        }
        return scaleMode;
    }

    public float getZoomScale() {
        return zoomScale;
    }

    public float getPanX() {
        return panX;
    }

    public float getPanY() {
        return panY;
    }

    public void setZoomAndPan(float scale, float panX, float panY) {
        this.zoomScale = Math.max(1.0f, Math.min(4.0f, scale));
        float viewW = getWidth();
        float viewH = getHeight();
        this.panX = clampPan(panX, viewW, this.zoomScale);
        this.panY = clampPan(panY, viewH, this.zoomScale);

        setScaleX(this.zoomScale);
        setScaleY(this.zoomScale);
        setTranslationX(this.panX);
        setTranslationY(this.panY);
    }

    public void resetZoom() {
        setZoomAndPan(1f, 0f, 0f);
    }

    public static float clampPan(float pan, float viewSize, float scale) {
        float maxPan = Math.max(0f, viewSize * (scale - 1f) / 2f);
        return Math.max(-maxPan, Math.min(maxPan, pan));
    }

    public static int[] computeMeasuredSize(int availableWidth, int availableHeight, int videoWidth, int videoHeight, ScaleMode mode) {
        if (videoWidth <= 0 || videoHeight <= 0 || availableWidth <= 0 || availableHeight <= 0) {
            return new int[]{availableWidth, availableHeight};
        }
        if (mode == ScaleMode.STRETCH) {
            return new int[]{availableWidth, availableHeight};
        }
        float scale;
        if (mode == ScaleMode.FILL) {
            scale = Math.max((float) availableWidth / videoWidth, (float) availableHeight / videoHeight);
        } else {
            scale = Math.min((float) availableWidth / videoWidth, (float) availableHeight / videoHeight);
        }
        int width = Math.round(videoWidth * scale);
        int height = Math.round(videoHeight * scale);
        return new int[]{width, height};
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int availableWidth = MeasureSpec.getSize(widthMeasureSpec);
        int availableHeight = MeasureSpec.getSize(heightMeasureSpec);
        if (videoWidth <= 0 || videoHeight <= 0 || availableWidth <= 0 || availableHeight <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        int[] measured = computeMeasuredSize(availableWidth, availableHeight, videoWidth, videoHeight, scaleMode);
        setMeasuredDimension(measured[0], measured[1]);
    }
}
