package org.scrcpyandroid.scrcpy;

import java.util.Locale;

public final class ScrcpyOptions {

    public static final String SERVER_VERSION = "5.0.1";
    public static final String SERVER_PATH = "/data/local/tmp/scrcpy-server.jar";

    public int maxSize;
    public int bitRate;
    public int maxFps = 60;
    public boolean stayAwake = true;
    public boolean audio = true;
    public boolean powerOffOnClose = false;
    public boolean clipboardAutosync = false;

    public ScrcpyOptions(int maxSize, int bitRate) {
        this.maxSize = maxSize;
        this.bitRate = bitRate;
    }

    public String buildCommand(int scid) {
        StringBuilder cmd = new StringBuilder();
        cmd.append("CLASSPATH=").append(SERVER_PATH)
                .append(" app_process / com.genymobile.scrcpy.Server ")
                .append(SERVER_VERSION)
                .append(String.format(Locale.US, " scid=%08x", scid))
                .append(" log_level=info")
                .append(" video=true")
                .append(" audio=").append(audio);
        if (audio) {
            cmd.append(" audio_codec=raw");
        }
        cmd.append(" control=true")
                .append(" tunnel_forward=true")
                .append(" send_dummy_byte=false")
                .append(" send_device_meta=true")
                .append(" send_stream_meta=true")
                .append(" send_frame_meta=true")
                .append(" cleanup=false")
                .append(" power_on=true")
                .append(" clipboard_autosync=").append(clipboardAutosync)
                .append(" video_codec=h264")
                .append(" video_codec_options=i-frame-interval=1")
                .append(" max_fps=").append(maxFps)
                .append(" video_bit_rate=").append(bitRate);
        if (maxSize > 0) {
            cmd.append(" max_size=").append(maxSize);
        }
        cmd.append(" stay_awake=").append(stayAwake);
        if (powerOffOnClose) {
            cmd.append(" power_off_on_close=true");
        }
        return cmd.toString();
    }
}
