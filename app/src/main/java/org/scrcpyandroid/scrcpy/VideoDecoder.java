package org.scrcpyandroid.scrcpy;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Process;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Decodes the H.264 stream produced by scrcpy-server and renders it directly
 * on a Surface. Frames are queued so the network reader never blocks the
 * decoder and vice versa.
 */
public final class VideoDecoder {

    public interface Listener {
        void onVideoSize(int width, int height);

        void onDecoderError(String message);
    }

    private volatile Surface surface;
    private volatile Surface pendingSurface;
    private final String videoCodec;
    private final Listener listener;
    private final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(2);
    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
    private static final long SHUTDOWN_TIMEOUT_MS = 3000;

    private final Thread thread;
    private final CountDownLatch released = new CountDownLatch(1);
    private volatile boolean running = true;

    private volatile MediaCodec codec;
    private int sessionWidth;
    private int sessionHeight;
    private final AtomicLong framesRendered = new AtomicLong();
    private final AtomicLong framesDropped = new AtomicLong();
    private int framesOut;

    public VideoDecoder(Surface surface, Listener listener) {
        this(surface, "h264", listener);
    }

    public VideoDecoder(Surface surface, String videoCodec, Listener listener) {
        this.surface = surface;
        this.videoCodec = videoCodec != null ? videoCodec : "h264";
        this.listener = listener;
        this.thread = new Thread(this::decodeLoop, "scrcpy-decoder");
        this.thread.setDaemon(true);
    }

    /**
     * Requests switching the output Surface on the decoder thread so {@link MediaCodec}
     * is never touched concurrently across threads.
     */
    public void setOutputSurface(Surface newSurface) {
        if (newSurface == null) {
            return;
        }
        this.surface = newSurface;
        this.pendingSurface = newSurface;
        Frame marker = new Frame();
        marker.surfaceUpdate = true;
        queue.offer(marker);
    }

    public static final String MIME_VIDEO_AV1 = "video/av01";

    public static String mimeTypeFor(String scrcpyCodec) {
        if ("h265".equalsIgnoreCase(scrcpyCodec) || "hevc".equalsIgnoreCase(scrcpyCodec)) {
            return MediaFormat.MIMETYPE_VIDEO_HEVC;
        }
        if ("av1".equalsIgnoreCase(scrcpyCodec)) {
            return MIME_VIDEO_AV1;
        }
        return MediaFormat.MIMETYPE_VIDEO_AVC;
    }

