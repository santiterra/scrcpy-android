package org.scrcpyandroid.ui;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.os.LocaleListCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.scrcpyandroid.R;
import org.scrcpyandroid.ScrcpyApp;
import org.scrcpyandroid.scrcpy.GamepadCalibration;
import org.scrcpyandroid.scrcpy.GamepadController;
import org.scrcpyandroid.wifi.SavedSendersStore;

public class SettingsActivity extends AppCompatActivity {

    public static final String EXTRA_SCROLL_TO_GAMEPADS = "scroll_to_gamepads";

    private Spinner resolutionSpinner;
    private Spinner bitrateSpinner;
    private Spinner videoCodecSpinner;
    private Spinner maxFpsSpinner;
    private Spinner audioCodecSpinner;
    private Spinner themeSpinner;
    private Spinner languageSpinner;
    private Spinner gamepadModeSpinner;
    private com.google.android.material.slider.Slider deadzoneSlider;
    private TextView deadzoneLabel;
    private MaterialSwitch stayAwakeSwitch;
    private MaterialSwitch audioSwitch;
    private MaterialSwitch virtualDisplaySwitch;
    private MaterialSwitch turnScreenOffSwitch;
    private MaterialSwitch powerOffOnCloseSwitch;
    private MaterialSwitch clipboardSyncSwitch;
    private MaterialSwitch quickReconnectSwitch;
    private MaterialSwitch gamepadRumbleSwitch;
    private LinearLayout gamepadList;
    private InputManager inputManager;
    private CalibrationDialog calibrationDialog;
    private final java.util.Map<Integer, View> gamepadRows = new java.util.HashMap<>();
    private View highlightedRow;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final InputManager.InputDeviceListener gamepadListener = new InputManager.InputDeviceListener() {
        @Override
        public void onInputDeviceAdded(int deviceId) {
            runOnUiThread(SettingsActivity.this::refreshGamepads);
        }

        @Override
        public void onInputDeviceRemoved(int deviceId) {
            runOnUiThread(SettingsActivity.this::refreshGamepads);
        }

        @Override
        public void onInputDeviceChanged(int deviceId) {
            runOnUiThread(SettingsActivity.this::refreshGamepads);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        bindViews();

        if (getIntent().getBooleanExtra(EXTRA_SCROLL_TO_GAMEPADS, false)) {
            View scroll = findViewById(R.id.settings_scroll);
            View card = findViewById(R.id.card_gamepads);
            if (scroll != null && card != null) {
                scroll.post(() -> scroll.scrollTo(0, card.getTop()));
            }
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        View currentScroll = findViewById(R.id.settings_scroll);
        int scrollY = currentScroll != null ? currentScroll.getScrollY() : 0;
        handler.removeCallbacks(clearDetection);
        bindViews();
        View newScroll = findViewById(R.id.settings_scroll);
        if (newScroll != null && scrollY > 0) {
            newScroll.post(() -> newScroll.scrollTo(0, scrollY));
        }
    }

    private void bindViews() {
        setContentView(R.layout.activity_settings);

        SharedPreferences prefs = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE);

        findViewById(R.id.button_back).setOnClickListener(v -> finish());

        View header = findViewById(R.id.settings_header);
        int headerStart = header.getPaddingStart();
        int headerTop = header.getPaddingTop();
        int headerEnd = header.getPaddingEnd();
        int headerBottom = header.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(header, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPaddingRelative(headerStart + bars.left, headerTop + bars.top,
                    headerEnd + bars.right, headerBottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(header);

        View scrollContent = findViewById(R.id.settings_scroll_content);
        int contentStart = scrollContent.getPaddingStart();
        int contentTop = scrollContent.getPaddingTop();
        int contentEnd = scrollContent.getPaddingEnd();
        int contentBottom = scrollContent.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(scrollContent, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPaddingRelative(contentStart + bars.left, contentTop,
                    contentEnd + bars.right, contentBottom + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(scrollContent);

        resolutionSpinner = findViewById(R.id.spinner_resolution);
        bitrateSpinner = findViewById(R.id.spinner_bitrate);
        videoCodecSpinner = findViewById(R.id.spinner_video_codec);
        maxFpsSpinner = findViewById(R.id.spinner_max_fps);
        audioCodecSpinner = findViewById(R.id.spinner_audio_codec);
        themeSpinner = findViewById(R.id.spinner_theme);
        languageSpinner = findViewById(R.id.spinner_language);
        gamepadModeSpinner = findViewById(R.id.spinner_gamepad_mode);
        deadzoneSlider = findViewById(R.id.slider_deadzone);
        deadzoneLabel = findViewById(R.id.text_deadzone_label);
        stayAwakeSwitch = findViewById(R.id.switch_awake);
        audioSwitch = findViewById(R.id.switch_audio);
        virtualDisplaySwitch = findViewById(R.id.switch_virtual_display);
        turnScreenOffSwitch = findViewById(R.id.switch_turn_screen_off);
        powerOffOnCloseSwitch = findViewById(R.id.switch_power_off_on_close);
        clipboardSyncSwitch = findViewById(R.id.switch_clipboard_sync);
        quickReconnectSwitch = findViewById(R.id.switch_wifi_quick_reconnect);
        gamepadRumbleSwitch = findViewById(R.id.switch_gamepad_rumble);
        gamepadList = findViewById(R.id.gamepad_list);

        setupSpinner(resolutionSpinner, R.array.resolution_labels, MainActivity.PREF_RESOLUTION, 3);
        setupSpinner(bitrateSpinner, R.array.bitrate_labels, MainActivity.PREF_BITRATE, 0);
        setupSpinner(videoCodecSpinner, R.array.video_codec_labels, MainActivity.PREF_VIDEO_CODEC, 0);
        setupSpinner(maxFpsSpinner, R.array.fps_labels, MainActivity.PREF_MAX_FPS, 1);
        setupSpinner(audioCodecSpinner, R.array.audio_codec_labels, MainActivity.PREF_AUDIO_CODEC, 0);
        setupSpinner(gamepadModeSpinner, R.array.gamepad_mode_labels, MainActivity.PREF_GAMEPAD_MODE, 0);
        setupThemeSpinner(prefs);
        setupLanguageSpinner();

        int deadzoneVal = Math.max(0, Math.min(25, prefs.getInt(MainActivity.PREF_GAMEPAD_DEADZONE, 4)));
        if (deadzoneSlider != null) {
            deadzoneSlider.setValue(deadzoneVal);
            deadzoneLabel.setText(getString(R.string.gamepad_deadzone_value, deadzoneVal));
            deadzoneSlider.addOnChangeListener((slider, value, fromUser) -> {
                int iv = Math.round(value);
                deadzoneLabel.setText(getString(R.string.gamepad_deadzone_value, iv));
                prefs.edit().putInt(MainActivity.PREF_GAMEPAD_DEADZONE, iv).apply();
            });
        }

        if (gamepadRumbleSwitch != null) {
            gamepadRumbleSwitch.setChecked(prefs.getBoolean(MainActivity.PREF_GAMEPAD_RUMBLE, true));
            gamepadRumbleSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                    prefs.edit().putBoolean(MainActivity.PREF_GAMEPAD_RUMBLE, isChecked).apply());
        }

        stayAwakeSwitch.setChecked(prefs.getBoolean(MainActivity.PREF_STAY_AWAKE, true));
        stayAwakeSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(MainActivity.PREF_STAY_AWAKE, isChecked).apply());

        boolean audioEnabled = prefs.getBoolean(MainActivity.PREF_AUDIO, true);
        audioSwitch.setChecked(audioEnabled);
        audioCodecSpinner.setEnabled(audioEnabled);
        audioSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(MainActivity.PREF_AUDIO, isChecked).apply();
            audioCodecSpinner.setEnabled(isChecked);
        });

        virtualDisplaySwitch.setChecked(prefs.getBoolean(MainActivity.PREF_VIRTUAL_DISPLAY, false));
        virtualDisplaySwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(MainActivity.PREF_VIRTUAL_DISPLAY, isChecked).apply());

        turnScreenOffSwitch.setChecked(prefs.getBoolean(MainActivity.PREF_TURN_SCREEN_OFF, false));
        turnScreenOffSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(MainActivity.PREF_TURN_SCREEN_OFF, isChecked).apply());

