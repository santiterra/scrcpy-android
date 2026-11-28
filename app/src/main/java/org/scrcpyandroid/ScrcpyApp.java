package org.scrcpyandroid;

import android.app.Application;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

public class ScrcpyApp extends Application {

    public static final String PREFS = "scrcpy_usb";
    public static final String PREF_THEME_MODE = "theme_mode";

    @Override
    public void onCreate() {
        super.onCreate();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        applyThemeMode(prefs.getInt(PREF_THEME_MODE, 0));
    }

    public static int nightModeForIndex(int mode) {
        if (mode == 1) {
            return AppCompatDelegate.MODE_NIGHT_NO;
        } else if (mode == 2) {
            return AppCompatDelegate.MODE_NIGHT_YES;
        }
        return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    public static void applyThemeMode(int mode) {
        int target = nightModeForIndex(mode);
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target);
        }
    }
}
