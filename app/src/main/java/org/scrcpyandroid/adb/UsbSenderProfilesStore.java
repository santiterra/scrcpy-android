package org.scrcpyandroid.adb;

import android.content.Context;
import android.content.SharedPreferences;

public final class UsbSenderProfilesStore {

    private static final String PREFS_NAME = "scrcpy_usb_profiles";

    private UsbSenderProfilesStore() {
    }

    private static SharedPreferences getPrefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static int getResolutionIndex(Context context, String deviceKey) {
        return getPrefs(context).getInt(deviceKey + "_res", -1);
    }

    public static int getBitrateIndex(Context context, String deviceKey) {
        return getPrefs(context).getInt(deviceKey + "_bitrate", -1);
    }

    public static Boolean getAudioEnabled(Context context, String deviceKey) {
        SharedPreferences prefs = getPrefs(context);
        String key = deviceKey + "_audio";
        if (!prefs.contains(key)) {
            return null;
        }
        return prefs.getBoolean(key, true);
    }

    public static String getGamepadMode(Context context, String deviceKey) {
        return getPrefs(context).getString(deviceKey + "_gamepad", null);
    }

    public static void saveProfile(Context context, String deviceKey, int resolutionIndex, int bitrateIndex, Boolean audioEnabled, String gamepadMode) {
        SharedPreferences.Editor editor = getPrefs(context).edit();
        editor.putInt(deviceKey + "_res", resolutionIndex);
        editor.putInt(deviceKey + "_bitrate", bitrateIndex);
        if (audioEnabled == null) {
            editor.remove(deviceKey + "_audio");
        } else {
            editor.putBoolean(deviceKey + "_audio", audioEnabled);
        }
        if (gamepadMode == null) {
            editor.remove(deviceKey + "_gamepad");
        } else {
            editor.putString(deviceKey + "_gamepad", gamepadMode);
        }
        editor.apply();
    }

    public static int resolveInt(int override, int globalDefault) {
        return override >= 0 ? override : globalDefault;
    }

    public static boolean resolveBoolean(Boolean override, boolean globalDefault) {
        return override != null ? override : globalDefault;
    }

    public static String resolveString(String override, String globalDefault) {
        return override != null ? override : globalDefault;
    }
}
