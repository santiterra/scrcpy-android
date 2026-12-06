package org.scrcpyandroid.ui;

public final class FloatingMenuPosition {
    private FloatingMenuPosition() {}

    public static float clampX(float rawX, int insetLeft, int insetRight, int parentW, int btnW, int margin) {
        float min = insetLeft + margin;
        float max = parentW - insetRight - btnW - margin;
        if (min > max) {
            return min;
        }
        return Math.max(min, Math.min(max, rawX));
    }

    public static float clampY(float rawY, int insetTop, int insetBottom, int parentH, int btnH, int margin) {
        float min = insetTop + margin;
        float max = parentH - insetBottom - btnH - margin;
        if (min > max) {
            return min;
        }
        return Math.max(min, Math.min(max, rawY));
    }

    public static boolean snapToEnd(float currentX, int insetLeft, int insetRight, int parentW, int btnW) {
        float leftBoundary = insetLeft;
        float rightBoundary = parentW - insetRight - btnW;
        float centerX = currentX + (btnW / 2f);
        float midPoint = (leftBoundary + rightBoundary + btnW) / 2f;
        return centerX >= midPoint;
    }

    public static float snappedX(boolean onEnd, int insetLeft, int insetRight, int parentW, int btnW, int margin) {
        if (onEnd) {
            return parentW - insetRight - btnW - margin;
        } else {
            return insetLeft + margin;
        }
    }

    public static float yToFraction(float y, int insetTop, int insetBottom, int parentH, int btnH, int margin) {
        float min = insetTop + margin;
        float max = parentH - insetBottom - btnH - margin;
        if (max <= min) {
            return 0f;
        }
        float clamped = Math.max(min, Math.min(max, y));
        return (clamped - min) / (max - min);
    }

    public static float fractionToY(float fraction, int insetTop, int insetBottom, int parentH, int btnH, int margin) {
        float min = insetTop + margin;
        float max = parentH - insetBottom - btnH - margin;
        if (max <= min) {
            return min;
        }
        float clampedFraction = Math.max(0f, Math.min(1f, fraction));
        return min + clampedFraction * (max - min);
    }
}
