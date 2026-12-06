package org.scrcpyandroid.scrcpy;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Process;

import org.scrcpyandroid.adb.AdbStream;
import org.scrcpyandroid.adb.StreamReader;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Plays 48 kHz stereo 16-bit PCM audio packets streamed by scrcpy-server
 * (Raw PCM, Opus, or AAC) using a low-latency Android {@link AudioTrack} and {@link MediaCodec}.
 */
public final class AudioPlayer {

    private static final String TAG = "ScrcpyUSB";
    private static final int SAMPLE_RATE = 48_000;
    private static final int CODEC_RAW = 0x00726177; // "\0raw"
    private static final int CODEC_OPUS = 0x6f707573; // "opus"
    private static final int CODEC_AAC = 0x00616163; // "\0aac"
    private static final int MAX_AUDIO_PACKET = 1024 * 1024;

    private final AdbStream stream;
    private final Context appContext;
    private final Thread thread;
    private volatile boolean running = true;
    private volatile boolean muted = false;
    private volatile boolean focusDucked = false;
    private volatile boolean focusPaused = false;
    private volatile AudioTrack activeTrack;

    public AudioPlayer(AdbStream stream) {
        this(stream, null);
    }

    public AudioPlayer(AdbStream stream, Context context) {
        this.stream = stream;
        this.appContext = context != null ? context.getApplicationContext() : null;
        this.thread = new Thread(this::playLoop, "scrcpy-audio");
        this.thread.setDaemon(true);
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
        applyVolume();
    }

