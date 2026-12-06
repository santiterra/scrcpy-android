package org.scrcpyandroid.scrcpy;

import java.util.Locale;

public final class VirtualDisplaySpec {

    private VirtualDisplaySpec() {
    }

    public static String computeSpec(int hostWidth, int hostHeight, int hostDpi, int maxSize) {
        int w = hostWidth;
        int h = hostHeight;
        if (maxSize > 0 && (w > maxSize || h > maxSize)) {
            if (w > h) {
                h = (int) Math.round((double) h * maxSize / w);
                w = maxSize;
            } else {
                w = (int) Math.round((double) w * maxSize / h);
                h = maxSize;
            }
        }
        w = Math.max(256, (w + 7) / 8 * 8);
        h = Math.max(256, (h + 7) / 8 * 8);
        int dpi = Math.max(120, Math.min(640, hostDpi));
        return String.format(Locale.US, "%dx%d/%d", w, h, dpi);
    }
}
