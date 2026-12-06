package org.scrcpyandroid.ui;

public final class PipHelper {

    private static final float MIN_RATIO = 0.42f; // e.g. 9:21 or tall
    private static final float MAX_RATIO = 2.38f; // e.g. 21:9 or wide

    private PipHelper() {
    }

    public static int[] clampAspectRatio(int width, int height) {
        if (width <= 0 || height <= 0) {
            return new int[]{16, 9};
        }
        float ratio = (float) width / (float) height;
        if (ratio < MIN_RATIO) {
            // Too tall: clamp ratio to MIN_RATIO (width / height = 0.42 -> width = 420, height = 1000)
            return new int[]{420, 1000};
        } else if (ratio > MAX_RATIO) {
            // Too wide: clamp ratio to MAX_RATIO (width / height = 2.38 -> width = 2380, height = 1000)
            return new int[]{2380, 1000};
        }
        return new int[]{width, height};
    }
}
