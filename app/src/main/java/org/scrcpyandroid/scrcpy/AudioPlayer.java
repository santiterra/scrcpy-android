package org.scrcpyandroid.scrcpy;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Process;

import org.scrcpyandroid.adb.AdbStream;
import org.scrcpyandroid.adb.StreamReader;

import java.io.IOException;

/**
 * Plays raw 48 kHz stereo 16-bit PCM audio packets streamed by scrcpy-server
 * using a low-latency Android {@link AudioTrack}.
 */
public final class AudioPlayer {

    private static final String TAG = "ScrcpyUSB";
    private static final int SAMPLE_RATE = 48_000;
    private static final int CODEC_RAW = 0x00726177; // "\0raw"
    private static final int MAX_AUDIO_PACKET = 1024 * 1024;

    private final AdbStream stream;
    private final Thread thread;
    private volatile boolean running = true;

    public AudioPlayer(AdbStream stream) {
        this.stream = stream;
        this.thread = new Thread(this::playLoop, "scrcpy-audio");
        this.thread.setDaemon(true);
    }

    public void start() {
        thread.start();
    }

    public void stop() {
        running = false;
        thread.interrupt();
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }

    private void playLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioTrack track = null;
        try {
            StreamReader reader = new StreamReader(stream);
            byte[] codecBytes = new byte[4];
            reader.readFully(codecBytes, 0, 4);
            int codecId = readIntBigEndian(codecBytes, 0);
            if (codecId == 0 || codecId == 1) {
                android.util.Log.i(TAG, "Audio disabled or unsupported on Sender (codecId=" + codecId + ")");
                return;
            }
            if (codecId != CODEC_RAW) {
                android.util.Log.w(TAG, String.format("Unexpected audio codec id: 0x%08x", codecId));
                return;
            }

            int minBuffer = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufferSize = Math.max(minBuffer, SAMPLE_RATE * 4 / 25); // ~40 ms

            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build();
            track.play();
            android.util.Log.i(TAG, "Audio playback started (raw 48kHz stereo, buf=" + bufferSize + ")");

            byte[] header = new byte[12];
            byte[] payload = new byte[8192];
            while (running) {
                reader.readFully(header, 0, 12);
                long ptsFlags = readLongBigEndian(header, 0);
                int size = readIntBigEndian(header, 8);
                if (size < 0 || size > MAX_AUDIO_PACKET) {
                    android.util.Log.w(TAG, "Invalid audio packet size: " + size);
                    break;
                }
                if (size == 0) {
                    continue;
                }
                if (payload.length < size) {
                    payload = new byte[size];
                }
                reader.readFully(payload, 0, size);
                boolean config = (ptsFlags & (1L << 62)) != 0;
                if (config || !running) {
                    continue;
                }
                track.write(payload, 0, size);
            }
        } catch (Exception e) {
            if (running) {
                android.util.Log.w(TAG, "Audio loop ended: " + e.getMessage());
            }
        } finally {
            if (track != null) {
                try {
                    track.pause();
                    track.flush();
                    track.release();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static int readIntBigEndian(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static long readLongBigEndian(byte[] data, int offset) {
        return ((long) (data[offset] & 0xFF) << 56)
                | ((long) (data[offset + 1] & 0xFF) << 48)
                | ((long) (data[offset + 2] & 0xFF) << 40)
                | ((long) (data[offset + 3] & 0xFF) << 32)
                | ((long) (data[offset + 4] & 0xFF) << 24)
                | ((long) (data[offset + 5] & 0xFF) << 16)
                | ((long) (data[offset + 6] & 0xFF) << 8)
                | (data[offset + 7] & 0xFF);
    }
}
