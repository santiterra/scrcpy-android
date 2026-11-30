package org.scrcpyandroid.ui;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.hardware.input.InputManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.view.InputDevice;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.scrcpyandroid.R;
import org.scrcpyandroid.ScrcpyApp;
import org.scrcpyandroid.adb.UsbAdb;
import org.scrcpyandroid.scrcpy.GamepadController;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final String ACTION_USB_PERMISSION = "org.scrcpyandroid.USB_PERMISSION";
    static final String PREF_RESOLUTION = "resolution";
    static final String PREF_BITRATE = "bitrate";
    static final String PREF_STAY_AWAKE = "stay_awake";
    static final String PREF_AUDIO = "audio";

    private UsbManager usbManager;
    private InputManager inputManager;
    private UsbAdb.DeviceInfo selected;
    private boolean pendingStart;
    private UsbDevice pendingDevice;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private MaterialCardView heroCard;
    private View heroChip;
    private View usbStatusDot;
    private TextView heroChipText;
    private TextView heroTitle;
    private TextView usbStatus;
    private UsbHeroView usbHero;
    private MaterialButton quickBitrateButton;
    private final View[] padDots = new View[4];
    private MaterialButton startButton;
    private TextView statusText;
    private TextView summaryCable;
    private TextView summaryAuth;
    private TextView summaryPads;
    private TextView summaryBitrate;
    private final View[] stepBars = new View[3];
    private final TextView[] stepLabels = new TextView[3];

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                UsbDevice device = getUsbDevice(intent);
                if (granted) {
                    refreshDevice();
                    if (pendingStart && (device == null || isAttached(device))) {
                        pendingStart = false;
                        launchMirror(device != null ? device : pendingDevice);
                    }
                } else {
                    pendingStart = false;
                    Toast.makeText(MainActivity.this, R.string.usb_permission_denied,
                            Toast.LENGTH_LONG).show();
                    showStatus(R.string.usb_permission_denied);
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)
                    || UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                refreshDevice();
            }
        }
    };

    private final InputManager.InputDeviceListener gamepadListener = new InputManager.InputDeviceListener() {
        @Override
        public void onInputDeviceAdded(int deviceId) {
            runOnUiThread(MainActivity.this::refreshGamepadIndicators);
        }

        @Override
        public void onInputDeviceRemoved(int deviceId) {
            runOnUiThread(MainActivity.this::refreshGamepadIndicators);
        }

        @Override
        public void onInputDeviceChanged(int deviceId) {
            runOnUiThread(MainActivity.this::refreshGamepadIndicators);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);

        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);

        heroCard = findViewById(R.id.hero_card);
        heroChip = findViewById(R.id.hero_chip);
        usbStatusDot = findViewById(R.id.usb_status_dot);
        heroChipText = findViewById(R.id.hero_chip_text);
        heroTitle = findViewById(R.id.hero_title);
        usbStatus = findViewById(R.id.usb_status);
        usbHero = findViewById(R.id.usb_hero);
        quickBitrateButton = findViewById(R.id.button_quick_bitrate);
        padDots[0] = findViewById(R.id.pad_dot_1);
        padDots[1] = findViewById(R.id.pad_dot_2);
        padDots[2] = findViewById(R.id.pad_dot_3);
        padDots[3] = findViewById(R.id.pad_dot_4);
        startButton = findViewById(R.id.button_start);
        statusText = findViewById(R.id.status_text);
        summaryCable = findViewById(R.id.summary_cable);
        summaryAuth = findViewById(R.id.summary_auth);
        summaryPads = findViewById(R.id.summary_pads);
        summaryBitrate = findViewById(R.id.summary_bitrate);
        stepBars[0] = findViewById(R.id.step_1_bar);
        stepBars[1] = findViewById(R.id.step_2_bar);
        stepBars[2] = findViewById(R.id.step_3_bar);
        stepLabels[0] = findViewById(R.id.step_1_label);
        stepLabels[1] = findViewById(R.id.step_2_label);
        stepLabels[2] = findViewById(R.id.step_3_label);

        View scrollContent = findViewById(R.id.scroll_content);
        View bottomBar = findViewById(R.id.bottom_bar);
        int baseStart = scrollContent.getPaddingStart();
        int baseTop = scrollContent.getPaddingTop();
        int baseEnd = scrollContent.getPaddingEnd();
        int baseBottom = scrollContent.getPaddingBottom();
        boolean applyBottomToContent = bottomBar == null;
        ViewCompat.setOnApplyWindowInsetsListener(scrollContent, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPaddingRelative(baseStart + bars.left, baseTop + bars.top,
                    baseEnd + bars.right, baseBottom + (applyBottomToContent ? bars.bottom : 0));
            return insets;
        });
        ViewCompat.requestApplyInsets(scrollContent);

        if (bottomBar != null) {
            int barStart = bottomBar.getPaddingStart();
            int barTop = bottomBar.getPaddingTop();
            int barEnd = bottomBar.getPaddingEnd();
            int barBottom = Math.round(12 * getResources().getDisplayMetrics().density);
            ViewCompat.setOnApplyWindowInsetsListener(bottomBar, (view, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                view.setPaddingRelative(barStart + bars.left, barTop,
                        barEnd + bars.right, barBottom + bars.bottom);
                return insets;
            });
            ViewCompat.requestApplyInsets(bottomBar);
        }

        findViewById(R.id.button_settings).setOnClickListener(
                v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.button_diagnostics).setOnClickListener(v -> showDiagnostics());
        quickBitrateButton.setOnClickListener(v -> cycleBitrate());
        findViewById(R.id.button_quick_gamepads).setOnClickListener(v -> {
            Intent intent = new Intent(this, SettingsActivity.class);
            intent.putExtra(SettingsActivity.EXTRA_SCROLL_TO_GAMEPADS, true);
            startActivity(intent);
        });
        startButton.setOnClickListener(v -> startMirror());

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        ContextCompat.registerReceiver(this, usbReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (inputManager != null) {
            inputManager.registerInputDeviceListener(gamepadListener, handler);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDevice();
        refreshQuickBitrate();
        refreshGamepadIndicators();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(gamepadListener);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(usbReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onDestroy();
    }

    private void cycleBitrate() {
        SharedPreferences prefs = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE);
        String[] shortLabels = getResources().getStringArray(R.array.bitrate_short_labels);
        int current = prefs.getInt(PREF_BITRATE, 0);
        int next = (current + 1) % shortLabels.length;
        prefs.edit().putInt(PREF_BITRATE, next).apply();
        refreshQuickBitrate();
    }

    private void refreshQuickBitrate() {
        SharedPreferences prefs = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE);
        String[] shortLabels = getResources().getStringArray(R.array.bitrate_short_labels);
        int index = Math.max(0, Math.min(shortLabels.length - 1, prefs.getInt(PREF_BITRATE, 0)));
        quickBitrateButton.setText(getString(R.string.quick_bitrate_label, shortLabels[index]));
        if (summaryBitrate != null) {
            summaryBitrate.setText(shortLabels[index]);
        }
    }

    private void refreshGamepadIndicators() {
        int count = 0;
        if (inputManager != null) {
            for (int id : inputManager.getInputDeviceIds()) {
                InputDevice device = inputManager.getInputDevice(id);
                if (GamepadController.isGamepadDevice(device)) {
                    count++;
                    if (count >= padDots.length) {
                        break;
                    }
                }
            }
        }
        int onColor = ContextCompat.getColor(this, R.color.gamepad_pad_on);
        int offColor = ContextCompat.getColor(this, R.color.gamepad_pad_off);
        for (int i = 0; i < padDots.length; i++) {
            ViewCompat.setBackgroundTintList(padDots[i],
                    ColorStateList.valueOf(i < count ? onColor : offColor));
        }
        if (summaryPads != null) {
            summaryPads.setText(getString(R.string.summary_pads_count, count));
        }
    }

    private void showStatus(int resId) {
        statusText.setText(resId);
        statusText.setVisibility(View.VISIBLE);
    }

    private void clearStatus() {
        statusText.setText("");
        statusText.setVisibility(View.GONE);
    }

    private void applyHeroStyle(UsbHeroView.State state, int colorRes, int chipTextRes, int titleRes) {
        int accent = ContextCompat.getColor(this, colorRes);
        int chipBg = (accent & 0x00FFFFFF) | 0x20000000;
        usbHero.setState(state);
        ViewCompat.setBackgroundTintList(usbStatusDot, ColorStateList.valueOf(accent));
        ViewCompat.setBackgroundTintList(heroChip, ColorStateList.valueOf(chipBg));
        heroChipText.setTextColor(accent);
        heroChipText.setText(chipTextRes);
        heroTitle.setText(titleRes);

        if (state == UsbHeroView.State.IDLE) {
            heroCard.setStrokeColor((accent & 0x00FFFFFF) | 0x33000000);
            startButton.setEnabled(false);
            startButton.setText(R.string.start_mirror);
        } else if (state == UsbHeroView.State.FOUND) {
            heroCard.setStrokeColor((accent & 0x00FFFFFF) | 0x66000000);
            startButton.setEnabled(true);
            startButton.setText(R.string.button_permission);
        } else {
            heroCard.setStrokeColor((accent & 0x00FFFFFF) | 0x66000000);
            startButton.setEnabled(true);
            startButton.setText(R.string.start_mirror);
        }

        if (summaryCable != null) {
            summaryCable.setText(state == UsbHeroView.State.IDLE
                    ? R.string.summary_not_detected : R.string.summary_connected);
        }
        if (summaryAuth != null) {
            summaryAuth.setText(state == UsbHeroView.State.READY
                    ? R.string.summary_granted : R.string.summary_pending);
        }
        int activeStep = state == UsbHeroView.State.READY ? 2
                : (state == UsbHeroView.State.FOUND ? 1 : 0);
        int muted = com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF757575);
        int barOff = ContextCompat.getColor(this, R.color.hero_cable_idle);
        for (int i = 0; i < stepBars.length; i++) {
            if (stepBars[i] != null) {
                ViewCompat.setBackgroundTintList(stepBars[i],
                        ColorStateList.valueOf(i <= activeStep ? accent : barOff));
            }
            if (stepLabels[i] != null) {
                stepLabels[i].setTextColor(i == activeStep ? accent : muted);
                stepLabels[i].setTypeface(null, i == activeStep ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
    }

    private void refreshDevice() {
        clearStatus();
        if (usbManager == null) {
            usbStatus.setText(R.string.usb_unavailable);
            applyHeroStyle(UsbHeroView.State.IDLE, R.color.status_disconnected,
                    R.string.hero_chip_searching, R.string.step2_title);
            selected = null;
            return;
        }
        List<UsbAdb.DeviceInfo> devices = UsbAdb.findAdbDevices(usbManager);
        if (devices.isEmpty()) {
            selected = null;
            usbStatus.setText(R.string.usb_not_found);
            applyHeroStyle(UsbHeroView.State.IDLE, R.color.status_disconnected,
                    R.string.hero_chip_searching, R.string.step2_title);
            return;
        }

        selected = devices.get(0);
        String name = UsbAdb.displayName(selected.device);
        boolean granted = usbManager.hasPermission(selected.device);
        if (granted) {
            usbStatus.setText(getString(R.string.usb_ready_detail, name));
            applyHeroStyle(UsbHeroView.State.READY, R.color.status_connected,
                    R.string.hero_chip_connected, R.string.hero_title_ready);
        } else {
            usbStatus.setText(getString(R.string.usb_found_detail, name));
            applyHeroStyle(UsbHeroView.State.FOUND, R.color.status_warning,
                    R.string.hero_chip_permission, R.string.hero_title_found);
        }
    }

    private void requestPermission() {
        if (usbManager == null || selected == null) {
            Toast.makeText(this, R.string.no_device, Toast.LENGTH_SHORT).show();
            return;
        }
        UsbDevice device = selected.device;
        if (usbManager.hasPermission(device)) {
            refreshDevice();
            return;
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags |= PendingIntent.FLAG_MUTABLE;
        }
        Intent intent = new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName());
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 0, intent, flags);
        usbManager.requestPermission(device, pendingIntent);
        showStatus(R.string.usb_permission_waiting);
    }

    private void startMirror() {
        if (selected == null) {
            refreshDevice();
            if (selected == null) {
                Toast.makeText(this, R.string.no_device, Toast.LENGTH_LONG).show();
                return;
            }
        }
        if (usbManager == null || !usbManager.hasPermission(selected.device)) {
            pendingStart = true;
            pendingDevice = selected.device;
            requestPermission();
            return;
        }
        launchMirror(selected.device);
    }

    private void launchMirror(UsbDevice device) {
        if (device == null) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE);
        String[] resValues = getResources().getStringArray(R.array.resolution_values);
        String[] bitValues = getResources().getStringArray(R.array.bitrate_values);
        int resIndex = Math.max(0, Math.min(resValues.length - 1, prefs.getInt(PREF_RESOLUTION, 3)));
        int bitIndex = Math.max(0, Math.min(bitValues.length - 1, prefs.getInt(PREF_BITRATE, 0)));
        int resolution = Integer.parseInt(resValues[resIndex]);
        int bitrate = Integer.parseInt(bitValues[bitIndex]);
        boolean stayAwake = prefs.getBoolean(PREF_STAY_AWAKE, true);
        boolean audio = prefs.getBoolean(PREF_AUDIO, true);

        Intent intent = new Intent(this, MirrorActivity.class);
        intent.putExtra(MirrorActivity.EXTRA_DEVICE, device);
        intent.putExtra(MirrorActivity.EXTRA_MAX_SIZE, resolution);
        intent.putExtra(MirrorActivity.EXTRA_BITRATE, bitrate);
        intent.putExtra(MirrorActivity.EXTRA_STAY_AWAKE, stayAwake);
        intent.putExtra(MirrorActivity.EXTRA_AUDIO, audio);
        intent.putExtra(MirrorActivity.EXTRA_GAMEPAD_MODE, "auto");
        startActivity(intent);
    }

    private void showDiagnostics() {
        if (usbManager == null || isFinishing() || isDestroyed()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            any = true;
            sb.append(UsbAdb.describe(device));
            sb.append(getString(R.string.diag_app_permission,
                    getString(usbManager.hasPermission(device) ? R.string.yes : R.string.no)));
            sb.append("\n\n");
        }
        if (!any) {
            sb.append(getString(R.string.diag_no_usb));
        }
        float density = getResources().getDisplayMetrics().density;
        int padH = Math.round(24 * density);
        int padV = Math.round(16 * density);
        TextView text = new TextView(this);
        text.setText(sb.toString());
        text.setTextSize(12);
        text.setTypeface(Typeface.MONOSPACE);
        text.setPadding(padH, padV, padH, padV);
        text.setMovementMethod(new ScrollingMovementMethod());
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.diagnostics_title)
                .setView(text)
                .setPositiveButton(R.string.close, null)
                .show();
    }

    private boolean isAttached(UsbDevice device) {
        if (usbManager == null) {
            return false;
        }
        for (UsbDevice candidate : usbManager.getDeviceList().values()) {
            if (candidate.getDeviceName().equals(device.getDeviceName())) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private UsbDevice getUsbDevice(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }
}