    private void applyVolume() {
        AudioTrack t = activeTrack;
        if (t != null) {
            float gain = (muted || focusPaused) ? 0f : (focusDucked ? 0.2f : 1f);
            try {
                t.setVolume(gain);
            } catch (RuntimeException ignored) {
            }
        }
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

    public static boolean isCodecSupported(String scrcpyCodec) {
        if (scrcpyCodec == null || "raw".equalsIgnoreCase(scrcpyCodec)) {
            return true;
        }
        String mime;
        if ("opus".equalsIgnoreCase(scrcpyCodec)) {
            mime = MediaFormat.MIMETYPE_AUDIO_OPUS;
        } else if ("aac".equalsIgnoreCase(scrcpyCodec)) {
            mime = MediaFormat.MIMETYPE_AUDIO_AAC;
        } else {
            return false;
        }
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            return list.findDecoderForFormat(MediaFormat.createAudioFormat(mime, SAMPLE_RATE, 2)) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private void playLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioTrack track = null;
        MediaCodec codec = null;
        android.media.AudioManager audioManager = null;
        android.media.AudioAttributes audioAttributes = null;
        android.media.AudioFocusRequest focusRequest = null;
        try {
            StreamReader reader = new StreamReader(stream);
            byte[] codecBytes = new byte[4];
            reader.readFully(codecBytes, 0, 4);
            int codecId = readIntBigEndian(codecBytes, 0);
            if (codecId == 0 || codecId == 1) {
                android.util.Log.i(TAG, "Audio disabled or unsupported on Sender (codecId=" + codecId + ")");
                return;
            }
            if (codecId != CODEC_RAW && codecId != CODEC_OPUS && codecId != CODEC_AAC) {
                android.util.Log.w(TAG, String.format("Unexpected audio codec id: 0x%08x", codecId));
                return;
            }

            if (appContext != null) {
                audioManager = (android.media.AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
                if (audioManager != null) {
                    audioAttributes = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build();
                    focusRequest = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(audioAttributes)
                            .setAcceptsDelayedFocusGain(true)
                            .setOnAudioFocusChangeListener(focusChange -> {
                                if (focusChange == android.media.AudioManager.AUDIOFOCUS_GAIN) {
                                    focusDucked = false;
                                    focusPaused = false;
                                } else if (focusChange == android.media.AudioManager.AUDIOFOCUS_LOSS
                                        || focusChange == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                                    focusPaused = true;
                                } else if (focusChange == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                                    focusDucked = true;
                                }
                                applyVolume();
                            })
                            .build();
                    int focusResult = audioManager.requestAudioFocus(focusRequest);
                    if (focusResult != android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        focusPaused = true;
                    }
                }
            }

            int minBuffer = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufferSize = Math.max(minBuffer, SAMPLE_RATE * 4 / 25); // ~40 ms

            track = new AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes != null ? audioAttributes : new AudioAttributes.Builder()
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
            activeTrack = track;
            applyVolume();
            track.play();
            android.util.Log.i(TAG, "Audio playback started (codecId=0x" + Integer.toHexString(codecId) + ", 48kHz stereo)");

            boolean codecStarted = false;
            byte[] header = new byte[12];
            byte[] payload = new byte[8192];
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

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
                if (!running) {
                    break;
                }

                if (codecId == CODEC_RAW) {
                    if (!config) {
                        track.write(payload, 0, size);
                    }
                } else {
                    if (config) {
                        if (codec != null) {
                            try {
                                if (codecStarted) {
                                    codec.stop();
                                }
                            } catch (RuntimeException ignored) {
                            }
                            try {
                                codec.release();
                            } catch (RuntimeException ignored) {
                            }
                            codec = null;
                            codecStarted = false;
                        }
                        String mime = codecId == CODEC_OPUS ? MediaFormat.MIMETYPE_AUDIO_OPUS : MediaFormat.MIMETYPE_AUDIO_AAC;
                        MediaCodec created = MediaCodec.createDecoderByType(mime);
                        try {
                            MediaFormat format = MediaFormat.createAudioFormat(mime, SAMPLE_RATE, 2);
                            byte[] csd0 = java.util.Arrays.copyOf(payload, size);
                            format.setByteBuffer("csd-0", ByteBuffer.wrap(csd0));
                            if (codecId == CODEC_OPUS) {
                                // csd-1 = pre-skip (8 bytes LE 0L), csd-2 = seek pre-roll (8 bytes LE 80_000_000L)
                                ByteBuffer csd1 = ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                                csd1.putLong(0L);
                                ByteBuffer csd2 = ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                                csd2.putLong(80_000_000L);
                                format.setByteBuffer("csd-1", ByteBuffer.wrap(csd1.array()));
                                format.setByteBuffer("csd-2", ByteBuffer.wrap(csd2.array()));
                            }
                            created.configure(format, null, null, 0);
                            created.start();
                            codec = created;
                            codecStarted = true;
                        } catch (RuntimeException e) {
                            try {
                                created.release();
                            } catch (RuntimeException ignored) {
                            }
                            throw e;
                        }
                        android.util.Log.i(TAG, "Audio MediaCodec configured for " + mime + " config size=" + size);
                    } else if (codec != null && codecStarted) {
                        int inputIndex = codec.dequeueInputBuffer(10_000);
                        if (inputIndex >= 0) {
                            ByteBuffer inBuf = codec.getInputBuffer(inputIndex);
                            if (inBuf != null) {
                                inBuf.clear();
                                if (inBuf.remaining() >= size) {
                                    inBuf.put(payload, 0, size);
                                    long nowUs = System.nanoTime() / 1000;
                                    codec.queueInputBuffer(inputIndex, 0, size, nowUs, 0);
                                } else {
                                    android.util.Log.w(TAG, "Audio packet exceeds codec input buffer ("
                                            + size + " > " + inBuf.remaining() + "); dropping packet");
                                    codec.queueInputBuffer(inputIndex, 0, 0, 0, 0);
                                }
                            } else {
                                codec.queueInputBuffer(inputIndex, 0, 0, 0, 0);
                            }
                        }
                        while (true) {
                            int outIndex = codec.dequeueOutputBuffer(bufferInfo, 0);
                            if (outIndex >= 0) {
                                ByteBuffer outBuf = codec.getOutputBuffer(outIndex);
                                if (outBuf != null && bufferInfo.size > 0) {
                                    outBuf.position(bufferInfo.offset);
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size);
                                    track.write(outBuf, bufferInfo.size, AudioTrack.WRITE_BLOCKING);
                                }
                                codec.releaseOutputBuffer(outIndex, false);
                            } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                continue;
                            } else {
                                break;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            if (running) {
                android.util.Log.w(TAG, "Audio loop ended: " + e.getMessage());
            }
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (RuntimeException ignored) {
                }
                try {
                    codec.release();
                } catch (RuntimeException ignored) {
                }
            }
            activeTrack = null;
            if (track != null) {
                try {
                    track.pause();
                    track.flush();
                    track.release();
                } catch (RuntimeException ignored) {
                }
            }
            if (audioManager != null && focusRequest != null) {
                try {
                    audioManager.abandonAudioFocusRequest(focusRequest);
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
