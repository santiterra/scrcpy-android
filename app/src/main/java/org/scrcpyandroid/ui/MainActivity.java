package org.scrcpyandroid.ui;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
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
import android.text.TextUtils;
import android.text.method.ScrollingMovementMethod;
import android.view.InputDevice;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.scrcpyandroid.R;
import org.scrcpyandroid.ScrcpyApp;
import org.scrcpyandroid.adb.AdbCrypto;
import org.scrcpyandroid.adb.AdbKeys;
import org.scrcpyandroid.adb.ConnectionTarget;
import org.scrcpyandroid.adb.UsbAdb;
import org.scrcpyandroid.adb.pairing.AdbPairingClient;
import org.scrcpyandroid.scrcpy.GamepadController;
import org.scrcpyandroid.wifi.DiscoveredService;
import org.scrcpyandroid.wifi.SavedSender;
import org.scrcpyandroid.wifi.SavedSendersStore;
import org.scrcpyandroid.wifi.SubnetScanner;
import org.scrcpyandroid.wifi.UsbToWifiBridge;
import org.scrcpyandroid.wifi.WifiConnector;
import org.scrcpyandroid.wifi.WifiDiscoveryManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity {

    private static final String ACTION_USB_PERMISSION = "org.scrcpyandroid.USB_PERMISSION";
    static final String PREF_RESOLUTION = "resolution";
    static final String PREF_BITRATE = "bitrate";
    static final String PREF_STAY_AWAKE = "stay_awake";
    static final String PREF_AUDIO = "audio";
    static final String PREF_VIDEO_CODEC = "video_codec";
    static final String PREF_AUDIO_CODEC = "audio_codec";
    static final String PREF_MAX_FPS = "max_fps";
    static final String PREF_VIRTUAL_DISPLAY = "virtual_display";
    public static final String PREF_GAMEPAD_MODE = "gamepad_mode";
    public static final String PREF_GAMEPAD_DEADZONE = "gamepad_deadzone";
    public static final String PREF_GAMEPAD_RUMBLE = "gamepad_rumble";
    public static final String PREF_TURN_SCREEN_OFF = "turn_screen_off";
    public static final String PREF_POWER_OFF_ON_CLOSE = "power_off_on_close";
    public static final String PREF_CLIPBOARD_SYNC = "clipboard_sync";

    private UsbManager usbManager;
    private InputManager inputManager;
    private UsbAdb.DeviceInfo selected;
    private String selectedUsbDeviceName;
    @Nullable
    private Runnable activeQrPairingCheck;
    private boolean pendingStart;
    private UsbDevice pendingDevice;
    private boolean usbBridgeBusy;
    private final AtomicBoolean pairingProbeRunning = new AtomicBoolean(false);
    @Nullable
    private android.net.ConnectivityManager.NetworkCallback networkCallback;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private MaterialButtonToggleGroup modeToggle;
    private MaterialCardView heroCard;
    private View heroChip;
    private View usbStatusDot;
    private TextView heroChipText;
    private TextView heroTitle;
    private TextView usbStatus;
    private UsbHeroView usbHero;
    private WifiHeroView wifiHero;
    private View diagnosticsButton;
    private MaterialButton wifiOptionsButton;
    private MaterialButton switchWifiButton;
    private View wifiSenderPill;
    private TextView wifiSenderPillText;
    private MaterialButton quickBitrateButton;
    private final View[] padDots = new View[4];
    private MaterialButton startButton;
    private ColorStateList defaultStartBgTint;
    private ColorStateList defaultStartTextColors;
    private TextView statusText;
    private View summaryUsbGroup;
    private View summaryWifiGroup;
    private View summaryWifiSenderRow;
    private TextView summaryCable;
    private TextView summaryAuth;
    private TextView summaryWifiSender;
    private TextView summaryWifiPairing;
    private View summaryWifiQuickReconnectRow;
    private TextView summaryWifiQuickReconnect;
    private TextView summaryPads;
    private TextView summaryBitrate;
    private final View[] stepBars = new View[3];
    private final TextView[] stepLabels = new TextView[3];

    private SavedSendersStore savedSendersStore;
    private WifiDiscoveryManager wifiDiscoveryManager;
    private boolean wifiMode;
    private boolean activityStarted;
    private boolean discoveryRunning;
    private boolean wifiConnecting;
    private int wifiErrorMessageRes;
    private AtomicBoolean wifiConnectCancel;

    private List<DiscoveredService> connectServices = Collections.emptyList();
    private List<DiscoveredService> pairingServices = Collections.emptyList();
    private List<SavedSender> savedSenders = Collections.emptyList();
    @Nullable
    private SavedSender selectedSavedSender;
    @Nullable
    private DiscoveredService selectedConnectService;
    @Nullable
    private String selectedManualHost;
    private int selectedManualPort;

    @Nullable
    private AlertDialog activeDialog;
    @Nullable
    private BottomSheetDialog activeSenderSheet;
    @Nullable
    private Runnable refreshSheetCallback;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                UsbDevice device = getUsbDevice(intent);
                if (granted) {
                    refreshDevice();
                    if (!wifiMode && pendingStart && (device == null || isAttached(device))) {
                        pendingStart = false;
                        launchMirror(device != null ? device : pendingDevice);
                    }
                } else {
                    pendingStart = false;
                    if (!wifiMode) {
                        Toast.makeText(MainActivity.this, R.string.usb_permission_denied,
                                Toast.LENGTH_LONG).show();
                        showStatus(R.string.usb_permission_denied);
                    }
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

    private static final long PAIRING_PROBE_INTERVAL_MS = 3000L;
    private boolean suppressAutoSelectSaved;
    private final Runnable pairingProbeRunnable = new Runnable() {
        @Override
        public void run() {
            if (!wifiMode || !activityStarted || pairingServices.isEmpty()) {
                return;
            }
            if (!pairingProbeRunning.compareAndSet(false, true)) {
                return;
            }
            final List<DiscoveredService> pairingSnap = new ArrayList<>(pairingServices);
            Thread probeThread = new Thread(() -> {
                Set<String> deadAddresses = new java.util.HashSet<>();
                for (DiscoveredService svc : pairingSnap) {
                    if (!WifiConnector.probeTcpPort(svc.host, svc.port, 800)) {
                        deadAddresses.add(svc.address());
                    }
                }
                runOnUiThread(() -> {
                    pairingProbeRunning.set(false);
                    if (!wifiMode || !activityStarted || isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (!deadAddresses.isEmpty()) {
                        List<DiscoveredService> updated = new ArrayList<>();
                        for (DiscoveredService svc : pairingServices) {
                            if (!deadAddresses.contains(svc.address())) {
                                updated.add(svc);
                            }
                        }
                        pairingServices = updated;
                        refreshWifiUi();
                        if (refreshSheetCallback != null) {
                            refreshSheetCallback.run();
                        }
                    }
                    if (!pairingServices.isEmpty()) {
                        handler.removeCallbacks(this);
                        handler.postDelayed(this, PAIRING_PROBE_INTERVAL_MS);
                    }
                });
            }, "scrcpy-pairing-probe");
            probeThread.setDaemon(true);
            probeThread.start();
        }
    };

    private final WifiDiscoveryManager.Listener wifiDiscoveryListener = new WifiDiscoveryManager.Listener() {
        @Override
        public void onServicesChanged(
                @NonNull List<DiscoveredService> connect,
                @NonNull List<DiscoveredService> pairing) {
            if (!discoveryRunning || !activityStarted || isFinishing() || isDestroyed()) {
                return;
            }
            connectServices = new ArrayList<>(connect);
            pairingServices = new ArrayList<>(pairing);
            if (!connectServices.isEmpty()) {
                suppressAutoSelectSaved = false;
            }
            handler.removeCallbacks(pairingProbeRunnable);
            if (wifiMode && activityStarted && !pairingServices.isEmpty()) {
                handler.postDelayed(pairingProbeRunnable, PAIRING_PROBE_INTERVAL_MS);
            }
            if (wifiMode) {
                if (wifiErrorMessageRes != 0 && !connectServices.isEmpty()) {
                    wifiErrorMessageRes = 0;
                }
                refreshWifiUi();
                if (refreshSheetCallback != null) {
                    refreshSheetCallback.run();
                }
                if (activeQrPairingCheck != null) {
                    activeQrPairingCheck.run();
                }
            }
        }

        @Override
        public void onDiscoveryError(@NonNull String serviceType, int errorCode) {
            // Non-fatal; manual IP and saved targets remain usable.
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);

        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        savedSendersStore = new SavedSendersStore(this);
        wifiDiscoveryManager = new WifiDiscoveryManager(this);

        if (savedInstanceState != null) {
            String savedSenderId = savedInstanceState.getString("selected_saved_sender_id");
            if (savedSenderId != null && !savedSenderId.isEmpty()) {
                selectedSavedSender = savedSendersStore.findById(savedSenderId);
            }
            selectedManualHost = savedInstanceState.getString("selected_manual_host");
            selectedManualPort = savedInstanceState.getInt("selected_manual_port", 0);
            wifiErrorMessageRes = savedInstanceState.getInt("wifi_error_message_res", 0);
        }

        modeToggle = findViewById(R.id.mode_toggle);
        heroCard = findViewById(R.id.hero_card);
        heroChip = findViewById(R.id.hero_chip);
        usbStatusDot = findViewById(R.id.usb_status_dot);
        heroChipText = findViewById(R.id.hero_chip_text);
        heroTitle = findViewById(R.id.hero_title);
        usbStatus = findViewById(R.id.usb_status);
        usbHero = findViewById(R.id.usb_hero);
        wifiHero = findViewById(R.id.wifi_hero);
        diagnosticsButton = findViewById(R.id.button_diagnostics);
        wifiOptionsButton = findViewById(R.id.button_wifi_options);
        switchWifiButton = findViewById(R.id.button_switch_wifi);
        wifiSenderPill = findViewById(R.id.wifi_sender_pill);
        wifiSenderPillText = findViewById(R.id.wifi_sender_pill_text);
        quickBitrateButton = findViewById(R.id.button_quick_bitrate);
        padDots[0] = findViewById(R.id.pad_dot_1);
        padDots[1] = findViewById(R.id.pad_dot_2);
        padDots[2] = findViewById(R.id.pad_dot_3);
        padDots[3] = findViewById(R.id.pad_dot_4);
        startButton = findViewById(R.id.button_start);
        defaultStartBgTint = startButton.getBackgroundTintList();
        defaultStartTextColors = startButton.getTextColors();
        statusText = findViewById(R.id.status_text);
        summaryUsbGroup = findViewById(R.id.summary_usb_group);
        summaryWifiGroup = findViewById(R.id.summary_wifi_group);
        summaryWifiSenderRow = findViewById(R.id.summary_wifi_sender_row);
        summaryCable = findViewById(R.id.summary_cable);
        summaryAuth = findViewById(R.id.summary_auth);
        summaryWifiSender = findViewById(R.id.summary_wifi_sender);
        summaryWifiPairing = findViewById(R.id.summary_wifi_pairing);
        summaryWifiQuickReconnectRow = findViewById(R.id.summary_wifi_quick_reconnect_row);
        summaryWifiQuickReconnect = findViewById(R.id.summary_wifi_quick_reconnect);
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
        diagnosticsButton.setOnClickListener(v -> showDiagnostics());
        switchWifiButton.setOnClickListener(v -> confirmSwitchToWifi());
        wifiOptionsButton.setOnClickListener(v -> toggleQuickReconnect());
        wifiSenderPill.setOnClickListener(v -> showWifiSenderSheet());
        if (summaryWifiSenderRow != null) {
            summaryWifiSenderRow.setOnClickListener(v -> showWifiSenderSheet());
        }
        if (summaryWifiQuickReconnectRow != null) {
            summaryWifiQuickReconnectRow.setOnClickListener(v -> toggleQuickReconnect());
        }

        quickBitrateButton.setOnClickListener(v -> cycleBitrate());
        refreshQuickReconnectButton();
        findViewById(R.id.button_quick_gamepads).setOnClickListener(v -> {
            Intent intent = new Intent(this, SettingsActivity.class);
            intent.putExtra(SettingsActivity.EXTRA_SCROLL_TO_GAMEPADS, true);
            startActivity(intent);
        });
        startButton.setOnClickListener(v -> {
            if (wifiMode) {
                onWifiPrimaryAction();
            } else {
                startMirror();
            }
        });

        boolean initialWifiMode = SavedSendersStore.MODE_WIFI.equals(
                SavedSendersStore.getConnectionMode(this));
        modeToggle.check(initialWifiMode ? R.id.button_mode_wifi : R.id.button_mode_usb);
        setConnectionMode(initialWifiMode, false);
        modeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            boolean toWifi = checkedId == R.id.button_mode_wifi;
            if (toWifi != wifiMode) {
                setConnectionMode(toWifi, true);
            }
        });

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        ContextCompat.registerReceiver(this, usbReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("selected_saved_sender_id",
                selectedSavedSender != null ? selectedSavedSender.id : null);
        outState.putString("selected_manual_host", selectedManualHost);
        outState.putInt("selected_manual_port", selectedManualPort);
        outState.putInt("wifi_error_message_res", wifiErrorMessageRes);
    }

    @Override
    protected void onStart() {
        super.onStart();
        activityStarted = true;
        if (inputManager != null) {
            inputManager.registerInputDeviceListener(gamepadListener, handler);
        }
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                networkCallback = new android.net.ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(@NonNull android.net.Network network) {
                        postWifiRefresh();
                    }

                    @Override
                    public void onLost(@NonNull android.net.Network network) {
                        postWifiRefresh();
                    }

                    @Override
                    public void onLinkPropertiesChanged(@NonNull android.net.Network network, @NonNull android.net.LinkProperties linkProperties) {
                        postWifiRefresh();
                    }

                    private void postWifiRefresh() {
                        runOnUiThread(() -> {
                            if (wifiMode && activityStarted && !isFinishing() && !isDestroyed()) {
                                refreshWifiUi();
                            }
                        });
                    }
                };
                android.net.NetworkRequest request = new android.net.NetworkRequest.Builder()
                        .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        .addTransportType(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                        .build();
                cm.registerNetworkCallback(request, networkCallback);
            }
        } catch (Exception ignored) {
        }
        if (wifiMode) {
            startWifiDiscoveryIfNeeded();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wifiMode) {
            if (activityStarted) {
                startWifiDiscoveryIfNeeded();
            }
            refreshWifiUi();
        } else {
            refreshDevice();
        }
        refreshQuickBitrate();
        refreshQuickReconnectButton();
        refreshGamepadIndicators();
    }

    @Override
    protected void onStop() {
        activityStarted = false;
        super.onStop();
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(gamepadListener);
        }
        if (networkCallback != null) {
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    cm.unregisterNetworkCallback(networkCallback);
                }
            } catch (IllegalArgumentException ignored) {
            }
            networkCallback = null;
        }
        cancelPendingWifiConnect();
        stopWifiDiscovery();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        cancelPendingWifiConnect();
        stopWifiDiscovery();
        dismissActiveDialogs();
        try {
            unregisterReceiver(usbReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onDestroy();
    }

    private void setConnectionMode(boolean toWifi, boolean persist) {
        wifiMode = toWifi;
        if (persist) {
            SavedSendersStore.setConnectionMode(this,
                    toWifi ? SavedSendersStore.MODE_WIFI : SavedSendersStore.MODE_USB);
        }

        clearStatus();
        wifiErrorMessageRes = 0;

        if (toWifi) {
            pendingStart = false;
            pendingDevice = null;

            usbHero.setVisibility(View.GONE);
            diagnosticsButton.setVisibility(View.GONE);
            switchWifiButton.setVisibility(View.GONE);
            wifiOptionsButton.setVisibility(View.VISIBLE);
            if (summaryUsbGroup != null) {
                summaryUsbGroup.setVisibility(View.GONE);
            }

            wifiHero.setVisibility(View.VISIBLE);
            wifiSenderPill.setVisibility(View.VISIBLE);
            if (summaryWifiGroup != null) {
                summaryWifiGroup.setVisibility(View.VISIBLE);
            }

            setStepLabels(R.string.step_wifi_1, R.string.step_wifi_2, R.string.step_wifi_3);
            if (activityStarted) {
                startWifiDiscoveryIfNeeded();
            }
            refreshWifiUi();
        } else {
            cancelPendingWifiConnect();
            stopWifiDiscovery();

            wifiHero.setVisibility(View.GONE);
            wifiOptionsButton.setVisibility(View.GONE);
            wifiSenderPill.setVisibility(View.GONE);
            diagnosticsButton.setVisibility(View.VISIBLE);
            if (summaryWifiGroup != null) {
                summaryWifiGroup.setVisibility(View.GONE);
            }

            usbHero.setVisibility(View.VISIBLE);
            if (summaryUsbGroup != null) {
                summaryUsbGroup.setVisibility(View.VISIBLE);
            }

            setStepLabels(R.string.step_idle, R.string.step_found, R.string.step_ready);
            refreshDevice();
        }
    }

    private void setStepLabels(int step1Res, int step2Res, int step3Res) {
        if (stepLabels[0] != null) {
            stepLabels[0].setText(step1Res);
        }
        if (stepLabels[1] != null) {
            stepLabels[1].setText(step2Res);
        }
        if (stepLabels[2] != null) {
            stepLabels[2].setText(step3Res);
        }
    }

    private void startWifiDiscoveryIfNeeded() {
        if (discoveryRunning || wifiDiscoveryManager == null) {
            return;
        }
        discoveryRunning = true;
        wifiDiscoveryManager.startDiscovery(wifiDiscoveryListener);
    }

    private void stopWifiDiscovery() {
        discoveryRunning = false;
        handler.removeCallbacks(pairingProbeRunnable);
        if (wifiDiscoveryManager != null) {
            wifiDiscoveryManager.stopDiscovery();
        }
        connectServices = Collections.emptyList();
        pairingServices = Collections.emptyList();
        selectedConnectService = null;
    }

    private void cancelPendingWifiConnect() {
        if (wifiConnectCancel != null) {
            wifiConnectCancel.set(true);
            wifiConnectCancel = null;
        }
        wifiConnecting = false;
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
        View quickGamepadsButton = findViewById(R.id.button_quick_gamepads);
        if (quickGamepadsButton != null) {
            quickGamepadsButton.setContentDescription(
                    getString(R.string.summary_gamepads) + ": " + getString(R.string.summary_pads_count, count));
        }
    }

    private void showStatus(int resId) {
        statusText.setText(resId);
        statusText.setVisibility(View.VISIBLE);
    }

    private void showStatusText(@NonNull String text) {
        statusText.setText(text);
        statusText.setVisibility(View.VISIBLE);
    }

    private void clearStatus() {
        statusText.setText("");
        statusText.setVisibility(View.GONE);
    }

    private int applyChromeStyle(int colorRes, int chipTextRes, int titleRes,
            boolean emphasizedStroke, int activeStep) {
        int accent = ContextCompat.getColor(this, colorRes);
        int chipBg = (accent & 0x00FFFFFF) | 0x20000000;
        ViewCompat.setBackgroundTintList(usbStatusDot, ColorStateList.valueOf(accent));
        ViewCompat.setBackgroundTintList(heroChip, ColorStateList.valueOf(chipBg));
        heroChipText.setTextColor(accent);
        heroChipText.setText(chipTextRes);
        heroTitle.setText(titleRes);
        heroCard.setStrokeColor((accent & 0x00FFFFFF) | (emphasizedStroke ? 0x66000000 : 0x33000000));

        int muted = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF757575);
        int barOff = ContextCompat.getColor(this, R.color.hero_cable_idle);
        for (int i = 0; i < stepBars.length; i++) {
            if (stepBars[i] != null) {
                ViewCompat.setBackgroundTintList(stepBars[i],
                        ColorStateList.valueOf(activeStep >= 0 && i <= activeStep ? accent : barOff));
            }
            if (stepLabels[i] != null) {
                boolean isCurrent = activeStep >= 0 && i == activeStep;
                stepLabels[i].setTextColor(isCurrent ? accent : muted);
                stepLabels[i].setTypeface(null, isCurrent ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
        return accent;
    }

    private void applyStartButtonTone(boolean warningTone) {
        if (startButton == null) {
            return;
        }
        if (!startButton.isEnabled()) {
            int muted = ContextCompat.getColor(this, R.color.status_disconnected);
            int disabledBg = (muted & 0x00FFFFFF) | 0x26000000;
            startButton.setBackgroundTintList(ColorStateList.valueOf(disabledBg));
            startButton.setTextColor(muted);
        } else if (warningTone) {
            startButton.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.status_warning)));
            startButton.setTextColor(ContextCompat.getColor(this, R.color.on_brand));
        } else {
            startButton.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.brand)));
            startButton.setTextColor(ContextCompat.getColor(this, R.color.on_brand));
        }
    }

    private void applyHeroStyle(UsbHeroView.State state, int colorRes, int chipTextRes, int titleRes) {
        usbHero.setState(state);
        int activeStep = state == UsbHeroView.State.READY ? 2
                : (state == UsbHeroView.State.FOUND ? 1 : 0);
        applyChromeStyle(colorRes, chipTextRes, titleRes, state != UsbHeroView.State.IDLE, activeStep);

        if (state == UsbHeroView.State.IDLE) {
            startButton.setEnabled(false);
            startButton.setText(R.string.start_mirror);
        } else if (state == UsbHeroView.State.FOUND) {
            startButton.setEnabled(!usbBridgeBusy);
            startButton.setText(R.string.button_permission);
        } else {
            startButton.setEnabled(!usbBridgeBusy);
            startButton.setText(R.string.start_mirror);
        }
        applyStartButtonTone(false);

        if (summaryCable != null) {
            summaryCable.setText(state == UsbHeroView.State.IDLE
                    ? R.string.summary_not_detected : R.string.summary_connected);
        }
        if (summaryAuth != null) {
            summaryAuth.setText(state == UsbHeroView.State.READY
                    ? R.string.summary_granted : R.string.summary_pending);
        }
    }

    private void refreshDevice() {
        if (usbManager == null) {
            selected = null;
            usbStatus.setOnClickListener(null);
            usbStatus.setClickable(false);
            if (!wifiMode) {
                clearStatus();
                usbStatus.setText(R.string.usb_unavailable);
                applyHeroStyle(UsbHeroView.State.IDLE, R.color.status_disconnected,
                        R.string.hero_chip_searching, R.string.step2_title);
                switchWifiButton.setVisibility(View.GONE);
                switchWifiButton.setEnabled(!usbBridgeBusy);
            }
            return;
        }
        List<UsbAdb.DeviceInfo> devices = UsbAdb.findAdbDevices(usbManager);
        if (devices.isEmpty()) {
            selected = null;
            usbStatus.setOnClickListener(null);
            usbStatus.setClickable(false);
            if (!wifiMode) {
                clearStatus();
                usbStatus.setText(R.string.usb_not_found);
                applyHeroStyle(UsbHeroView.State.IDLE, R.color.status_disconnected,
                        R.string.hero_chip_searching, R.string.step2_title);
                switchWifiButton.setVisibility(View.GONE);
                switchWifiButton.setEnabled(!usbBridgeBusy);
            }
            return;
        }

        UsbAdb.DeviceInfo picked = devices.get(0);
        if (selectedUsbDeviceName != null) {
            for (UsbAdb.DeviceInfo info : devices) {
                if (selectedUsbDeviceName.equals(info.device.getDeviceName())) {
                    picked = info;
                    break;
                }
            }
        }
        selected = picked;
        selectedUsbDeviceName = selected.device.getDeviceName();
        if (wifiMode) {
            return;
        }

        clearStatus();
        String name = UsbAdb.displayName(selected.device);
        boolean granted = usbManager.hasPermission(selected.device);
        if (devices.size() > 1) {
            usbStatus.setText(getString(R.string.usb_picker_count, name, devices.size()));
            usbStatus.setClickable(true);
            usbStatus.setOnClickListener(v -> showUsbPickerDialog(devices));
        } else {
            usbStatus.setText(getString(granted ? R.string.usb_ready_detail : R.string.usb_found_detail, name));
            usbStatus.setClickable(true);
            usbStatus.setOnClickListener(v -> showEditUsbProfileDialog(selected.device));
        }
        if (granted) {
            applyHeroStyle(UsbHeroView.State.READY, R.color.status_connected,
                    R.string.hero_chip_connected, R.string.hero_title_ready);
            switchWifiButton.setVisibility(View.VISIBLE);
            switchWifiButton.setEnabled(!usbBridgeBusy);
        } else {
            applyHeroStyle(UsbHeroView.State.FOUND, R.color.status_warning,
                    R.string.hero_chip_permission, R.string.hero_title_found);
            switchWifiButton.setVisibility(View.GONE);
            switchWifiButton.setEnabled(!usbBridgeBusy);
        }
    }

    private void showUsbPickerDialog(@NonNull List<UsbAdb.DeviceInfo> devices) {
        if (isFinishing() || isDestroyed() || devices.isEmpty()) {
            return;
        }
        dismissActiveDialogs();
        String[] labels = new String[devices.size()];
        int checked = 0;
        for (int i = 0; i < devices.size(); i++) {
            UsbDevice d = devices.get(i).device;
            labels[i] = UsbAdb.displayName(d) + " (" + String.format(java.util.Locale.US, "%04x:%04x", d.getVendorId(), d.getProductId()) + ")";
            if (selected != null && d.getDeviceName().equals(selected.device.getDeviceName())) {
                checked = i;
            }
        }
        final int[] chosen = {checked};
        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.usb_picker_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> chosen[0] = which)
                .setPositiveButton(R.string.close, (dialog, which) -> {
                    if (chosen[0] >= 0 && chosen[0] < devices.size()) {
                        selectedUsbDeviceName = devices.get(chosen[0]).device.getDeviceName();
                        refreshDevice();
                    }
                })
                .setNeutralButton(R.string.sender_edit, (dialog, which) -> {
                    if (chosen[0] >= 0 && chosen[0] < devices.size()) {
                        UsbDevice d = devices.get(chosen[0]).device;
                        selectedUsbDeviceName = d.getDeviceName();
                        refreshDevice();
                        showEditUsbProfileDialog(d);
                    }
                })
                .show();
    }

    private static String usbProfileKey(@NonNull UsbDevice device) {
        return String.format(java.util.Locale.US, "%04x:%04x:%s",
                device.getVendorId(), device.getProductId(), UsbAdb.displayName(device));
    }

    private void showEditUsbProfileDialog(@NonNull UsbDevice device) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialogs();
        String key = usbProfileKey(device);
        int curRes = org.scrcpyandroid.adb.UsbSenderProfilesStore.getResolutionIndex(this, key);
        int curBit = org.scrcpyandroid.adb.UsbSenderProfilesStore.getBitrateIndex(this, key);
        Boolean curAudio = org.scrcpyandroid.adb.UsbSenderProfilesStore.getAudioEnabled(this, key);

        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * density);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        android.widget.Spinner resSpinner = createProfileSpinner(container, R.string.resolution, R.array.resolution_labels, curRes);
        android.widget.Spinner bitSpinner = createProfileSpinner(container, R.string.bitrate, R.array.bitrate_labels, curBit);
        android.widget.Spinner audioSpinner = createAudioProfileSpinner(container, curAudio);

        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.sender_edit_title) + " · " + UsbAdb.displayName(device))
                .setView(container)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    int newRes = resSpinner.getSelectedItemPosition() - 1;
                    int newBit = bitSpinner.getSelectedItemPosition() - 1;
                    Boolean newAudio = audioSpinner.getSelectedItemPosition() == 0 ? null
                            : (audioSpinner.getSelectedItemPosition() == 1);
                    org.scrcpyandroid.adb.UsbSenderProfilesStore.saveProfile(
                            this, key, newRes, newBit, newAudio, null);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private android.widget.Spinner createProfileSpinner(LinearLayout parent, int titleRes, int labelsArrayRes, int currentIdx) {
        TextView label = new TextView(this);
        label.setText(titleRes);
        parent.addView(label);

        String[] raw = getResources().getStringArray(labelsArrayRes);
        String[] items = new String[raw.length + 1];
        items[0] = getString(R.string.sender_profile_global);
        System.arraycopy(raw, 0, items, 1, raw.length);

        android.widget.Spinner spinner = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, Math.min(items.length - 1, currentIdx + 1)));
        parent.addView(spinner);
        return spinner;
    }

    private android.widget.Spinner createAudioProfileSpinner(LinearLayout parent, @Nullable Boolean currentAudio) {
        TextView label = new TextView(this);
        label.setText(R.string.stream_audio);
        parent.addView(label);

        String[] items = new String[]{
                getString(R.string.sender_profile_global),
                getString(R.string.yes),
                getString(R.string.no)
        };
        android.widget.Spinner spinner = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(currentAudio == null ? 0 : (currentAudio ? 1 : 2));
        parent.addView(spinner);
        return spinner;
    }

    // -------------------------------------------------------------------------
    // USB -> Wi-Fi handoff
    // -------------------------------------------------------------------------

    private void confirmSwitchToWifi() {
        if (isFinishing() || isDestroyed() || selected == null || usbManager == null
                || !usbManager.hasPermission(selected.device)) {
            return;
        }
        dismissActiveDialogs();
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.switch_wifi_dialog_title)
                .setMessage(R.string.switch_wifi_dialog_msg)
                .setPositiveButton(R.string.switch_wifi_confirm, (d, w) -> performSwitchToWifi())
                .setNegativeButton(R.string.cancel, null)
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
            }
        });
        dialog.show();
    }

    private void performSwitchToWifi() {
        if (usbBridgeBusy || selected == null || usbManager == null || !usbManager.hasPermission(selected.device)) {
            return;
        }
        usbBridgeBusy = true;
        switchWifiButton.setEnabled(false);
        if (startButton != null) {
            startButton.setEnabled(false);
        }
        showStatus(R.string.switch_wifi_working);

        UsbToWifiBridge.enableWifiTcpip(this, usbManager, selected.device,
                new UsbToWifiBridge.Callback() {
                    @Override
                    public void onSuccess(@NonNull String senderIp, int port, @NonNull String deviceName) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        usbBridgeBusy = false;
                        switchWifiButton.setEnabled(true);
                        if (startButton != null) {
                            startButton.setEnabled(!usbBridgeBusy);
                        }
                        long now = System.currentTimeMillis();
                        String id = "tcp:" + senderIp;
                        SavedSender existing = savedSendersStore.findById(id);
                        SavedSender sender = existing != null
                                ? existing.withUpdatedConnection(deviceName, null, senderIp, port, 0,
                                        SavedSender.Mode.TCP_5555, now)
                                : new SavedSender(id, deviceName, null, senderIp, port, 0,
                                        SavedSender.Mode.TCP_5555, now);
                        savedSenders = savedSendersStore.upsert(sender);
                        selectedSavedSender = sender;
                        selectedConnectService = null;
                        selectedManualHost = null;
                        selectedManualPort = 0;
                        wifiErrorMessageRes = 0;

                        if (modeToggle.getCheckedButtonId() != R.id.button_mode_wifi) {
                            modeToggle.check(R.id.button_mode_wifi);
                        } else {
                            setConnectionMode(true, true);
                        }
                        showStatusText(getString(R.string.switch_wifi_ready, senderIp + ":" + port));
                    }

                    @Override
                    public void onError(@NonNull String reason) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        usbBridgeBusy = false;
                        switchWifiButton.setEnabled(true);
                        if (startButton != null) {
                            startButton.setEnabled(!usbBridgeBusy);
                        }
                        if ("Interrupted".equals(reason)) {
                            showStatus(R.string.switch_wifi_interrupted);
                        } else if (reason.contains("IPv4")) {
                            showStatus(R.string.switch_wifi_no_ip);
                        } else if (!reason.trim().isEmpty()) {
                            showStatusText(reason);
                        } else {
                            showStatus(R.string.err_wifi_connect_failed);
                        }
                        if (!wifiMode) {
                            refreshDevice();
                        }
                    }
                });
    }

    // -------------------------------------------------------------------------
    // Wi-Fi state machine & UI
    // -------------------------------------------------------------------------

    private void reconcileWifiSelection() {
        savedSenders = savedSendersStore.loadAll();

        if (selectedSavedSender != null) {
            SavedSender refreshed = findSavedSenderById(selectedSavedSender.id, savedSenders);
            selectedSavedSender = refreshed;
        }

        if (selectedConnectService != null) {
            DiscoveredService liveMatch = null;
            for (DiscoveredService svc : connectServices) {
                if (svc.serviceName.equals(selectedConnectService.serviceName)
                        && svc.host.equals(selectedConnectService.host)
                        && svc.port == selectedConnectService.port) {
                    liveMatch = svc;
                    break;
                }
            }
            selectedConnectService = liveMatch;
        }

        if (selectedSavedSender != null && selectedConnectService == null && selectedManualHost == null) {
            selectedConnectService = findMatchingConnectService(selectedSavedSender, connectServices);
        }

        if (selectedConnectService != null && selectedSavedSender == null) {
            selectedSavedSender = findMatchingSavedSender(selectedConnectService, savedSenders);
        }

        if (selectedSavedSender == null && selectedConnectService == null && selectedManualHost == null) {
            for (SavedSender saved : savedSenders) {
                DiscoveredService match = findMatchingConnectService(saved, connectServices);
                if (match != null) {
                    selectedSavedSender = saved;
                    selectedConnectService = match;
                    return;
                }
            }
            if (!connectServices.isEmpty()) {
                selectedConnectService = connectServices.get(0);
                selectedSavedSender = findMatchingSavedSender(selectedConnectService, savedSenders);
                return;
            }
            if (!suppressAutoSelectSaved) {
                selectedSavedSender = savedSendersStore.getMostRecent();
            }
        }
    }

    private void refreshWifiUi() {
        if (!wifiMode) {
            return;
        }
        reconcileWifiSelection();

        String pillLabel = getCurrentTargetLabel();
        if (pillLabel == null) {
            wifiSenderPillText.setText(R.string.wifi_sender_none);
            wifiSenderPill.setContentDescription(getString(
                    R.string.wifi_sender_picker_cd, getString(R.string.wifi_sender_none)));
        } else {
            wifiSenderPillText.setText(pillLabel);
            wifiSenderPill.setContentDescription(getString(R.string.wifi_sender_picker_cd, pillLabel));
        }

        if (summaryWifiSender != null) {
            summaryWifiSender.setText(pillLabel != null ? pillLabel : getString(R.string.wifi_sender_none));
        }
        if (summaryWifiQuickReconnect != null) {
            boolean quick = SavedSendersStore.isQuickReconnectEnabled(this);
            summaryWifiQuickReconnect.setText(quick ? R.string.summary_on : R.string.summary_off);
        }
        if (summaryWifiPairing != null) {
            boolean paired = selectedConnectService != null
                    || selectedSavedSender != null
                    || (selectedManualHost != null && selectedManualPort > 0);
            summaryWifiPairing.setText(paired ? R.string.summary_paired : R.string.summary_unpaired);
        }

        SubnetScanner.WifiNetworkInfo netInfo = SubnetScanner.WifiNetworkInfo.getLocalWifiIpv4(this);
        if (netInfo == null) {
            wifiHero.setState(WifiHeroView.State.ERROR);
            applyChromeStyle(R.color.status_error, R.string.wifi_chip_offline,
                    R.string.wifi_title_offline, true, -1);
            usbStatus.setText(R.string.wifi_status_offline);
            startButton.setEnabled(false);
            startButton.setText(R.string.wifi_connect);
            applyStartButtonTone(false);
            return;
        }

        if (wifiConnecting) {
            wifiHero.setState(WifiHeroView.State.CONNECTING);
            applyChromeStyle(R.color.status_connecting, R.string.wifi_chip_connecting,
                    R.string.wifi_title_connecting, true, 2);
            String label = pillLabel != null ? pillLabel : getString(R.string.wifi_sender_none);
            usbStatus.setText(getString(R.string.wifi_status_connecting, label));
            startButton.setEnabled(false);
            startButton.setText(R.string.mirror_connecting);
            applyStartButtonTone(false);
            return;
        }

        if (wifiErrorMessageRes != 0) {
            wifiHero.setState(WifiHeroView.State.ERROR);
            applyChromeStyle(R.color.status_error, R.string.wifi_chip_error,
                    R.string.wifi_title_error, true, 2);
            usbStatus.setText(wifiErrorMessageRes);
            startButton.setEnabled(true);
            startButton.setText(R.string.wifi_retry);
            applyStartButtonTone(false);
            return;
        }

        if (selectedManualHost != null && selectedManualPort > 0) {
            String name = selectedSavedSender != null
                    ? selectedSavedSender.displayName : selectedManualHost;
            String address = selectedManualHost + ":" + selectedManualPort;
            wifiHero.setState(WifiHeroView.State.CONNECTED);
            applyChromeStyle(R.color.status_connected, R.string.wifi_chip_ready,
                    R.string.wifi_title_ready, true, 2);
            usbStatus.setText(getString(R.string.wifi_status_sender_ready, name, address));
            startButton.setEnabled(true);
            startButton.setText(R.string.wifi_connect);
            applyStartButtonTone(false);
            return;
        }

        if (selectedConnectService != null) {
            String name = selectedSavedSender != null
                    ? selectedSavedSender.displayName : selectedConnectService.serviceName;
            wifiHero.setState(WifiHeroView.State.CONNECTED);
            applyChromeStyle(R.color.status_connected, R.string.wifi_chip_ready,
                    R.string.wifi_title_ready, true, 2);
            usbStatus.setText(getString(R.string.wifi_status_sender_ready,
                    name, selectedConnectService.address()));
            startButton.setEnabled(true);
            startButton.setText(R.string.wifi_connect);
            applyStartButtonTone(false);
            return;
        }

        if (selectedSavedSender != null) {
            if (selectedSavedSender.mode == SavedSender.Mode.TLS
                    && selectedSavedSender.lastTlsPort <= 0) {
                wifiHero.setState(WifiHeroView.State.SEARCHING);
                applyChromeStyle(R.color.status_connecting, R.string.wifi_chip_connecting,
                        R.string.wifi_title_searching, true, 1);
                usbStatus.setText(getString(R.string.wifi_status_waiting_port, selectedSavedSender.displayName));
                startButton.setEnabled(false);
                startButton.setText(R.string.wifi_connect);
                applyStartButtonTone(false);
                return;
            }
            String address = formatSavedAddress(selectedSavedSender);
            wifiHero.setState(WifiHeroView.State.CONNECTED);
            applyChromeStyle(R.color.status_connected, R.string.wifi_chip_ready,
                    R.string.wifi_title_ready, true, 2);
            usbStatus.setText(getString(R.string.wifi_status_last_used,
                    selectedSavedSender.displayName, address));
            startButton.setText(R.string.wifi_connect);
            startButton.setEnabled(true);
            applyStartButtonTone(false);
            return;
        }

        if (!pairingServices.isEmpty()) {
            DiscoveredService pairingSvc = pairingServices.get(0);
            wifiHero.setState(WifiHeroView.State.PAIRING);
            applyChromeStyle(R.color.status_warning, R.string.wifi_chip_pair_needed,
                    R.string.wifi_title_pair_needed, true, 1);
            usbStatus.setText(getString(R.string.wifi_status_pair_needed,
                    pairingSvc.serviceName, pairingSvc.address()));
            startButton.setEnabled(true);
            startButton.setText(R.string.wifi_pair_button);
            applyStartButtonTone(true);
            return;
        }

        wifiHero.setState(WifiHeroView.State.SEARCHING);
        applyChromeStyle(R.color.status_disconnected, R.string.hero_chip_searching,
                R.string.wifi_title_searching, false, 0);
        usbStatus.setText(R.string.wifi_status_searching);
        startButton.setEnabled(false);
        startButton.setText(R.string.wifi_connect);
        applyStartButtonTone(false);
    }

    @Nullable
    private String getCurrentTargetLabel() {
        if (selectedSavedSender != null) {
            return selectedSavedSender.displayName;
        }
        if (selectedConnectService != null) {
            return selectedConnectService.serviceName;
        }
        if (selectedManualHost != null) {
            return selectedManualHost;
        }
        if (!pairingServices.isEmpty()) {
            return pairingServices.get(0).serviceName;
        }
        return null;
    }

    @NonNull
    private String formatSavedAddress(@NonNull SavedSender sender) {
        if (sender.lastIp == null || sender.lastIp.isEmpty()) {
            return "";
        }
        int port = sender.mode == SavedSender.Mode.TCP_5555
                ? (sender.lastTcpPort > 0 ? sender.lastTcpPort : SubnetScanner.DEFAULT_TCP_PORT)
                : sender.lastTlsPort;
        return port > 0 ? (sender.lastIp + ":" + port) : sender.lastIp;
    }

    private void onWifiPrimaryAction() {
        if (wifiConnecting) {
            return;
        }
        if (SubnetScanner.WifiNetworkInfo.getLocalWifiIpv4(this) == null) {
            refreshWifiUi();
            return;
        }
        wifiErrorMessageRes = 0;

        if ((selectedManualHost != null && selectedManualPort > 0)
                || selectedConnectService != null
                || selectedSavedSender != null) {
            startWifiMirror();
        } else {
            showWifiPairDialog(!pairingServices.isEmpty() ? pairingServices.get(0) : null);
        }
    }

    private void startWifiMirror() {
        if (wifiConnecting) {
            return;
        }
        final SubnetScanner.WifiNetworkInfo netInfo = SubnetScanner.WifiNetworkInfo.getLocalWifiIpv4(this);
        if (netInfo == null) {
            refreshWifiUi();
            return;
        }

        clearStatus();
        wifiErrorMessageRes = 0;
        wifiConnecting = true;
        refreshWifiUi();

        if (wifiConnectCancel != null) {
            wifiConnectCancel.set(true);
        }
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        wifiConnectCancel = cancelFlag;

        final SavedSender preferredSender = selectedSavedSender;
        final DiscoveredService liveService = selectedConnectService;
        final String manualHost = selectedManualHost;
        final int manualPort = selectedManualPort;
        final List<DiscoveredService> connectSnapshot = new ArrayList<>(connectServices);
        final boolean quickReconnect = SavedSendersStore.isQuickReconnectEnabled(this);

        Thread worker = new Thread(() -> {
            WifiConnector.ResolvedTarget resolved = null;
            int errorRes = R.string.wifi_err_connect_refused;

            if (manualHost != null && manualPort > 0) {
                if (WifiConnector.probeTcpPort(manualHost, manualPort, 2500)) {
                    boolean useTls = manualPort != SubnetScanner.DEFAULT_TCP_PORT;
                    String id = preferredSender != null
                            ? preferredSender.id
                            : (useTls ? "tls:" : "tcp:") + manualHost;
                    String name = preferredSender != null ? preferredSender.displayName : manualHost;
                    resolved = new WifiConnector.ResolvedTarget(manualHost, manualPort, useTls, id, name);
                }
            } else if (liveService != null) {
                if (quickReconnect && preferredSender != null && preferredSender.mode == SavedSender.Mode.TCP_5555) {
                    resolved = WifiConnector.resolveBestTarget(
                            preferredSender,
                            connectSnapshot,
                            netInfo.ipv4,
                            netInfo.prefixLength,
                            false,
                            cancelFlag);
                } else {
                    String id = preferredSender != null ? preferredSender.id : null;
                    String name = preferredSender != null
                            ? preferredSender.displayName : liveService.serviceName;
                    resolved = new WifiConnector.ResolvedTarget(
                            liveService.host, liveService.port, true, id, name);
                }
            } else if (preferredSender != null) {
                resolved = WifiConnector.resolveBestTarget(
                        preferredSender,
                        connectSnapshot,
                        netInfo.ipv4,
                        netInfo.prefixLength,
                        true,
                        cancelFlag);
                if (resolved == null && preferredSender.mode == SavedSender.Mode.TLS) {
                    errorRes = R.string.wifi_err_port_changed;
                }
            }

            final WifiConnector.ResolvedTarget finalResolved = resolved;
            final int finalErrorRes = errorRes;
            runOnUiThread(() -> {
                if (cancelFlag.get() || isFinishing() || isDestroyed()) {
                    return;
                }
                wifiConnecting = false;
                if (finalResolved == null) {
                    selectedConnectService = null;
                    selectedSavedSender = null;
                    selectedManualHost = null;
                    selectedManualPort = 0;
                    suppressAutoSelectSaved = true;
                    wifiErrorMessageRes = 0;
                    showStatus(finalErrorRes);
                    refreshWifiUi();
                    return;
                }

                long now = System.currentTimeMillis();
                SavedSender.Mode mode = finalResolved.useTls
                        ? SavedSender.Mode.TLS : SavedSender.Mode.TCP_5555;
                String mdnsName = liveService != null ? liveService.serviceName
                        : (preferredSender != null ? preferredSender.mdnsServiceName : null);
                String savedId = finalResolved.savedSenderId;
                if (savedId == null || savedId.isEmpty()) {
                    savedId = mdnsName != null ? "mdns:" + mdnsName
                            : (finalResolved.useTls ? "tls:" : "tcp:") + finalResolved.host;
                }
                String displayName = (finalResolved.displayName != null
                        && !finalResolved.displayName.trim().isEmpty())
                        ? finalResolved.displayName.trim()
                        : finalResolved.host;

                SavedSender existing = savedSendersStore.findById(savedId);
                if (existing == null && mdnsName != null) {
                    existing = savedSendersStore.findByMdnsName(mdnsName);
                }
                int tcpPort = mode == SavedSender.Mode.TCP_5555 ? finalResolved.port : 0;
                int tlsPort = mode == SavedSender.Mode.TLS ? finalResolved.port : 0;
                SavedSender updated = existing != null
                        ? existing.withUpdatedConnection(
                                displayName, mdnsName, finalResolved.host,
                                tcpPort, tlsPort, mode, now)
                        : new SavedSender(savedId, displayName, mdnsName, finalResolved.host,
                                tcpPort, tlsPort, mode, now);

                savedSenders = savedSendersStore.upsert(updated);
                selectedSavedSender = updated;
                selectedManualHost = null;
                selectedManualPort = 0;

                ConnectionTarget target = finalResolved.useTls
                        ? ConnectionTarget.tls(finalResolved.host, finalResolved.port,
                                updated.id, updated.displayName, quickReconnect)
                        : ConnectionTarget.tcp(finalResolved.host, finalResolved.port,
                                updated.id, updated.displayName);

                refreshWifiUi();
                launchMirror(target);
            });
        }, "scrcpy-wifi-resolve");
        worker.setDaemon(true);
        worker.start();
    }

    // -------------------------------------------------------------------------
    // Wi-Fi dialogs & sender picker bottom sheet
    // -------------------------------------------------------------------------

    private void showWifiPairDialog(@Nullable DiscoveredService preferredPairingService) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialogs();

        if (!AdbPairingClient.isSupported()) {
            activeDialog = new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.wifi_pair_title)
                    .setMessage(R.string.wifi_pair_requires_android_12)
                    .setPositiveButton(R.string.close, null)
                    .show();
            return;
        }

        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_wifi_pair, null);
        com.google.android.material.button.MaterialButtonToggleGroup pairModeToggle =
                dialogView.findViewById(R.id.pair_mode_toggle);
        View qrContainer = dialogView.findViewById(R.id.pair_qr_container);
        View codeContainer = dialogView.findViewById(R.id.pair_code_container);
        android.widget.ImageView qrImage = dialogView.findViewById(R.id.pair_qr_image);
        TextView qrStatusText = dialogView.findViewById(R.id.pair_qr_status);
        TextInputLayout codeLayout = dialogView.findViewById(R.id.pair_code_layout);
        TextInputEditText codeInput = dialogView.findViewById(R.id.pair_code_input);
        TextInputLayout addressLayout = dialogView.findViewById(R.id.pair_address_layout);
        TextInputEditText addressInput = dialogView.findViewById(R.id.pair_address_input);
        TextInputEditText labelInput = dialogView.findViewById(R.id.pair_label_input);
        TextView pairStatusText = dialogView.findViewById(R.id.pair_status_text);

        final String qrServiceName = "studio-" + randomAlnum(10);
        final String qrPassword = randomAlnum(12);
        final String qrPayload = org.scrcpyandroid.wifi.QrCodeGenerator.formatAdbPairingPayload(
                qrServiceName, qrPassword);
        android.graphics.Bitmap qrBitmap = org.scrcpyandroid.wifi.QrCodeGenerator.renderBitmap(
                org.scrcpyandroid.wifi.QrCodeGenerator.encode(qrPayload), 512);
        qrImage.setImageBitmap(qrBitmap);

        DiscoveredService detected = preferredPairingService != null
                ? preferredPairingService
                : (!pairingServices.isEmpty() ? pairingServices.get(0) : null);
        if (detected != null) {
            addressInput.setText(detected.address());
            addressLayout.setHelperText(getString(R.string.wifi_pair_autodetected));
        } else {
            addressLayout.setHelperText(null);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.wifi_pair_title)
                .setView(dialogView)
                .setPositiveButton(R.string.wifi_pair_submit, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        activeDialog = dialog;
        final AtomicBoolean pairCancelled = new AtomicBoolean(false);
        final AtomicBoolean qrPairStarted = new AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicReference<java.io.Closeable> activePairHandle = new java.util.concurrent.atomic.AtomicReference<>();

        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
            }
            activeQrPairingCheck = null;
            pairCancelled.set(true);
            java.io.Closeable handle = activePairHandle.getAndSet(null);
            if (handle != null) {
                try {
                    handle.close();
                } catch (java.io.IOException ignored) {
                }
            }
        });
        dialog.show();

        Button pairButton = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        Runnable updatePairModeUi = () -> {
            boolean isQr = pairModeToggle.getCheckedButtonId() == R.id.pair_mode_qr;
            qrContainer.setVisibility(isQr ? View.VISIBLE : View.GONE);
            codeContainer.setVisibility(isQr ? View.GONE : View.VISIBLE);
            pairButton.setVisibility(isQr ? View.GONE : View.VISIBLE);
        };
        pairModeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                updatePairModeUi.run();
                if (checkedId == R.id.pair_mode_qr && activeQrPairingCheck != null) {
                    activeQrPairingCheck.run();
                }
            }
        });
        updatePairModeUi.run();

        activeQrPairingCheck = () -> {
            if (pairCancelled.get() || !dialog.isShowing() || pairModeToggle.getCheckedButtonId() != R.id.pair_mode_qr) {
                return;
            }
            for (DiscoveredService svc : pairingServices) {
                if (svc.serviceName != null && svc.serviceName.equals(qrServiceName) && svc.port > 0) {
                    if (!qrPairStarted.compareAndSet(false, true)) {
                        return;
                    }
                    String customLabel = textOf(labelInput).trim();
                    qrStatusText.setText(R.string.wifi_pair_qr_pairing);
                    Thread qrThread = new Thread(() -> {
                        if (pairCancelled.get()) {
                            return;
                        }
                        try {
                            AdbCrypto crypto = AdbKeys.loadOrCreate(getApplicationContext());
                            java.io.Closeable handle = AdbPairingClient.pairAsync(svc.host, svc.port, qrPassword, crypto,
                                    new AdbPairingClient.Callback() {
                                        @Override
                                        public void onSuccess(@Nullable String deviceGuid) {
                                            runOnUiThread(() -> {
                                                if (pairCancelled.get() || !dialog.isShowing() || isFinishing() || isDestroyed()) {
                                                    return;
                                                }
                                                handlePairSuccess(dialog, svc.host, deviceGuid, customLabel);
                                            });
                                        }

                                        @Override
                                        public void onError(@NonNull Exception e) {
                                            runOnUiThread(() -> {
                                                if (pairCancelled.get() || !dialog.isShowing() || isFinishing() || isDestroyed()) {
                                                    return;
                                                }
                                                qrPairStarted.set(false);
                                                qrStatusText.setText(R.string.wifi_err_pair_failed);
                                            });
                                        }
                                    });
                            activePairHandle.set(handle);
                            if (pairCancelled.get()) {
                                java.io.Closeable stale = activePairHandle.getAndSet(null);
                                if (stale != null) {
                                    try {
                                        stale.close();
                                    } catch (java.io.IOException ignored) {
                                    }
                                }
                            }
                        } catch (Exception e) {
                            runOnUiThread(() -> {
                                if (pairCancelled.get() || !dialog.isShowing() || isFinishing() || isDestroyed()) {
                                    return;
                                }
                                qrPairStarted.set(false);
                                qrStatusText.setText(R.string.wifi_err_pair_failed);
                            });
                        }
                    }, "scrcpy-qr-pair");
                    qrThread.setDaemon(true);
                    qrThread.start();
                    return;
                }
            }
        };
        pairButton.setOnClickListener(v -> {
            codeLayout.setError(null);
            addressLayout.setError(null);
            pairStatusText.setVisibility(View.GONE);

            String code = textOf(codeInput).trim();
            if (code.length() != 6 || !TextUtils.isDigitsOnly(code)) {
                codeLayout.setError(getString(R.string.wifi_err_invalid_code));
                return;
            }

            HostPort hostPort = parseHostPort(textOf(addressInput));
            if (hostPort == null) {
                addressLayout.setError(getString(R.string.wifi_err_invalid_address));
                return;
            }

            String customLabel = textOf(labelInput).trim();

            pairButton.setEnabled(false);
            codeInput.setEnabled(false);
            addressInput.setEnabled(false);
            labelInput.setEnabled(false);
            pairStatusText.setTextColor(MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF757575));
            pairStatusText.setText(getString(R.string.wifi_status_pairing,
                    hostPort.host + ":" + hostPort.port));
            pairStatusText.setVisibility(View.VISIBLE);

            Thread initThread = new Thread(() -> {
                if (pairCancelled.get()) {
                    return;
                }
                try {
                    AdbCrypto crypto = AdbKeys.loadOrCreate(getApplicationContext());
                    java.io.Closeable handle = AdbPairingClient.pairAsync(hostPort.host, hostPort.port, code, crypto,
                            new AdbPairingClient.Callback() {
                                @Override
                                public void onSuccess(@Nullable String deviceGuid) {
                                    runOnUiThread(() -> {
                                        if (pairCancelled.get() || !dialog.isShowing() || isFinishing() || isDestroyed()) {
                                            return;
                                        }
                                        handlePairSuccess(dialog, hostPort.host, deviceGuid, customLabel);
                                    });
                                }

                                @Override
                                public void onError(@NonNull Exception error) {
                                    android.util.Log.w("MainActivity", "Wi-Fi pairing failed", error);
                                    runOnUiThread(() -> {
                                        if (pairCancelled.get() || !dialog.isShowing() || isFinishing() || isDestroyed()) {
                                            return;
                                        }
                                        handlePairError(dialog, pairButton, codeInput, addressInput, labelInput,
                                                pairStatusText, error);
                                    });
                                }
                            });
                    activePairHandle.set(handle);
                    if (pairCancelled.get()) {
                        java.io.Closeable toClose = activePairHandle.getAndSet(null);
                        if (toClose != null) {
                            try {
                                toClose.close();
                            } catch (java.io.IOException ignored) {
                            }
                        }
                    }
                } catch (Exception e) {
                    android.util.Log.w("MainActivity", "Wi-Fi pairing init failed", e);
                    runOnUiThread(() -> {
                        if (pairCancelled.get() || !dialog.isShowing() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        handlePairError(dialog, pairButton, codeInput, addressInput, labelInput,
                                pairStatusText, e);
                    });
                }
            }, "scrcpy-pair-init");
            initThread.setDaemon(true);
            initThread.start();
        });
    }

    private void handlePairSuccess(@NonNull AlertDialog dialog,
                                   @NonNull String host,
                                   @Nullable String deviceGuid,
                                   @Nullable String customLabel) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        String trimmedGuid = deviceGuid != null ? deviceGuid.trim() : "";
        String trimmedLabel = customLabel != null ? customLabel.trim() : "";
        DiscoveredService matchedConnect = findConnectServiceByHost(host);
        String id = !trimmedGuid.isEmpty()
                ? trimmedGuid
                : (matchedConnect != null ? "mdns:" + matchedConnect.serviceName : "tls:" + host);
        SavedSender existing = savedSendersStore.findById(id);
        if (existing == null && matchedConnect != null) {
            existing = savedSendersStore.findByMdnsName(matchedConnect.serviceName);
        }

        String mdnsName = matchedConnect != null
                ? matchedConnect.serviceName
                : (!trimmedGuid.isEmpty() ? trimmedGuid : null);
        String displayName;
        if (!trimmedLabel.isEmpty()) {
            displayName = trimmedLabel;
        } else if (existing != null) {
            displayName = existing.displayName;
        } else {
            displayName = matchedConnect != null ? matchedConnect.serviceName : host;
        }
        int tlsPort = matchedConnect != null ? matchedConnect.port : 0;
        long now = System.currentTimeMillis();

        SavedSender sender = existing != null
                ? existing.withUpdatedConnection(
                        displayName, mdnsName, host, 0, tlsPort, SavedSender.Mode.TLS, now)
                : new SavedSender(id, displayName, mdnsName, host, 0, tlsPort,
                        SavedSender.Mode.TLS, now);
        savedSenders = savedSendersStore.upsert(sender);
        selectedSavedSender = sender;
        selectedConnectService = matchedConnect;
        selectedManualHost = null;
        selectedManualPort = 0;
        wifiErrorMessageRes = 0;

        if (dialog.isShowing()) {
            dialog.dismiss();
        }
        refreshWifiUi();
        showStatusText(getString(R.string.wifi_pair_success, sender.displayName));
    }

    private void handlePairError(@NonNull AlertDialog dialog,
                                 @NonNull Button pairButton,
                                 @NonNull TextInputEditText codeInput,
                                 @NonNull TextInputEditText addressInput,
                                 @NonNull TextInputEditText labelInput,
                                 @NonNull TextView pairStatusText,
                                 @Nullable Exception error) {
        if (isFinishing() || isDestroyed() || !dialog.isShowing()) {
            return;
        }
        pairButton.setEnabled(true);
        codeInput.setEnabled(true);
        addressInput.setEnabled(true);
        labelInput.setEnabled(true);
        pairStatusText.setTextColor(ContextCompat.getColor(this, R.color.status_error));
        String base = getString(R.string.wifi_err_pair_failed);
        String detail = error != null && error.getMessage() != null ? error.getMessage().trim() : "";
        pairStatusText.setText(detail.isEmpty() ? base : (base + "\n(" + detail + ")"));
        pairStatusText.setVisibility(View.VISIBLE);
    }

    private void showWifiManualDialog() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialogs();

        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_wifi_manual, null);
        TextInputLayout ipLayout = dialogView.findViewById(R.id.manual_ip_layout);
        TextInputLayout portLayout = dialogView.findViewById(R.id.manual_port_layout);
        TextInputEditText ipInput = dialogView.findViewById(R.id.manual_ip_input);
        TextInputEditText portInput = dialogView.findViewById(R.id.manual_port_input);
        TextInputEditText labelInput = dialogView.findViewById(R.id.manual_label_input);

        if (selectedManualHost != null) {
            ipInput.setText(selectedManualHost);
            if (selectedManualPort > 0) {
                portInput.setText(String.valueOf(selectedManualPort));
            }
        } else if (selectedSavedSender != null && selectedSavedSender.lastIp != null) {
            ipInput.setText(selectedSavedSender.lastIp);
            int port = selectedSavedSender.mode == SavedSender.Mode.TCP_5555
                    ? selectedSavedSender.lastTcpPort : selectedSavedSender.lastTlsPort;
            if (port > 0) {
                portInput.setText(String.valueOf(port));
            }
            labelInput.setText(selectedSavedSender.displayName);
        } else {
            portInput.setText(String.valueOf(SubnetScanner.DEFAULT_TCP_PORT));
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.wifi_manual_title)
                .setView(dialogView)
                .setPositiveButton(R.string.wifi_connect, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
            }
        });
        dialog.show();

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (ipLayout != null) {
                ipLayout.setError(null);
            }
            if (portLayout != null) {
                portLayout.setError(null);
            }
            ipInput.setError(null);
            portInput.setError(null);

            String host = textOf(ipInput).trim();
            String portText = textOf(portInput).trim();
            if (portText.isEmpty()) {
                portText = String.valueOf(SubnetScanner.DEFAULT_TCP_PORT);
            }

            boolean isIpv4WithPort = host.contains(":") && !host.startsWith("[") && host.indexOf(':') == host.lastIndexOf(':');
            boolean isBracketedIpv6WithPort = host.startsWith("[") && host.contains("]:");

            if (isIpv4WithPort || isBracketedIpv6WithPort) {
                HostPort split = parseHostPort(host);
                if (split == null) {
                    if (ipLayout != null) {
                        ipLayout.setError(getString(R.string.wifi_err_invalid_address));
                    } else {
                        ipInput.setError(getString(R.string.wifi_err_invalid_address));
                    }
                    return;
                }
                host = split.host;
                portText = String.valueOf(split.port);
            }
            if (host.isEmpty() || host.contains(" ")) {
                if (ipLayout != null) {
                    ipLayout.setError(getString(R.string.wifi_err_invalid_address));
                } else {
                    ipInput.setError(getString(R.string.wifi_err_invalid_address));
                }
                return;
            }
            int port = parsePort(portText);
            if (port < 1 || port > 65535) {
                if (portLayout != null) {
                    portLayout.setError(getString(R.string.wifi_err_invalid_address));
                } else {
                    portInput.setError(getString(R.string.wifi_err_invalid_address));
                }
                return;
            }

            String label = textOf(labelInput).trim();
            if (label.isEmpty()) {
                label = host;
            }

            SavedSender.Mode mode = port == SubnetScanner.DEFAULT_TCP_PORT
                    ? SavedSender.Mode.TCP_5555 : SavedSender.Mode.TLS;
            String id = (mode == SavedSender.Mode.TCP_5555 ? "tcp:" : "tls:") + host;
            long now = System.currentTimeMillis();
            SavedSender existing = savedSendersStore.findById(id);
            if (existing == null) {
                for (SavedSender s : savedSendersStore.loadAll()) {
                    if (host.equals(s.lastIp) && (s.mdnsServiceName == null || s.mdnsServiceName.isEmpty())) {
                        existing = s;
                        break;
                    }
                }
            }
            int tcpPort = mode == SavedSender.Mode.TCP_5555 ? port : 0;
            int tlsPort = mode == SavedSender.Mode.TLS ? port : 0;
            SavedSender sender = existing != null
                    ? existing.withUpdatedConnection(label, existing.mdnsServiceName, host, tcpPort, tlsPort, mode, now)
                    : new SavedSender(id, label, null, host, tcpPort, tlsPort, mode, now);

            savedSenders = savedSendersStore.upsert(sender);
            selectedSavedSender = sender;
            selectedConnectService = null;
            selectedManualHost = host;
            selectedManualPort = port;
            wifiErrorMessageRes = 0;

            dialog.dismiss();
            refreshWifiUi();
            startWifiMirror();
        });
    }

    private void toggleQuickReconnect() {
        boolean next = !SavedSendersStore.isQuickReconnectEnabled(this);
        SavedSendersStore.setQuickReconnectEnabled(this, next);
        refreshQuickReconnectButton();
        refreshWifiUi();
    }

    private void refreshQuickReconnectButton() {
        if (wifiOptionsButton == null) {
            return;
        }
        boolean enabled = SavedSendersStore.isQuickReconnectEnabled(this);
        String stateLabel = getString(enabled ? R.string.summary_on : R.string.summary_off);
        wifiOptionsButton.setText(R.string.wifi_quick_reconnect_short);
        wifiOptionsButton.setContentDescription(
                getString(R.string.quick_reconnect_button_label, stateLabel));
        if (enabled) {
            wifiOptionsButton.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.brand_container)));
            wifiOptionsButton.setTextColor(ContextCompat.getColor(this, R.color.brand_strong));
        } else {
            int muted = ContextCompat.getColor(this, R.color.status_disconnected);
            int offBg = (muted & 0x00FFFFFF) | 0x26000000;
            wifiOptionsButton.setBackgroundTintList(ColorStateList.valueOf(offBg));
            wifiOptionsButton.setTextColor(muted);
        }
    }

    private void showWifiSenderSheet() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialogs();

        BottomSheetDialog sheet = new BottomSheetDialog(this);
        ViewGroup parentContent = (ViewGroup) findViewById(android.R.id.content);
        View sheetView = LayoutInflater.from(this).inflate(R.layout.sheet_wifi_senders, parentContent, false);
        int baseSheetStart = sheetView.getPaddingStart();
        int baseSheetTop = sheetView.getPaddingTop();
        int baseSheetEnd = sheetView.getPaddingEnd();
        int baseSheetBottom = sheetView.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(sheetView, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPaddingRelative(baseSheetStart + bars.left, baseSheetTop,
                    baseSheetEnd + bars.right, baseSheetBottom + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(sheetView);

        sheet.setContentView(sheetView);
        activeSenderSheet = sheet;
        refreshSheetCallback = () -> {
            if (!isFinishing() && !isDestroyed() && sheet.isShowing()) {
                populateSenderSheet(sheetView, sheet);
            }
        };
        sheet.setOnDismissListener(d -> {
            if (activeSenderSheet == sheet) {
                activeSenderSheet = null;
                refreshSheetCallback = null;
            }
        });

        sheetView.findViewById(R.id.sheet_button_close).setOnClickListener(v -> sheet.dismiss());
        sheetView.findViewById(R.id.sheet_button_pair).setOnClickListener(v -> {
            sheet.dismiss();
            showWifiPairDialog(null);
        });
        sheetView.findViewById(R.id.sheet_button_manual).setOnClickListener(v -> {
            sheet.dismiss();
            showWifiManualDialog();
        });

        populateSenderSheet(sheetView, sheet);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.getBehavior().setState(
                com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        sheet.setOnShowListener(d -> {
            sheet.getBehavior().setSkipCollapsed(true);
            sheet.getBehavior().setState(
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        });
        sheet.show();
    }

    private void populateSenderSheet(@NonNull View sheetView, @NonNull BottomSheetDialog sheet) {
        TextView scanningText = sheetView.findViewById(R.id.sheet_scanning_text);
        TextView discoveredHeader = sheetView.findViewById(R.id.sheet_discovered_header);
        LinearLayout discoveredList = sheetView.findViewById(R.id.sheet_discovered_list);
        TextView savedHeader = sheetView.findViewById(R.id.sheet_saved_header);
        LinearLayout savedList = sheetView.findViewById(R.id.sheet_saved_list);
        TextView emptyText = sheetView.findViewById(R.id.sheet_empty_text);

        savedSenders = savedSendersStore.loadAll();
        discoveredList.removeAllViews();
        savedList.removeAllViews();

        boolean wifiOnline = SubnetScanner.WifiNetworkInfo.getLocalWifiIpv4(this) != null;
        scanningText.setVisibility(wifiOnline && discoveryRunning ? View.VISIBLE : View.GONE);

        LayoutInflater inflater = LayoutInflater.from(this);
        boolean hasDiscovered = !connectServices.isEmpty() || !pairingServices.isEmpty();
        discoveredHeader.setVisibility(hasDiscovered ? View.VISIBLE : View.GONE);
        discoveredList.setVisibility(hasDiscovered ? View.VISIBLE : View.GONE);

        for (DiscoveredService svc : connectServices) {
            View row = inflater.inflate(R.layout.item_wifi_sender, discoveredList, false);
            TextView nameView = row.findViewById(R.id.sender_name);
            TextView addressView = row.findViewById(R.id.sender_address);
            TextView badgeView = row.findViewById(R.id.sender_badge);
            row.findViewById(R.id.sender_pin_button).setVisibility(View.GONE);
            row.findViewById(R.id.sender_edit_button).setVisibility(View.GONE);

            SavedSender matched = findMatchingSavedSender(svc, savedSenders);
            nameView.setText(matched != null ? matched.displayName : svc.serviceName);
            addressView.setText(svc.address());
            if (matched != null) {
                styleBadge(badgeView, R.string.wifi_badge_paired, R.color.status_connected);
            } else {
                styleBadge(badgeView, R.string.wifi_chip_ready, R.color.status_connecting);
            }
            row.setOnClickListener(v -> {
                selectedConnectService = svc;
                selectedSavedSender = matched;
                selectedManualHost = null;
                selectedManualPort = 0;
                wifiErrorMessageRes = 0;
                sheet.dismiss();
                refreshWifiUi();
            });
            discoveredList.addView(row);
        }

        for (DiscoveredService svc : pairingServices) {
            View row = inflater.inflate(R.layout.item_wifi_sender, discoveredList, false);
            TextView nameView = row.findViewById(R.id.sender_name);
            TextView addressView = row.findViewById(R.id.sender_address);
            TextView badgeView = row.findViewById(R.id.sender_badge);
            row.findViewById(R.id.sender_pin_button).setVisibility(View.GONE);
            row.findViewById(R.id.sender_edit_button).setVisibility(View.GONE);

            nameView.setText(svc.serviceName);
            addressView.setText(svc.address());
            styleBadge(badgeView, R.string.wifi_badge_pair_needed, R.color.status_warning);
            row.setOnClickListener(v -> {
                sheet.dismiss();
                showWifiPairDialog(svc);
            });
            discoveredList.addView(row);
        }

        boolean hasSaved = !savedSenders.isEmpty();
        savedHeader.setVisibility(hasSaved ? View.VISIBLE : View.GONE);
        savedList.setVisibility(hasSaved ? View.VISIBLE : View.GONE);

        SavedSender mostRecent = savedSendersStore.getMostRecent();
        String mostRecentId = mostRecent != null ? mostRecent.id : null;

        for (SavedSender sender : savedSenders) {
            View row = inflater.inflate(R.layout.item_wifi_sender, savedList, false);
            TextView nameView = row.findViewById(R.id.sender_name);
            TextView addressView = row.findViewById(R.id.sender_address);
            TextView badgeView = row.findViewById(R.id.sender_badge);
            ImageButton pinButton = row.findViewById(R.id.sender_pin_button);
            ImageButton editButton = row.findViewById(R.id.sender_edit_button);
            ImageButton forgetButton = row.findViewById(R.id.sender_forget_button);

            nameView.setText(sender.displayName);
            addressView.setText(formatSavedAddress(sender));
            if (sender.mode == SavedSender.Mode.TCP_5555) {
                styleBadge(badgeView, R.string.wifi_badge_quick_reconnect, R.color.status_connecting);
            } else if (sender.id.equals(mostRecentId)) {
                styleBadge(badgeView, R.string.wifi_badge_last_used, R.color.status_connected);
            } else {
                styleBadge(badgeView, R.string.wifi_badge_paired, R.color.status_connected);
            }

            pinButton.setVisibility(View.VISIBLE);
            pinButton.setImageResource(sender.pinned ? R.drawable.ic_star : R.drawable.ic_star_outline);
            pinButton.setContentDescription(getString(sender.pinned ? R.string.sender_unpin : R.string.sender_pin));
            pinButton.setOnClickListener(v -> {
                SavedSender updated = sender.withPinned(!sender.pinned);
                savedSendersStore.upsert(updated);
                if (selectedSavedSender != null && sender.id.equals(selectedSavedSender.id)) {
                    selectedSavedSender = updated;
                }
                populateSenderSheet(sheetView, sheet);
                refreshWifiUi();
            });

            editButton.setVisibility(View.VISIBLE);
            editButton.setContentDescription(getString(R.string.sender_edit));
            editButton.setOnClickListener(v -> showEditSavedSenderDialog(sender, sheetView, sheet));

            forgetButton.setVisibility(View.VISIBLE);
            forgetButton.setContentDescription(
                    getString(R.string.wifi_forget_sender_cd, sender.displayName));
            forgetButton.setOnClickListener(v -> {
                final SavedSender removed = sender;
                savedSendersStore.remove(sender.id);
                if (selectedSavedSender != null && sender.id.equals(selectedSavedSender.id)) {
                    selectedSavedSender = null;
                    selectedManualHost = null;
                    selectedManualPort = 0;
                }
                populateSenderSheet(sheetView, sheet);
                refreshWifiUi();
                com.google.android.material.snackbar.Snackbar.make(
                                sheetView,
                                getString(R.string.sender_deleted_snackbar, removed.displayName),
                                com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                        .setAction(R.string.undo, undoView -> {
                            savedSendersStore.upsert(removed);
                            if (sheet.isShowing()) {
                                populateSenderSheet(sheetView, sheet);
                            }
                            refreshWifiUi();
                        })
                        .show();
            });

            row.setOnClickListener(v -> {
                selectedSavedSender = sender;
                selectedConnectService = findMatchingConnectService(sender, connectServices);
                selectedManualHost = null;
                selectedManualPort = 0;
                wifiErrorMessageRes = 0;
                sheet.dismiss();
                refreshWifiUi();
            });
            savedList.addView(row);
        }

        emptyText.setVisibility(!hasDiscovered && !hasSaved ? View.VISIBLE : View.GONE);
    }

    private void styleBadge(@NonNull TextView badge, int textRes, int colorRes) {
        int color = ContextCompat.getColor(this, colorRes);
        int bg = (color & 0x00FFFFFF) | 0x20000000;
        badge.setText(textRes);
        badge.setTextColor(color);
        ViewCompat.setBackgroundTintList(badge, ColorStateList.valueOf(bg));
        badge.setVisibility(View.VISIBLE);
    }

    private void dismissActiveDialogs() {
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = null;
        if (activeSenderSheet != null && activeSenderSheet.isShowing()) {
            activeSenderSheet.dismiss();
        }
        activeSenderSheet = null;
        refreshSheetCallback = null;
    }

    // -------------------------------------------------------------------------
    // USB mirroring & diagnostics
    // -------------------------------------------------------------------------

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
        launchMirror(ConnectionTarget.usb(device));
    }

    private static String randomAlnum(int length) {
        final String chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
        java.security.SecureRandom rng = new java.security.SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(chars.charAt(rng.nextInt(chars.length())));
        }
        return sb.toString();
    }

    private void showEditSavedSenderDialog(
            @NonNull SavedSender sender,
            @NonNull View sheetView,
            @NonNull BottomSheetDialog sheet) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * density);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(container);

        EditText nameInput = new EditText(this);
        nameInput.setHint(R.string.wifi_manual_label_hint);
        nameInput.setText(sender.displayName);
        nameInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        container.addView(nameInput);

        EditText ipInput = new EditText(this);
        ipInput.setHint(R.string.wifi_manual_ip_hint);
        ipInput.setText(sender.lastIp != null ? sender.lastIp : "");
        ipInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        container.addView(ipInput);

        EditText portInput = new EditText(this);
        portInput.setHint(R.string.wifi_manual_port_hint);
        portInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        int curPort = sender.mode == SavedSender.Mode.TCP_5555 ? sender.lastTcpPort : sender.lastTlsPort;
        if (curPort > 0) {
            portInput.setText(String.valueOf(curPort));
        }
        portInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        container.addView(portInput);

        android.widget.Spinner resSpinner = createProfileSpinner(container, R.string.resolution, R.array.resolution_labels, sender.resolutionIndex);
        android.widget.Spinner bitSpinner = createProfileSpinner(container, R.string.bitrate, R.array.bitrate_labels, sender.bitrateIndex);
        android.widget.Spinner audioSpinner = createAudioProfileSpinner(container, sender.audioEnabled);

        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sender_edit_title)
                .setView(scroll)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String newName = nameInput.getText().toString().trim();
                    if (newName.isEmpty()) {
                        newName = sender.displayName;
                    }
                    String newIp = ipInput.getText().toString().trim();
                    if (newIp.isEmpty()) {
                        newIp = sender.lastIp;
                    }
                    int newPort = curPort;
                    String portStr = portInput.getText().toString().trim();
                    if (!portStr.isEmpty()) {
                        try {
                            int parsed = Integer.parseInt(portStr);
                            if (parsed >= 1 && parsed <= 65535) {
                                newPort = parsed;
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    int newRes = resSpinner.getSelectedItemPosition() - 1;
                    int newBit = bitSpinner.getSelectedItemPosition() - 1;
                    Boolean newAudio = audioSpinner.getSelectedItemPosition() == 0 ? null
                            : (audioSpinner.getSelectedItemPosition() == 1);
                    int updatedTcpPort = sender.mode == SavedSender.Mode.TCP_5555 ? newPort : sender.lastTcpPort;
                    int updatedTlsPort = sender.mode == SavedSender.Mode.TLS ? newPort : sender.lastTlsPort;
                    SavedSender updated = sender.withProfile(
                            newName,
                            newIp,
                            updatedTcpPort,
                            updatedTlsPort,
                            sender.pinned,
                            newRes,
                            newBit,
                            newAudio,
                            sender.gamepadMode);
                    savedSendersStore.upsert(updated);
                    if (selectedSavedSender != null && sender.id.equals(selectedSavedSender.id)) {
                        selectedSavedSender = updated;
                    }
                    if (sheet.isShowing()) {
                        populateSenderSheet(sheetView, sheet);
                    }
                    refreshWifiUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void launchMirror(@NonNull ConnectionTarget target) {
        SharedPreferences prefs = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE);
        String[] resValues = getResources().getStringArray(R.array.resolution_values);
        String[] bitValues = getResources().getStringArray(R.array.bitrate_values);
        int globalResIdx = prefs.getInt(PREF_RESOLUTION, 3);
        int globalBitIdx = prefs.getInt(PREF_BITRATE, 0);
        boolean globalAudio = prefs.getBoolean(PREF_AUDIO, true);
        String[] modeValues = getResources().getStringArray(R.array.gamepad_mode_values);
        int modeIndex = Math.max(0, Math.min(modeValues.length - 1, prefs.getInt(PREF_GAMEPAD_MODE, 0)));
        String globalGamepadMode = modeValues[modeIndex];

        int resIdx = globalResIdx;
        int bitIdx = globalBitIdx;
        boolean audio = globalAudio;
        String gamepadMode = globalGamepadMode;

        if (target.isWifi() && target.savedSenderId != null) {
            SavedSender profile = savedSendersStore.findById(target.savedSenderId);
            if (profile != null) {
                resIdx = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveInt(profile.resolutionIndex, globalResIdx);
                bitIdx = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveInt(profile.bitrateIndex, globalBitIdx);
                audio = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveBoolean(profile.audioEnabled, globalAudio);
                gamepadMode = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveString(profile.gamepadMode, globalGamepadMode);
            }
        } else if (target.usbDevice != null) {
            String key = usbProfileKey(target.usbDevice);
            resIdx = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveInt(
                    org.scrcpyandroid.adb.UsbSenderProfilesStore.getResolutionIndex(this, key), globalResIdx);
            bitIdx = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveInt(
                    org.scrcpyandroid.adb.UsbSenderProfilesStore.getBitrateIndex(this, key), globalBitIdx);
            audio = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveBoolean(
                    org.scrcpyandroid.adb.UsbSenderProfilesStore.getAudioEnabled(this, key), globalAudio);
            gamepadMode = org.scrcpyandroid.adb.UsbSenderProfilesStore.resolveString(
                    org.scrcpyandroid.adb.UsbSenderProfilesStore.getGamepadMode(this, key), globalGamepadMode);
        }

        int resIndex = Math.max(0, Math.min(resValues.length - 1, resIdx));
        int bitIndex = Math.max(0, Math.min(bitValues.length - 1, bitIdx));
        int resolution = Integer.parseInt(resValues[resIndex]);
        int bitrate = Integer.parseInt(bitValues[bitIndex]);
        boolean stayAwake = prefs.getBoolean(PREF_STAY_AWAKE, true);
        String[] vCodecValues = getResources().getStringArray(R.array.video_codec_values);
        String[] aCodecValues = getResources().getStringArray(R.array.audio_codec_values);
        String[] fpsValues = getResources().getStringArray(R.array.fps_values);
        int vCodecIdx = Math.max(0, Math.min(vCodecValues.length - 1, prefs.getInt(PREF_VIDEO_CODEC, 0)));
        int aCodecIdx = Math.max(0, Math.min(aCodecValues.length - 1, prefs.getInt(PREF_AUDIO_CODEC, 0)));
        int fpsIdx = Math.max(0, Math.min(fpsValues.length - 1, prefs.getInt(PREF_MAX_FPS, 1)));
        String videoCodec = vCodecValues[vCodecIdx];
        if (!org.scrcpyandroid.scrcpy.VideoDecoder.isCodecSupported(videoCodec)) {
            videoCodec = "h264";
        }
        String audioCodec = aCodecValues[aCodecIdx];
        if (!org.scrcpyandroid.scrcpy.AudioPlayer.isCodecSupported(audioCodec)) {
            audioCodec = "raw";
        }
        int maxFps = Integer.parseInt(fpsValues[fpsIdx]);
        boolean virtualDisplay = prefs.getBoolean(PREF_VIRTUAL_DISPLAY, false);
        boolean turnScreenOff = prefs.getBoolean(PREF_TURN_SCREEN_OFF, false);
        boolean powerOffOnClose = prefs.getBoolean(PREF_POWER_OFF_ON_CLOSE, false);
        boolean clipboardSync = prefs.getBoolean(PREF_CLIPBOARD_SYNC, true);

        Intent intent = new Intent(this, MirrorActivity.class);
        intent.putExtra(MirrorActivity.EXTRA_TARGET, target);
        if (target.usbDevice != null) {
            intent.putExtra(MirrorActivity.EXTRA_DEVICE, target.usbDevice);
        }
        intent.putExtra(MirrorActivity.EXTRA_MAX_SIZE, resolution);
        intent.putExtra(MirrorActivity.EXTRA_BITRATE, bitrate);
        intent.putExtra(MirrorActivity.EXTRA_STAY_AWAKE, stayAwake);
        intent.putExtra(MirrorActivity.EXTRA_AUDIO, audio);
        intent.putExtra(MirrorActivity.EXTRA_VIDEO_CODEC, videoCodec);
        intent.putExtra(MirrorActivity.EXTRA_AUDIO_CODEC, audioCodec);
        intent.putExtra(MirrorActivity.EXTRA_MAX_FPS, maxFps);
        intent.putExtra(MirrorActivity.EXTRA_VIRTUAL_DISPLAY, virtualDisplay);
        intent.putExtra(MirrorActivity.EXTRA_TURN_SCREEN_OFF, turnScreenOff);
        intent.putExtra(MirrorActivity.EXTRA_POWER_OFF_ON_CLOSE, powerOffOnClose);
        intent.putExtra(MirrorActivity.EXTRA_CLIPBOARD_SYNC, clipboardSync);
        intent.putExtra(MirrorActivity.EXTRA_GAMEPAD_MODE, gamepadMode);
        intent.putExtra(MirrorActivity.EXTRA_GAMEPAD_DEADZONE, prefs.getInt(PREF_GAMEPAD_DEADZONE, 4));
        intent.putExtra(MirrorActivity.EXTRA_GAMEPAD_RUMBLE, prefs.getBoolean(PREF_GAMEPAD_RUMBLE, true));
        startActivity(intent);
    }

    private void showDiagnostics() {
        if (usbManager == null || isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialogs();
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            any = true;
            sb.append(UsbAdb.describe(this, device));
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
        activeDialog = new MaterialAlertDialogBuilder(this)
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

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    @Nullable
    private static SavedSender findSavedSenderById(@NonNull String id,
                                                   @NonNull List<SavedSender> saved) {
        for (SavedSender s : saved) {
            if (id.equals(s.id)) {
                return s;
            }
        }
        return null;
    }

    @Nullable
    private static DiscoveredService findMatchingConnectService(
            @NonNull SavedSender sender,
            @NonNull List<DiscoveredService> services) {
        if (sender.mdnsServiceName != null && !sender.mdnsServiceName.isEmpty()) {
            for (DiscoveredService svc : services) {
                if (sender.mdnsServiceName.equals(svc.serviceName)) {
                    return svc;
                }
            }
        }
        if (sender.lastIp != null && !sender.lastIp.isEmpty()) {
            for (DiscoveredService svc : services) {
                if (sender.lastIp.equals(svc.host)) {
                    return svc;
                }
            }
        }
        return null;
    }

    @Nullable
    private static SavedSender findMatchingSavedSender(
            @NonNull DiscoveredService svc,
            @NonNull List<SavedSender> saved) {
        for (SavedSender s : saved) {
            if (svc.serviceName.equals(s.mdnsServiceName)) {
                return s;
            }
        }
        for (SavedSender s : saved) {
            if (svc.host.equals(s.lastIp)) {
                return s;
            }
        }
        return null;
    }

    @Nullable
    private DiscoveredService findConnectServiceByHost(@NonNull String host) {
        for (DiscoveredService svc : connectServices) {
            if (host.equals(svc.host)) {
                return svc;
            }
        }
        return null;
    }

    @NonNull
    private static String textOf(@NonNull TextInputEditText editText) {
        return editText.getText() != null ? editText.getText().toString() : "";
    }

    private static int parsePort(@NonNull String text) {
        if (text.isEmpty() || !TextUtils.isDigitsOnly(text)) {
            return -1;
        }
        try {
            int value = Integer.parseInt(text);
            return (value >= 1 && value <= 65535) ? value : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Nullable
    private static HostPort parseHostPort(@NonNull String raw) {
        String trimmed = raw.trim();
        int colon = trimmed.lastIndexOf(':');
        if (colon <= 0 || colon >= trimmed.length() - 1) {
            return null;
        }
        String host = trimmed.substring(0, colon).trim();
        if (host.isEmpty() || host.contains(" ")) {
            return null;
        }
        int port = parsePort(trimmed.substring(colon + 1).trim());
        if (port < 1) {
            return null;
        }
        return new HostPort(host, port);
    }

    private static final class HostPort {
        final String host;
        final int port;

        HostPort(String host, int port) {
            this.host = host;
            this.port = port;
        }
    }
}
