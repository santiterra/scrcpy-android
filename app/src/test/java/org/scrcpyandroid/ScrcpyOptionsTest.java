package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.scrcpy.ScrcpyOptions;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScrcpyOptionsTest {

    @Test
    public void buildCommandMatchesScrcpyServer501Format() {
        ScrcpyOptions options = new ScrcpyOptions(1920, 8_000_000);
        String cmd = options.buildCommand(0x0000002a);

        String expected = "CLASSPATH=/data/local/tmp/scrcpy-server.jar"
                + " app_process / com.genymobile.scrcpy.Server 5.0.1"
                + " scid=0000002a"
                + " log_level=info"
                + " video=true"
                + " audio=true"
                + " audio_codec=raw"
                + " control=true"
                + " tunnel_forward=true"
                + " send_dummy_byte=false"
                + " send_device_meta=true"
                + " send_stream_meta=true"
                + " send_frame_meta=true"
                + " cleanup=false"
                + " power_on=true"
                + " clipboard_autosync=false"
                + " video_codec=h264"
                + " video_codec_options=i-frame-interval=1"
                + " max_fps=60"
                + " video_bit_rate=8000000"
                + " max_size=1920"
                + " stay_awake=true";

        assertEquals(expected, cmd);
    }

    @Test
    public void scidFormatsHighValuesAs8LowercaseHexDigits() {
        ScrcpyOptions options = new ScrcpyOptions(0, 4_000_000);
        String high = options.buildCommand(0x7fedcba9);
        assertTrue(high.contains(" scid=7fedcba9 "));

        String unsignedHigh = options.buildCommand(0xdeadbeef);
        assertTrue(unsignedHigh.contains(" scid=deadbeef "));
    }

    @Test
    public void maxSizeIsOnlyIncludedWhenPositive() {
        ScrcpyOptions nativeSize = new ScrcpyOptions(0, 8_000_000);
        assertFalse(nativeSize.buildCommand(1).contains("max_size="));

        ScrcpyOptions negativeSize = new ScrcpyOptions(-100, 8_000_000);
        assertFalse(negativeSize.buildCommand(1).contains("max_size="));

        ScrcpyOptions capped = new ScrcpyOptions(1280, 8_000_000);
        assertTrue(capped.buildCommand(1).contains(" max_size=1280 "));
    }

    @Test
    public void stayAwakeReflectsOptionFlag() {
        ScrcpyOptions options = new ScrcpyOptions(0, 8_000_000);
        assertTrue(options.buildCommand(1).endsWith(" stay_awake=true"));

        options.stayAwake = false;
        assertTrue(options.buildCommand(1).contains(" stay_awake=false"));
    }

    @Test
    public void powerOffOnCloseAndClipboardAutosyncOptions() {
        ScrcpyOptions options = new ScrcpyOptions(0, 8_000_000);
        assertFalse(options.powerOffOnClose);
        assertFalse(options.clipboardAutosync);

        String cmdDefault = options.buildCommand(1);
        assertTrue(cmdDefault.contains(" clipboard_autosync=false"));
        assertFalse(cmdDefault.contains("power_off_on_close"));

        options.powerOffOnClose = true;
        options.clipboardAutosync = true;
        String cmdCustom = options.buildCommand(1);
        assertTrue(cmdCustom.contains(" clipboard_autosync=true"));
        assertTrue(cmdCustom.endsWith(" power_off_on_close=true"));
    }

    @Test
    public void audioReflectsOptionFlag() {
        ScrcpyOptions options = new ScrcpyOptions(0, 8_000_000);
        assertTrue(options.audio);
        String withAudio = options.buildCommand(1);
        assertTrue(withAudio.contains(" audio=true "));
        assertTrue(withAudio.contains(" audio_codec=raw "));

        options.audio = false;
        String withoutAudio = options.buildCommand(1);
        assertTrue(withoutAudio.contains(" audio=false "));
        assertFalse(withoutAudio.contains("audio_codec=raw"));
    }

    @Test
    public void buildCommandIsIndependentOfTurkishDefaultLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            ScrcpyOptions options = new ScrcpyOptions(1600, 16_000_000);
            String cmd = options.buildCommand(0x0123abcd);

            assertTrue(cmd.contains(" scid=0123abcd "));
            assertFalse(cmd.contains("ı"));
            assertFalse(cmd.contains("İ"));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    public void buildCommandIncludesVideoAudioCodecsFpsAndVirtualDisplay() {
        ScrcpyOptions options = new ScrcpyOptions(1920, 12_000_000);
        options.videoCodec = "h265";
        options.audioCodec = "opus";
        options.maxFps = 120;
        options.newDisplay = "1920x1080/320";

        String cmd = options.buildCommand(0x1234);
        assertTrue(cmd.contains(" video_codec=h265 "));
        assertTrue(cmd.contains(" audio_codec=opus "));
        assertTrue(cmd.contains(" max_fps=120 "));
        assertTrue(cmd.contains(" new_display=1920x1080/320 "));
        assertTrue(cmd.contains(" vd_system_decorations=true "));
    }
}
