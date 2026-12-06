package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.ui.AspectSurfaceView;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class AspectScaleMathTest {

    @Test
    public void testComputeMeasuredSizeFit() {
        // Portrait video (1080x1920) in landscape host (1920x1080)
        // FIT scale = min(1920/1080, 1080/1920) = min(1.777, 0.5625) = 0.5625
        // width = round(1080 * 0.5625) = 608, height = round(1920 * 0.5625) = 1080
        int[] size = AspectSurfaceView.computeMeasuredSize(1920, 1080, 1080, 1920, AspectSurfaceView.ScaleMode.FIT);
        assertArrayEquals(new int[]{608, 1080}, size);
    }

    @Test
    public void testComputeMeasuredSizeFill() {
        // Portrait video (1080x1920) in landscape host (1920x1080)
        // FILL scale = max(1920/1080, 1080/1920) = max(1.777, 0.5625) = 1.7777
        // width = round(1080 * 1.7777) = 1920, height = round(1920 * 1.7777) = 3413
        int[] size = AspectSurfaceView.computeMeasuredSize(1920, 1080, 1080, 1920, AspectSurfaceView.ScaleMode.FILL);
        assertArrayEquals(new int[]{1920, 3413}, size);
    }

    @Test
    public void testComputeMeasuredSizeStretch() {
        int[] size = AspectSurfaceView.computeMeasuredSize(1920, 1080, 1080, 1920, AspectSurfaceView.ScaleMode.STRETCH);
        assertArrayEquals(new int[]{1920, 1080}, size);
    }

    @Test
    public void testClampPan() {
        // viewSize = 1000, scale = 2.0f -> maxPan = 1000 * (2.0f - 1.0f) / 2.0f = 500f
        assertEquals(500f, AspectSurfaceView.clampPan(800f, 1000f, 2.0f), 0.001f);
        assertEquals(-500f, AspectSurfaceView.clampPan(-800f, 1000f, 2.0f), 0.001f);
        assertEquals(200f, AspectSurfaceView.clampPan(200f, 1000f, 2.0f), 0.001f);
        // scale = 1.0f -> maxPan = 0f
        assertEquals(0f, AspectSurfaceView.clampPan(300f, 1000f, 1.0f), 0.001f);
    }
}