        powerOffOnCloseSwitch.setChecked(prefs.getBoolean(MainActivity.PREF_POWER_OFF_ON_CLOSE, false));
        powerOffOnCloseSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(MainActivity.PREF_POWER_OFF_ON_CLOSE, isChecked).apply());

        clipboardSyncSwitch.setChecked(prefs.getBoolean(MainActivity.PREF_CLIPBOARD_SYNC, true));
        clipboardSyncSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(MainActivity.PREF_CLIPBOARD_SYNC, isChecked).apply());

        if (quickReconnectSwitch != null) {
            quickReconnectSwitch.setChecked(SavedSendersStore.isQuickReconnectEnabled(this));
            quickReconnectSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                    SavedSendersStore.setQuickReconnectEnabled(this, isChecked));
        }

        refreshGamepads();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (inputManager != null) {
            inputManager.registerInputDeviceListener(gamepadListener, handler);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(gamepadListener);
        }
        if (calibrationDialog != null && calibrationDialog.isShowing()) {
            calibrationDialog.dismiss();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void setupSpinner(Spinner spinner, int labels, String preferenceKey, int defaultPosition) {
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(
                this, labels, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int position = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE).getInt(preferenceKey, defaultPosition);
        if (position >= 0 && position < adapter.getCount()) {
            spinner.setSelection(position, false);
        }
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE).edit()
                        .putInt(preferenceKey, pos).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupThemeSpinner(SharedPreferences prefs) {
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(
                this, R.array.theme_labels, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        themeSpinner.setAdapter(adapter);
        int current = prefs.getInt(ScrcpyApp.PREF_THEME_MODE, 0);
        if (current >= 0 && current < adapter.getCount()) {
            themeSpinner.setSelection(current, false);
        }
        themeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                int targetNightMode = ScrcpyApp.nightModeForIndex(position);
                int saved = prefs.getInt(ScrcpyApp.PREF_THEME_MODE, 0);
                if (saved != position || AppCompatDelegate.getDefaultNightMode() != targetNightMode) {
                    prefs.edit().putInt(ScrcpyApp.PREF_THEME_MODE, position).apply();
                    AppCompatDelegate.setDefaultNightMode(targetNightMode);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupLanguageSpinner() {
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(
                this, R.array.language_labels, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languageSpinner.setAdapter(adapter);

        String[] values = getResources().getStringArray(R.array.language_values);
        LocaleListCompat locales = AppCompatDelegate.getApplicationLocales();
        String currentTag = locales.isEmpty() ? "system" : locales.toLanguageTags().split(",")[0];
        int selectedIndex = 0;
        for (int i = 0; i < values.length; i++) {
            if (currentTag.startsWith(values[i])) {
                selectedIndex = i;
                break;
            }
        }
        final int[] currentIndex = { selectedIndex };
        languageSpinner.setSelection(selectedIndex, false);
        languageSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == currentIndex[0]) {
                    return;
                }
                currentIndex[0] = position;
                String tag = values[position];
                LocaleListCompat target = "system".equals(tag)
                        ? LocaleListCompat.getEmptyLocaleList()
                        : LocaleListCompat.forLanguageTags(tag);
                if (!target.equals(AppCompatDelegate.getApplicationLocales())) {
                    languageSpinner.post(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            AppCompatDelegate.setApplicationLocales(target);
                        }
                    });
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void refreshGamepads() {
        if (gamepadList == null || inputManager == null) {
            return;
        }
        gamepadList.removeAllViews();
        gamepadRows.clear();
        highlightedRow = null;
        boolean found = false;
        for (int id : inputManager.getInputDeviceIds()) {
            InputDevice device = inputManager.getInputDevice(id);
            if (!GamepadController.isGamepadDevice(device)) {
                continue;
            }
            found = true;
            View row = LayoutInflater.from(this).inflate(R.layout.item_gamepad, gamepadList, false);
            TextView name = row.findViewById(R.id.gamepad_name);
            String label = device.getName() == null
                    ? getString(R.string.gamepad_default_name) : device.getName();
            name.setText(getString(R.string.gamepad_row_label, label,
                    device.getVendorId(), device.getProductId()));
            MaterialButton calibrate = row.findViewById(R.id.button_calibrate);
            MaterialButton test = row.findViewById(R.id.button_test);
            final int deviceId = id;
            calibrate.setOnClickListener(v -> showCalibrationDialog(deviceId, device, label, false));
            test.setOnClickListener(v -> showCalibrationDialog(deviceId, device, label, true));
            gamepadRows.put(deviceId, row);
            gamepadList.addView(row);
        }
        if (!found) {
            TextView empty = new TextView(this);
            empty.setText(R.string.gamepad_none);
            empty.setTextColor(MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
            gamepadList.addView(empty);
        }
    }

    private void showCalibrationDialog(int deviceId, InputDevice device, String label, boolean testOnly) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (calibrationDialog != null && calibrationDialog.isShowing()) {
            calibrationDialog.dismiss();
        }
        calibrationDialog = new CalibrationDialog(this, deviceId,
                GamepadCalibration.keyOf(device), label, testOnly);
        calibrationDialog.show();
    }

    private final Runnable clearDetection = () -> {
        if (highlightedRow != null) {
            highlightedRow.setBackgroundResource(R.drawable.bg_gamepad_row);
        }
        highlightedRow = null;
    };

    private void flashGamepadRow(int deviceId) {
        View row = gamepadRows.get(deviceId);
        if (row == null) {
            return;
        }
        handler.removeCallbacks(clearDetection);
        if (highlightedRow != null && highlightedRow != row) {
            highlightedRow.setBackgroundResource(R.drawable.bg_gamepad_row);
        }
        highlightedRow = row;
        row.setBackgroundResource(R.drawable.bg_gamepad_row_detected);
        handler.postDelayed(clearDetection, 1200);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (calibrationDialog != null && calibrationDialog.isShowing()
                && calibrationDialog.onKey(event)) {
            return true;
        }
        if (event.getDevice() != null && gamepadRows.containsKey(event.getDevice().getId())) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                flashGamepadRow(event.getDevice().getId());
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (calibrationDialog != null && calibrationDialog.isShowing()
                && calibrationDialog.onMotion(event)) {
            return true;
        }
        if (event.getDevice() != null && gamepadRows.containsKey(event.getDevice().getId())) {
            flashGamepadRow(event.getDevice().getId());
        }
        return super.dispatchGenericMotionEvent(event);
    }
}