    public static boolean isCodecSupported(String scrcpyCodec) {
        if (scrcpyCodec == null) {
            return false;
        }
        String mime;
        if ("h264".equalsIgnoreCase(scrcpyCodec)) {
            mime = MediaFormat.MIMETYPE_VIDEO_AVC;
        } else if ("h265".equalsIgnoreCase(scrcpyCodec) || "hevc".equalsIgnoreCase(scrcpyCodec)) {
            mime = MediaFormat.MIMETYPE_VIDEO_HEVC;
        } else if ("av1".equalsIgnoreCase(scrcpyCodec)) {
            mime = MIME_VIDEO_AV1;
        } else {
            return false;
        }
        try {
            android.media.MediaCodecList list = new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
            return list.findDecoderForFormat(MediaFormat.createVideoFormat(mime, 1280, 720)) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public long getFramesRendered() {
        return framesRendered.get();
    }

    public long getFramesDropped() {
        return framesDropped.get();
    }

    public void start() {
        thread.start();
    }

    public void setSessionSize(int width, int height) {
        Frame frame = new Frame();
        frame.session = true;
        frame.width = width;
        frame.height = height;
        enqueue(frame);
    }

    public void submitConfig(int width, int height, byte[] data) {
        Frame frame = new Frame();
        frame.config = true;
        frame.width = width;
        frame.height = height;
        frame.data = data;
        enqueue(frame);
    }

    public void submitFrame(byte[] data, long pts, boolean keyFrame) {
        Frame frame = new Frame();
        frame.data = data;
        frame.pts = pts;
        frame.keyFrame = keyFrame;
        enqueue(frame);
    }

    private void enqueue(Frame frame) {
        try {
            queue.put(frame);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void decodeLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
        try {
            while (running) {
                // Blocking take: process each frame as soon as it arrives without polling.
                Frame frame = queue.take();
                if (!running) {
                    break;
                }
                applyPendingSurface();
                if (frame != null) {
                    if (frame.surfaceUpdate) {
                        continue;
                    } else if (frame.session) {
                        sessionWidth = frame.width;
                        sessionHeight = frame.height;
                        listener.onVideoSize(sessionWidth, sessionHeight);
                    } else if (frame.config) {
                        android.util.Log.i("ScrcpyUSB", "Decoder config " + frame.width + "x" + frame.height
                                + " bytes=" + frame.data.length);
                        reconfigure(frame.width, frame.height, frame.data);
                    } else if (codec != null) {
                        drainOutput();
                        queueFrame(frame);
                        drainOutput();
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            if (running) {
                listener.onDecoderError(t.getMessage() == null ? t.toString() : t.getMessage());
            }
        } finally {
            releaseCodec();
            released.countDown();
        }
    }

    private void applyPendingSurface() {
        Surface next = pendingSurface;
        if (next != null) {
            pendingSurface = null;
            if (codec != null && next.isValid()) {
                try {
                    codec.setOutputSurface(next);
                } catch (IllegalStateException | IllegalArgumentException ignored) {
                }
            }
        }
    }

    private void reconfigure(int width, int height, byte[] config) {
        releaseCodec();
        if (width <= 0 || height <= 0) {
            width = sessionWidth;
            height = sessionHeight;
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalStateException("Unknown video size");
        }

        String mime = mimeTypeFor(videoCodec);
        byte[] sps = null;
        byte[] pps = null;
        if (MediaFormat.MIMETYPE_VIDEO_AVC.equals(mime)) {
            List<byte[]> nalUnits = splitAnnexB(config);
            sps = firstNalOfType(nalUnits, 7);
            pps = firstNalOfType(nalUnits, 8);
        }
        MediaFormat format = buildFormat(mime, width, height, sps, pps, config, true);

        MediaCodec created = null;
        try {
            created = MediaCodec.createDecoderByType(mime);
            try {
                created.configure(format, surface, null, 0);
            } catch (RuntimeException firstError) {
                // Retry with a clean MediaFormat without optional low-latency / operating-rate hints.
                created.release();
                created = MediaCodec.createDecoderByType(mime);
                created.configure(buildFormat(mime, width, height, sps, pps, config, false), surface, null, 0);
            }
            created.start();
            codec = created;
        } catch (IOException | RuntimeException e) {
            if (created != null) {
                try {
                    created.release();
                } catch (RuntimeException ignored) {
                }
            }
            throw new IllegalStateException("Failed to start " + videoCodec + " decoder: " + e.getMessage(), e);
        }
    }

    private static MediaFormat buildFormat(String mime, int width, int height, byte[] sps, byte[] pps,
                                           byte[] config, boolean lowLatencyHints) {
        MediaFormat format = MediaFormat.createVideoFormat(mime, width, height);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(2 * 1024 * 1024, width * height));
        if (lowLatencyHints) {
            format.setInteger(MediaFormat.KEY_PRIORITY, 0);
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            }
        }
        if (sps != null) {
            format.setByteBuffer("csd-0", ByteBuffer.wrap(sps));
        }
        if (pps != null) {
            format.setByteBuffer("csd-1", ByteBuffer.wrap(pps));
        }
        if (sps == null && pps == null && config != null && config.length > 0) {
            // HEVC (VPS+SPS+PPS), AV1 config, or H.264 fallback extradata.
            format.setByteBuffer("csd-0", ByteBuffer.wrap(config));
        }
        return format;
    }

    private void queueFrame(Frame frame) throws InterruptedException {
        while (running && codec != null) {
            int inputIndex = codec.dequeueInputBuffer(20_000);
            if (inputIndex >= 0) {
                ByteBuffer input = codec.getInputBuffer(inputIndex);
                if (input == null) {
                    throw new IllegalStateException("El decodificador no devolvió un buffer de entrada");
                }
                input.clear();
                if (input.remaining() < frame.data.length) {
                    throw new IllegalStateException("Frame too large: "
                            + frame.data.length + " > " + input.remaining());
                }
                input.put(frame.data);
                // Local clock: the Sender's PTS is meaningless on the Host and
                // could cause the Surface to hold frames in the future.
                long nowUs = System.nanoTime() / 1000;
                int flags = frame.keyFrame ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                codec.queueInputBuffer(inputIndex, 0, frame.data.length, nowUs, flags);
                return;
            }
            // Free output buffers while waiting for an input buffer.
            drainOutput();
        }
    }

    private void drainOutput() {
        if (codec == null) {
            return;
        }
        int pendingIndex = -1;
        while (true) {
            int outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0);
            if (outputIndex >= 0) {
                if (pendingIndex >= 0) {
                    // A newer decoded frame is already ready: drop the stale one
                    // instead of queuing multiple frames onto SurfaceFlinger VSYNCs.
                    codec.releaseOutputBuffer(pendingIndex, false);
                    framesDropped.incrementAndGet();
                }
                pendingIndex = outputIndex;
                if (framesOut++ == 0) {
                    android.util.Log.i("ScrcpyUSB", "First decoded frame: " + bufferInfo.size + " bytes");
                }
                if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                // The format is only used for statistics here.
            } else {
                break;
            }
        }
        if (pendingIndex >= 0) {
            Surface s = surface;
            if (running && s != null && s.isValid()) {
                // Render on the next VSYNC; never wait for the remote timestamp.
                codec.releaseOutputBuffer(pendingIndex, System.nanoTime());
                framesRendered.incrementAndGet();
            } else {
                // Shutting down or Surface released during PiP transition: never render.
                codec.releaseOutputBuffer(pendingIndex, false);
                framesDropped.incrementAndGet();
            }
        }
    }

    private synchronized void releaseCodec() {
        if (codec != null) {
            try {
                codec.stop();
            } catch (RuntimeException ignored) {
            }
            try {
                codec.release();
            } catch (RuntimeException ignored) {
            }
            codec = null;
        }
    }

    /**
     * Stops the decoder and waits until the codec has actually been released on
     * the decoder thread (not just until the thread was signalled). Idempotent.
     *
     * @return true if the codec was released within {@code timeoutMs}. When it
     *         returns false the decoder thread still releases the codec later,
     *         and it never renders to the Surface again once shutdown started.
     */
    public boolean shutdown(long timeoutMs) {
        running = false;
        thread.interrupt();
        if (thread.getState() == Thread.State.NEW) {
            // Never started: there is no codec to release.
            released.countDown();
        }
        try {
            boolean ok = released.await(timeoutMs, TimeUnit.MILLISECONDS);
            if (!ok) {
                android.util.Log.w("ScrcpyUSB", "Codec release still pending after " + timeoutMs + " ms");
            }
            return ok;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void shutdown() {
        shutdown(SHUTDOWN_TIMEOUT_MS);
    }

    /** Splits an Annex-B buffer into NAL units, including their start codes. */
    static List<byte[]> splitAnnexB(byte[] data) {
        List<byte[]> result = new ArrayList<>();
        int start = -1;
        int i = 0;
        while (i + 3 < data.length) {
            if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) {
                if (start >= 0) {
                    result.add(copy(data, start, i - start));
                }
                start = i;
                i += 3;
            } else if (i + 4 < data.length && data[i] == 0 && data[i + 1] == 0
                    && data[i + 2] == 0 && data[i + 3] == 1) {
                if (start >= 0) {
                    result.add(copy(data, start, i - start));
                }
                start = i;
                i += 4;
            } else {
                i++;
            }
        }
        if (start >= 0 && start < data.length) {
            result.add(copy(data, start, data.length - start));
        }
        return result;
    }

    private static byte[] firstNalOfType(List<byte[]> nals, int type) {
        for (byte[] nal : nals) {
            int header = 0;
            if (nal.length > 4 && nal[0] == 0 && nal[1] == 0 && nal[2] == 0) {
                header = 4;
            } else if (nal.length > 3 && nal[0] == 0 && nal[1] == 0) {
                header = 3;
            }
            if (header < nal.length && (nal[header] & 0x1F) == type) {
                return nal;
            }
        }
        return null;
    }

    private static byte[] copy(byte[] source, int offset, int length) {
        byte[] result = new byte[length];
        System.arraycopy(source, offset, result, 0, length);
        return result;
    }

    private static final class Frame {
        byte[] data;
        long pts;
        boolean config;
        boolean keyFrame;
        boolean session;
        boolean surfaceUpdate;
        int width;
        int height;
    }
}
