package org.scrcpyandroid.ui;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.hardware.input.InputManager;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.scrcpyandroid.R;
import org.scrcpyandroid.ScrcpyApp;
import org.scrcpyandroid.adb.ConnectionTarget;
import org.scrcpyandroid.adb.UsbAdb;
import org.scrcpyandroid.scrcpy.ControlWriter;
import org.scrcpyandroid.scrcpy.GamepadController;
import org.scrcpyandroid.scrcpy.MirrorSessionService;
import org.scrcpyandroid.scrcpy.ScrcpyOptions;
import org.scrcpyandroid.scrcpy.ScrcpySession;
import org.scrcpyandroid.wifi.DiscoveredService;
import org.scrcpyandroid.wifi.SavedSender;
import org.scrcpyandroid.wifi.SavedSendersStore;
import org.scrcpyandroid.wifi.WifiDiscoveryManager;

import java.util.List;

@android.annotation.SuppressLint("ClickableViewAccessibility")
public class MirrorActivity extends AppCompatActivity implements SurfaceHolder.Callback {

    public static final String EXTRA_TARGET = "connection_target";
    public static final String EXTRA_DEVICE = "device";
    public static final String EXTRA_MAX_SIZE = "max_size";
    public static final String EXTRA_BITRATE = "bitrate";
    public static final String EXTRA_STAY_AWAKE = "stay_awake";
    public static final String EXTRA_AUDIO = "audio";
    public static final String EXTRA_VIDEO_CODEC = "video_codec";
    public static final String EXTRA_AUDIO_CODEC = "audio_codec";
    public static final String EXTRA_MAX_FPS = "max_fps";
    public static final String EXTRA_VIRTUAL_DISPLAY = "virtual_display";
    public static final String EXTRA_TCP_HOST = "tcp_host";
    public static final String EXTRA_TCP_PORT = "tcp_port";
    public static final String EXTRA_TEST_GAMEPAD = "test_gamepad";
    public static final String EXTRA_GAMEPAD_MODE = "gamepad_mode";
    public static final String EXTRA_GAMEPAD_DEADZONE = "gamepad_deadzone";
    public static final String EXTRA_GAMEPAD_RUMBLE = "gamepad_rumble";
    public static final String EXTRA_TURN_SCREEN_OFF = "turn_screen_off";
    public static final String EXTRA_POWER_OFF_ON_CLOSE = "power_off_on_close";
    public static final String EXTRA_CLIPBOARD_SYNC = "clipboard_sync";

    private static final int KEYCODE_BACK_ANDROID = 4;
    private static final int KEYCODE_HOME_ANDROID = 3;
    private static final int KEYCODE_APP_SWITCH_ANDROID = 187;
    private static final int KEYCODE_POWER_ANDROID = 26;
    private static final int KEYCODE_VOLUME_UP_ANDROID = 24;
    private static final int KEYCODE_VOLUME_DOWN_ANDROID = 25;
    private static final String ACTION_USB_PERMISSION_RECONNECT = "org.scrcpyandroid.USB_PERMISSION_RECONNECT";
    private static final long SURFACE_RELEASE_TIMEOUT_MS = 500;

    private View rootView;
    private View menuButton;
    private AspectSurfaceView surfaceView;
    private View statusOverlay;
    private ProgressBar progress;
    private TextView statusText;
    private TextView statusHint;
    private TextView cancelButton;
    private TextView gamepadStatus;
    private View toolbar;
    private View toolbarScrim;

    private MaterialButton buttonScreenPower;
    private MaterialButton buttonMute;
    private MaterialButton buttonPaste;
    private MaterialButton buttonStats;
    private MaterialButton buttonScaleMode;
    private MaterialButton buttonZoom;
    private MaterialButton buttonText;
    private MaterialButton buttonExitZoom;
    private TextView statsHud;
    private View imeBar;
    private EditText imeInput;
    private MaterialButton buttonCloseIme;

    private GamepadController gamepad;
    private InputManager inputManager;
    private UsbManager usbManager;
    private ClipboardManager clipboardManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean permissionRequested;
    private boolean recovering;
    private boolean usbErrorShown;
    private int recoveryAttempts;
    private long recoveryDeadline;

    private ScrcpySession session;
    private ConnectionTarget target;
    private ScrcpyOptions options;
    private volatile int videoWidth;
    private volatile int videoHeight;
    private AlertDialog activeDialog;
    private boolean usbReceiversRegistered;
    private int safeLeft;
    private int safeTop;
    private int safeRight;
    private int safeBottom;
    private boolean isMenuDragging;
    private SharedPreferences prefs;
    private WifiDiscoveryManager wifiDiscoveryManager;
    private boolean retryDiscoveryRunning;
    private Runnable retryDiscoveryTimeoutRunnable;
    private boolean connected;
    private boolean errorDialogShown;
    private boolean toolbarVisible;
    private String connectedSenderName = "";
    private final BroadcastReceiver pipActionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (MirrorSessionService.ACTION_DISCONNECT.equals(action)
                    || MirrorSessionService.ACTION_SESSION_DISCONNECTED.equals(action)) {
                stopSession(true);
                finish();
            }
        }
    };
    private MirrorSessionService sessionService;
    private boolean serviceBound;
    private boolean pipReceiverRegistered;
    private final android.content.ServiceConnection serviceConnection = new android.content.ServiceConnection() {
        @Override
        public void onServiceConnected(android.content.ComponentName name, android.os.IBinder service) {
            if (service instanceof MirrorSessionService.LocalBinder) {
                sessionService = ((MirrorSessionService.LocalBinder) service).getService();
                if (session != null) {
                    sessionService.setSession(session, connectedSenderName);
                }
            }
        }

        @Override
        public void onServiceDisconnected(android.content.ComponentName name) {
            sessionService = null;
        }
    };

    private boolean turnScreenOff;
    private boolean powerOffOnClose;
    private boolean clipboardSync = true;
    private int clipboardSeq = 0;
    private String lastSyncedClipboard;

    private boolean senderScreenOff = false;
    private boolean audioMuted = false;
    private boolean statsVisible = false;
    private boolean zoomMode = false;
    private boolean updatingIme = false;

    private ScaleGestureDetector scaleGestureDetector;
    private GestureDetector gestureDetector;
    private float initialPanX = 0f;
    private float initialPanY = 0f;
    private boolean panAnchorValid = false;
    private long lastStatsTime = 0;
    private long lastStatsBytes = 0;
    private long lastStatsRendered = 0;
    private long lastStatsDropped = 0;

    private final Runnable statsRunnable = new Runnable() {
        @Override
        public void run() {
            if (!statsVisible || session == null) {
                return;
            }
            ScrcpySession.StatsSnapshot snap = session.getStatsSnapshot();
            long now = SystemClock.uptimeMillis();
            if (lastStatsTime > 0) {
                long dt = now - lastStatsTime;
                if (dt > 0) {
                    long dBytes = Math.max(0L, snap.videoBytes - lastStatsBytes);
                    long dRendered = Math.max(0L, snap.framesRendered - lastStatsRendered);
                    long dDropped = Math.max(0L, snap.framesDropped - lastStatsDropped);
                    int fps = (int) Math.round((dRendered * 1000.0) / dt);
                    double mbps = (dBytes * 8.0) / (dt * 1000.0);
                    statsHud.setText(getString(R.string.mirror_stats_format, fps, mbps, dDropped));
                }
            }
            lastStatsTime = now;
            lastStatsBytes = snap.videoBytes;
            lastStatsRendered = snap.framesRendered;
            lastStatsDropped = snap.framesDropped;
            handler.postDelayed(this, 1000);
        }
    };

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = () -> {
        if (!clipboardSync || !connected || clipboardManager == null) {
            return;
        }
        ClipData clip = clipboardManager.getPrimaryClip();
        if (clip != null && clip.getItemCount() > 0) {
            CharSequence textSeq = clip.getItemAt(0).getText();
            if (textSeq != null) {
                String text = textSeq.toString();
                if (!text.isEmpty() && !text.equals(lastSyncedClipboard)) {
                    lastSyncedClipboard = text;
                    withControls(c -> c.sendSetClipboard(++clipboardSeq, text, false));
                }
            }
        }
    };

    private final BroadcastReceiver detachReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            UsbDevice detached = getUsbDevice(intent);
            UsbDevice currentUsb = target != null ? target.usbDevice : null;
            if (currentUsb == null || detached == null
                    || !currentUsb.getDeviceName().equals(detached.getDeviceName())) {
                return;
            }
            runOnUiThread(MirrorActivity.this::onUsbDetached);
        }
    };

    private final BroadcastReceiver usbPermissionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!ACTION_USB_PERMISSION_RECONNECT.equals(intent.getAction())) {
                return;
            }
            boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
            UsbDevice grantedDevice = getUsbDevice(intent);
            permissionRequested = false;
            appendLog(getString(granted
                    ? R.string.log_usb_permission_granted : R.string.log_usb_permission_denied));
            if (granted && grantedDevice != null) {
                target = ConnectionTarget.usb(grantedDevice);
                recovering = false;
                handler.removeCallbacks(recoveryPoll);
                appendLog(getString(R.string.log_opening_after_permission));
                startSession(surfaceView.getHolder().getSurface());
            } else {
                showUsbFailure();
            }
        }
    };

    private final Runnable recoveryPoll = new Runnable() {
        @Override
        public void run() {
            if (!recovering) {
                return;
            }
            UsbAdb.DeviceInfo found = findMatchingUsbDevice();
            if (found != null) {
                handler.removeCallbacks(this);
                if (usbManager != null && usbManager.hasPermission(found.device)) {
                    target = ConnectionTarget.usb(found.device);
                    appendLog(getString(R.string.log_sender_reconnected));
                    permissionRequested = false;
                    recovering = false;
                    startSession(surfaceView.getHolder().getSurface());
                } else if (!permissionRequested) {
                    permissionRequested = true;
                    requestUsbPermission(found.device);
                    handler.postDelayed(this, 800);
                } else {
                    handler.postDelayed(this, 800);
                }
                return;
            }
            if (SystemClock.uptimeMillis() >= recoveryDeadline) {
                recovering = false;
                showUsbFailure();
                return;
            }
            handler.postDelayed(this, 800);
        }
    };

    private final InputManager.InputDeviceListener inputDeviceListener =
            new InputManager.InputDeviceListener() {
                @Override
                public void onInputDeviceAdded(int deviceId) {
                    if (inputManager != null) {
                        gamepad.onInputDeviceAdded(inputManager.getInputDevice(deviceId));
                    }
                }

                @Override
                public void onInputDeviceRemoved(int deviceId) {
                    gamepad.onInputDeviceRemoved(deviceId);
                }

                @Override
                public void onInputDeviceChanged(int deviceId) {
                    if (inputManager != null) {
                        gamepad.onInputDeviceChanged(inputManager.getInputDevice(deviceId));
                    }
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mirror);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        target = resolveConnectionTarget(getIntent());
        prefs = getSharedPreferences(ScrcpyApp.PREFS, MODE_PRIVATE);
        wifiDiscoveryManager = new WifiDiscoveryManager(this);
        int maxSize = getIntent().getIntExtra(EXTRA_MAX_SIZE, 0);
        int bitrate = getIntent().getIntExtra(EXTRA_BITRATE, 8_000_000);
        boolean stayAwake = getIntent().getBooleanExtra(EXTRA_STAY_AWAKE, true);
        boolean audio = getIntent().getBooleanExtra(EXTRA_AUDIO, true);
        String videoCodec = getIntent().getStringExtra(EXTRA_VIDEO_CODEC);
        String audioCodec = getIntent().getStringExtra(EXTRA_AUDIO_CODEC);
        int maxFps = getIntent().getIntExtra(EXTRA_MAX_FPS, 60);
        boolean virtualDisplay = getIntent().getBooleanExtra(EXTRA_VIRTUAL_DISPLAY, false);
        turnScreenOff = getIntent().getBooleanExtra(EXTRA_TURN_SCREEN_OFF, false);
        powerOffOnClose = getIntent().getBooleanExtra(EXTRA_POWER_OFF_ON_CLOSE, false);
        clipboardSync = getIntent().getBooleanExtra(EXTRA_CLIPBOARD_SYNC, true);

        options = new ScrcpyOptions(maxSize, bitrate);
        options.stayAwake = stayAwake;
        options.audio = audio;
        options.powerOffOnClose = powerOffOnClose;
        options.clipboardAutosync = clipboardSync;
        if (videoCodec != null && !videoCodec.isEmpty()) {
            options.videoCodec = videoCodec;
        }
        if (audioCodec != null && !audioCodec.isEmpty()) {
            options.audioCodec = audioCodec;
        }
        options.maxFps = Math.max(15, Math.min(240, maxFps));
        if (virtualDisplay) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            options.newDisplay = org.scrcpyandroid.scrcpy.VirtualDisplaySpec.computeSpec(
                    dm.widthPixels, dm.heightPixels, dm.densityDpi, maxSize);
        }

        rootView = findViewById(R.id.root);
        menuButton = findViewById(R.id.button_menu);
        surfaceView = findViewById(R.id.surface_view);
        statusOverlay = findViewById(R.id.status_overlay);
        progress = findViewById(R.id.progress);
        statusText = findViewById(R.id.status_text);
        statusHint = findViewById(R.id.status_hint);
        cancelButton = findViewById(R.id.button_cancel);
        gamepadStatus = findViewById(R.id.gamepad_status);
        toolbar = findViewById(R.id.toolbar);
        toolbarScrim = findViewById(R.id.toolbar_scrim);

        buttonScreenPower = findViewById(R.id.button_screen_power);
        buttonMute = findViewById(R.id.button_mute);
        buttonPaste = findViewById(R.id.button_paste);
        buttonStats = findViewById(R.id.button_stats);
        buttonScaleMode = findViewById(R.id.button_scale_mode);
        buttonZoom = findViewById(R.id.button_zoom);
        buttonText = findViewById(R.id.button_text);
        buttonExitZoom = findViewById(R.id.button_exit_zoom);
        statsHud = findViewById(R.id.stats_hud);
        imeBar = findViewById(R.id.ime_bar);
        imeInput = findViewById(R.id.ime_input);
        buttonCloseIme = findViewById(R.id.button_close_ime);

        if (!options.audio) {
            buttonMute.setVisibility(View.GONE);
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
            Insets sbInsets = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
            Insets imeInsets = insets.getInsets(WindowInsetsCompat.Type.ime());
            safeLeft = sbInsets.left;
            safeTop = sbInsets.top;
            safeRight = sbInsets.right;
            safeBottom = sbInsets.bottom;
            int bottomOffset = Math.max(safeBottom, imeInsets.bottom);
            if (imeBar != null) {
                imeBar.setTranslationY(-bottomOffset);
            }
            applyWindowInsetsToUi();
            return insets;
        });
        rootView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int newW = right - left;
            int newH = bottom - top;
            int oldW = oldRight - oldLeft;
            int oldH = oldBottom - oldTop;
            if (newW != oldW || newH != oldH) {
                applyWindowInsetsToUi();
            }
        });

        toolbarScrim.setOnClickListener(v -> setToolbarVisible(false));
        toolbar.setOnClickListener(v -> setToolbarVisible(false));

        gamepad = new GamepadController();
        gamepad.setContext(this);
        gamepad.setAxisMode(getIntent().getStringExtra(EXTRA_GAMEPAD_MODE));
        int deadzonePct = getIntent().getIntExtra(EXTRA_GAMEPAD_DEADZONE, 4);
        boolean rumbleEnabled = getIntent().getBooleanExtra(EXTRA_GAMEPAD_RUMBLE, true);
        gamepad.setStickDeadzone(deadzonePct / 100f);
        gamepad.setRumbleEnabled(rumbleEnabled);
        gamepad.setListener(new GamepadController.Listener() {
            @Override
            public void onGamepadInfo(String info) {
                appendLog(info);
            }

            @Override
            public void onGamepadAttached(String name) {
                runOnUiThread(() -> Toast.makeText(MirrorActivity.this,
                        getString(R.string.gamepad_attached, name), Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onGamepadDetached() {
            }

            @Override
            public void onToolbarShortcut() {
                runOnUiThread(MirrorActivity.this::toggleToolbar);
            }

            @Override
            public void onActiveGamepadsChanged(int count, String primaryName) {
                runOnUiThread(() -> {
                    if (count <= 0) {
                        gamepadStatus.setText(R.string.gamepad_status_none);
                    } else if (count == 1) {
                        gamepadStatus.setText(getString(R.string.gamepad_status_on, primaryName));
                    } else {
                        gamepadStatus.setText(getString(R.string.gamepad_status_multi, count));
                    }
                });
            }
        });

        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        clipboardManager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);

        if (clipboardManager != null && clipboardSync) {
            clipboardManager.addPrimaryClipChangedListener(clipListener);
        }

        if (inputManager != null) {
            inputManager.registerInputDeviceListener(inputDeviceListener, null);
        }

        if (target == null) {
            Toast.makeText(this, R.string.no_device, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        if (target.type == ConnectionTarget.Type.USB) {
            ContextCompat.registerReceiver(this, detachReceiver,
                    new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            ContextCompat.registerReceiver(this, usbPermissionReceiver,
                    new IntentFilter(ACTION_USB_PERMISSION_RECONNECT),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            usbReceiversRegistered = true;
        }

        IntentFilter pipFilter = new IntentFilter();
        pipFilter.addAction(MirrorSessionService.ACTION_DISCONNECT);
        pipFilter.addAction(MirrorSessionService.ACTION_SESSION_DISCONNECTED);
        ContextCompat.registerReceiver(this, pipActionReceiver, pipFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
        pipReceiverRegistered = true;

        surfaceView.getHolder().addCallback(this);

        scaleGestureDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float scale = surfaceView.getZoomScale() * detector.getScaleFactor();
                surfaceView.setZoomAndPan(scale, surfaceView.getPanX(), surfaceView.getPanY());
                buttonExitZoom.setText(getString(R.string.mirror_zoom_exit, surfaceView.getZoomScale()));
                return true;
            }
        });

        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                surfaceView.resetZoom();
                buttonExitZoom.setText(getString(R.string.mirror_zoom_exit, surfaceView.getZoomScale()));
                return true;
            }
        });

        surfaceView.setOnTouchListener((v, event) -> {
            if (zoomMode) {
                scaleGestureDetector.onTouchEvent(event);
                gestureDetector.onTouchEvent(event);
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    initialPanX = event.getRawX() - surfaceView.getPanX();
                    initialPanY = event.getRawY() - surfaceView.getPanY();
                    panAnchorValid = true;
                } else if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
                    panAnchorValid = false;
                } else if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1
                        && !scaleGestureDetector.isInProgress()) {
                    if (!panAnchorValid) {
                        initialPanX = event.getRawX() - surfaceView.getPanX();
                        initialPanY = event.getRawY() - surfaceView.getPanY();
                        panAnchorValid = true;
                    } else {
                        float panX = event.getRawX() - initialPanX;
                        float panY = event.getRawY() - initialPanY;
                        surfaceView.setZoomAndPan(surfaceView.getZoomScale(), panX, panY);
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    panAnchorValid = false;
                }
                return true;
            }
            return onSurfaceTouch(v, event);
        });

        setupMenuButton(menuButton);
        cancelButton.setOnClickListener(v -> {
            stopRetryDiscovery();
            finish();
        });

        findViewById(R.id.button_back).setOnClickListener(v -> tapKey(KEYCODE_BACK_ANDROID));
        findViewById(R.id.button_home).setOnClickListener(v -> tapKey(KEYCODE_HOME_ANDROID));
        findViewById(R.id.button_recents).setOnClickListener(v -> tapKey(KEYCODE_APP_SWITCH_ANDROID));
        findViewById(R.id.button_rotate).setOnClickListener(v -> withControls(ControlWriter::sendRotateDevice));
        findViewById(R.id.button_vol_down).setOnClickListener(v -> tapKey(KEYCODE_VOLUME_DOWN_ANDROID));
        findViewById(R.id.button_vol_up).setOnClickListener(v -> tapKey(KEYCODE_VOLUME_UP_ANDROID));
        findViewById(R.id.button_power).setOnClickListener(v -> tapKey(KEYCODE_POWER_ANDROID));
        findViewById(R.id.button_notifications).setOnClickListener(v -> withControls(ControlWriter::sendExpandNotificationPanel));
        findViewById(R.id.button_pip).setOnClickListener(v -> enterPipMode());
        findViewById(R.id.button_launch_app).setOnClickListener(v -> showAppLauncherDialog());
        findViewById(R.id.button_exit).setOnClickListener(v -> finish());

        buttonScreenPower.setOnClickListener(v -> {
            senderScreenOff = !senderScreenOff;
            buttonScreenPower.setText(senderScreenOff ? R.string.mirror_screen_on : R.string.mirror_screen_off);
            withControls(c -> c.sendDisplayPower(!senderScreenOff));
        });

        buttonMute.setOnClickListener(v -> {
            audioMuted = !audioMuted;
            buttonMute.setText(audioMuted ? R.string.mirror_unmute : R.string.mirror_mute);
            ScrcpySession s = session;
            if (s != null) {
                s.setAudioMuted(audioMuted);
            }
        });

        buttonPaste.setOnClickListener(v -> {
            if (clipboardManager != null) {
                ClipData clip = clipboardManager.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence text = clip.getItemAt(0).getText();
                    if (text != null && !text.toString().isEmpty()) {
                        withControls(c -> c.sendSetClipboard(++clipboardSeq, text.toString(), true));
                        Toast.makeText(this, R.string.mirror_paste, Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });

        buttonStats.setOnClickListener(v -> {
            statsVisible = !statsVisible;
            statsHud.setVisibility(statsVisible ? View.VISIBLE : View.GONE);
            handler.removeCallbacks(statsRunnable);
            if (statsVisible) {
                lastStatsTime = 0;
                lastStatsBytes = 0;
                lastStatsRendered = 0;
                lastStatsDropped = 0;
                handler.post(statsRunnable);
            }
        });

        buttonScaleMode.setOnClickListener(v -> {
            AspectSurfaceView.ScaleMode nextMode = surfaceView.cycleScaleMode();
            exitZoomMode();
            int labelRes = R.string.mirror_scale_fit;
            if (nextMode == AspectSurfaceView.ScaleMode.FILL) {
                labelRes = R.string.mirror_scale_fill;
            } else if (nextMode == AspectSurfaceView.ScaleMode.STRETCH) {
                labelRes = R.string.mirror_scale_stretch;
            }
            buttonScaleMode.setText(labelRes);
        });

        buttonZoom.setOnClickListener(v -> {
            zoomMode = !zoomMode;
            if (zoomMode) {
                setToolbarVisible(false);
                buttonExitZoom.setVisibility(View.VISIBLE);
                buttonExitZoom.setText(getString(R.string.mirror_zoom_exit, surfaceView.getZoomScale()));
            } else {
                exitZoomMode();
            }
        });

        buttonExitZoom.setOnClickListener(v -> exitZoomMode());

        buttonText.setOnClickListener(v -> {
            setToolbarVisible(false);
            imeBar.setVisibility(View.VISIBLE);
            updatingIme = true;
            imeInput.setText(" ");
            imeInput.setSelection(1);
            updatingIme = false;
            imeInput.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(imeInput, InputMethodManager.SHOW_IMPLICIT);
            }
        });

        buttonCloseIme.setOnClickListener(v -> hideImeBar());

        imeInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (updatingIme) {
                    return;
                }
                updatingIme = true;
                String text = s.toString();
                if (text.isEmpty()) {
                    tapKey(KeyEvent.KEYCODE_DEL);
                    imeInput.setText(" ");
                    imeInput.setSelection(1);
                } else if (!text.startsWith(" ")) {
                    withControls(c -> c.sendText(text));
                    imeInput.setText(" ");
                    imeInput.setSelection(1);
                } else {
                    String added = text.substring(1);
                    if (!added.isEmpty()) {
                        withControls(c -> c.sendText(added));
                        imeInput.setText(" ");
                        imeInput.setSelection(1);
                    }
                }
                updatingIme = false;
            }
        });

        imeInput.setOnEditorActionListener((v, actionId, event) -> {
            tapKey(KeyEvent.KEYCODE_ENTER);
            return true;
        });

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (imeBar.getVisibility() == View.VISIBLE) {
                    hideImeBar();
                    return;
                }
                if (toolbarVisible) {
                    setToolbarVisible(false);
                    return;
                }
                tapKey(KEYCODE_BACK_ANDROID);
            }
        });
    }

    private void exitZoomMode() {
        zoomMode = false;
        surfaceView.resetZoom();
        buttonExitZoom.setVisibility(View.GONE);
    }

    private void hideImeBar() {
        imeBar.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(imeInput.getWindowToken(), 0);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    private void hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.hide(WindowInsetsCompat.Type.systemBars());
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    private void applyWindowInsetsToUi() {
        if (rootView == null || menuButton == null || isMenuDragging) {
            return;
        }
        int parentW = rootView.getWidth();
        int parentH = rootView.getHeight();
        if (parentW <= 0 || parentH <= 0) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int btnW = menuButton.getWidth() > 0 ? menuButton.getWidth() : Math.round(52 * density);
        int btnH = menuButton.getHeight() > 0 ? menuButton.getHeight() : Math.round(52 * density);
        int margin = Math.round(10 * density);

        boolean onEnd = prefs.getBoolean("menu_snap_end", false);
        float fraction = prefs.getFloat("menu_y_fraction", 0f);

        float targetX = FloatingMenuPosition.snappedX(onEnd, safeLeft, safeRight, parentW, btnW, margin);
        float targetY = FloatingMenuPosition.fractionToY(fraction, safeTop, safeBottom, parentH, btnH, margin);

        menuButton.setX(targetX);
        menuButton.setY(targetY);

        applyToolbarPadding(onEnd);
    }

    private void applyToolbarPadding(boolean menuOnEnd) {
        float density = getResources().getDisplayMetrics().density;
        if (toolbar != null) {
            int menuReserve = Math.round(70 * density);
            int edgePad = Math.round(8 * density);
            int paddingStart = menuOnEnd ? Math.max(safeLeft, edgePad) : Math.max(safeLeft + menuReserve, menuReserve);
            int paddingEnd = menuOnEnd ? Math.max(safeRight + menuReserve, menuReserve) : Math.max(safeRight, edgePad);
            int paddingTop = Math.max(safeTop, Math.round(20 * density));
            int paddingBottom = Math.round(8 * density);
            toolbar.setPadding(paddingStart, paddingTop, paddingEnd, paddingBottom);
        }
        if (statsHud != null && statsHud.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams lp =
                    (android.widget.FrameLayout.LayoutParams) statsHud.getLayoutParams();
            int hudPad = Math.round(12 * density);
            lp.topMargin = Math.max(safeTop, Math.round(24 * density));
            if (menuOnEnd) {
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                lp.setMarginStart(Math.max(safeLeft, hudPad));
                lp.setMarginEnd(0);
            } else {
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
                lp.setMarginStart(0);
                lp.setMarginEnd(Math.max(safeRight, hudPad));
            }
            statsHud.setLayoutParams(lp);
        }
        if (buttonExitZoom != null
                && buttonExitZoom.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams lp =
                    (android.widget.FrameLayout.LayoutParams) buttonExitZoom.getLayoutParams();
            lp.bottomMargin = safeBottom + Math.round(20 * density);
            buttonExitZoom.setLayoutParams(lp);
        }
    }

    private void setupMenuButton(View menuButton) {
        final float[] downX = new float[1];
        final float[] downY = new float[1];
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        menuButton.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = event.getRawX();
                    downY[0] = event.getRawY();
                    isMenuDragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - downX[0];
                    float dy = event.getRawY() - downY[0];
                    if (!isMenuDragging && (Math.hypot(dx, dy) > touchSlop)) {
                        isMenuDragging = true;
                    }
                    if (isMenuDragging && rootView != null) {
                        int parentW = rootView.getWidth();
                        int parentH = rootView.getHeight();
                        int btnW = v.getWidth();
                        int btnH = v.getHeight();
                        int margin = Math.round(10 * getResources().getDisplayMetrics().density);

                        float rawX = v.getX() + dx;
                        float rawY = v.getY() + dy;
                        downX[0] = event.getRawX();
                        downY[0] = event.getRawY();

                        float clampedX = FloatingMenuPosition.clampX(rawX, safeLeft, safeRight, parentW, btnW, margin);
                        float clampedY = FloatingMenuPosition.clampY(rawY, safeTop, safeBottom, parentH, btnH, margin);
                        v.setX(clampedX);
                        v.setY(clampedY);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (isMenuDragging && rootView != null) {
                        int parentW = rootView.getWidth();
                        int parentH = rootView.getHeight();
                        int btnW = v.getWidth();
                        int btnH = v.getHeight();
                        int margin = Math.round(10 * getResources().getDisplayMetrics().density);

                        boolean onEnd = FloatingMenuPosition.snapToEnd(v.getX(), safeLeft, safeRight, parentW, btnW);
                        float finalX = FloatingMenuPosition.snappedX(onEnd, safeLeft, safeRight, parentW, btnW, margin);
                        float finalY = FloatingMenuPosition.clampY(v.getY(), safeTop, safeBottom, parentH, btnH, margin);

                        v.animate().x(finalX).y(finalY).setDuration(150).start();

                        float fraction = FloatingMenuPosition.yToFraction(finalY, safeTop, safeBottom, parentH, btnH, margin);
                        prefs.edit()
                                .putBoolean("menu_snap_end", onEnd)
                                .putFloat("menu_y_fraction", fraction)
                                .apply();
                        applyToolbarPadding(onEnd);
                    } else if (!isMenuDragging) {
                        v.performClick();
                    }
                    isMenuDragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    isMenuDragging = false;
                    return true;
                default:
                    return false;
            }
        });
        menuButton.setOnClickListener(v -> toggleToolbar());
    }

    private void toggleToolbar() {
        setToolbarVisible(!toolbarVisible);
    }

    private void setToolbarVisible(boolean visible) {
        toolbarVisible = visible;
        toolbar.setVisibility(visible ? View.VISIBLE : View.GONE);
        toolbarScrim.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void dismissActiveDialog() {
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = null;
    }

    private void showAppLauncherDialog() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        ScrcpySession current = session;
        if (current == null || current.getControls() == null) {
            Toast.makeText(this, R.string.mirror_connecting, Toast.LENGTH_SHORT).show();
            return;
        }
        setToolbarVisible(false);
        dismissActiveDialog();

        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * density);
        android.widget.LinearLayout container = new android.widget.LinearLayout(this);
        container.setOrientation(android.widget.LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        EditText search = new EditText(this);
        search.setHint(R.string.launch_app_search_hint);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        container.addView(search);

        TextView statusView = new TextView(this);
        statusView.setText(R.string.launch_app_loading);
        statusView.setPadding(0, pad / 2, 0, pad / 2);
        container.addView(statusView);

        android.widget.ListView listView = new android.widget.ListView(this);
        listView.setVisibility(View.GONE);
        container.addView(listView, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                Math.round(320 * density)));

        final java.util.List<ScrcpySession.RemoteApp> allApps = new java.util.ArrayList<>();
        final java.util.List<ScrcpySession.RemoteApp> filteredApps = new java.util.ArrayList<>();
        android.widget.ArrayAdapter<ScrcpySession.RemoteApp> adapter = new android.widget.ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, filteredApps);
        listView.setAdapter(adapter);

        Runnable applyFilter = () -> {
            String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            filteredApps.clear();
            for (ScrcpySession.RemoteApp app : allApps) {
                if (query.isEmpty()
                        || app.name.toLowerCase(java.util.Locale.ROOT).contains(query)
                        || app.packageName.toLowerCase(java.util.Locale.ROOT).contains(query)) {
                    filteredApps.add(app);
                }
            }
            adapter.notifyDataSetChanged();
            if (filteredApps.isEmpty()) {
                statusView.setText(R.string.launch_app_empty);
                statusView.setVisibility(View.VISIBLE);
                listView.setVisibility(View.GONE);
            } else {
                statusView.setVisibility(View.GONE);
                listView.setVisibility(View.VISIBLE);
            }
        };

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (!allApps.isEmpty()) {
                    applyFilter.run();
                }
            }
        });

        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.launch_app_title)
                .setView(container)
                .setNegativeButton(R.string.cancel, null)
                .create();
        activeDialog.setOnDismissListener(dialog -> {
            if (activeDialog == dialog) {
                activeDialog = null;
            }
        });
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < filteredApps.size()) {
                ScrcpySession.RemoteApp chosen = filteredApps.get(position);
                ScrcpySession active = session;
                if (active != null) {
                    active.startRemoteApp(chosen.packageName);
                }
                dismissActiveDialog();
            }
        });
        activeDialog.show();

        final androidx.appcompat.app.AlertDialog dialogRef = activeDialog;
        current.listRemoteApps(apps -> {
            if (isFinishing() || isDestroyed() || activeDialog != dialogRef) {
                return;
            }
            allApps.clear();
            allApps.addAll(apps);
            allApps.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            applyFilter.run();
        });
    }

    private void withControls(ControlAction action) {
        ScrcpySession current = session;
        ControlWriter controls = current == null ? null : current.getControls();
        if (controls == null) {
            Toast.makeText(this, R.string.mirror_connecting, Toast.LENGTH_SHORT).show();
            return;
        }
        action.run(controls);
    }

    private void tapKey(int keycode) {
        withControls(controls -> {
            controls.sendKeycode(keycode, ControlWriter.ACTION_DOWN, 0, 0);
            controls.sendKeycode(keycode, ControlWriter.ACTION_UP, 0, 0);
        });
    }

    private boolean onSurfaceTouch(View view, MotionEvent event) {
        ScrcpySession current = session;
        ControlWriter controls = current == null ? null : current.getControls();
        int width = videoWidth;
        int height = videoHeight;
        if (controls == null || width <= 0 || height <= 0) {
            return true;
        }
        int viewWidth = view.getWidth();
        int viewHeight = view.getHeight();
        if (viewWidth <= 0 || viewHeight <= 0) {
            return true;
        }

        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                int index = event.getActionIndex();
                sendTouch(controls, event, index, ControlWriter.ACTION_DOWN, true,
                        width, height, viewWidth, viewHeight);
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                int index = event.getActionIndex();
                sendTouch(controls, event, index, ControlWriter.ACTION_POINTER_DOWN, true,
                        width, height, viewWidth, viewHeight);
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < event.getPointerCount(); i++) {
                    sendTouch(controls, event, i, ControlWriter.ACTION_MOVE, true,
                            width, height, viewWidth, viewHeight);
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                int index = event.getActionIndex();
                sendTouch(controls, event, index, ControlWriter.ACTION_POINTER_UP, false,
                        width, height, viewWidth, viewHeight);
                break;
            }
            case MotionEvent.ACTION_UP: {
                int index = event.getActionIndex();
                sendTouch(controls, event, index, ControlWriter.ACTION_UP, false,
                        width, height, viewWidth, viewHeight);
                break;
            }
            case MotionEvent.ACTION_CANCEL: {
                for (int i = 0; i < event.getPointerCount(); i++) {
                    sendTouch(controls, event, i, ControlWriter.ACTION_CANCEL, false,
                            width, height, viewWidth, viewHeight);
                }
                break;
            }
            default:
                break;
        }
        return true;
    }

    private void sendTouch(ControlWriter controls, MotionEvent event, int index, int action,
                           boolean down, int width, int height, int viewWidth, int viewHeight) {
        float scaleX = (float) width / viewWidth;
        float scaleY = (float) height / viewHeight;
        int x = Math.round(event.getX(index) * scaleX);
        int y = Math.round(event.getY(index) * scaleY);
        x = Math.max(0, Math.min(width - 1, x));
        y = Math.max(0, Math.min(height - 1, y));
        long pointerId = event.getPointerId(index);
        controls.sendTouch(action, pointerId, x, y, width, height, down ? 1f : 0f, 0, 0);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyDown(keyCode, event);
        }
        if (keyCode == KeyEvent.KEYCODE_POWER) {
            return super.onKeyDown(keyCode, event);
        }
        if (session != null && session.getControls() != null) {
            session.getControls().sendKeycode(keyCode, ControlWriter.ACTION_DOWN,
                    event.getRepeatCount(), event.getMetaState());
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_POWER) {
            return super.onKeyUp(keyCode, event);
        }
        if (session != null && session.getControls() != null) {
            session.getControls().sendKeycode(keyCode, ControlWriter.ACTION_UP, 0, event.getMetaState());
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (gamepad != null && gamepad.handleKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (gamepad != null && gamepad.handleMotionEvent(event)) {
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private android.app.PictureInPictureParams buildPipParams(boolean autoEnter) {
        int[] r = PipHelper.clampAspectRatio(videoWidth, videoHeight);
        android.app.PictureInPictureParams.Builder builder = new android.app.PictureInPictureParams.Builder();
        try {
            builder.setAspectRatio(new android.util.Rational(r[0], r[1]));
        } catch (IllegalArgumentException ignored) {
        }
        if (surfaceView != null) {
            android.graphics.Rect sourceRect = new android.graphics.Rect();
            if (surfaceView.getGlobalVisibleRect(sourceRect) && !sourceRect.isEmpty()) {
                builder.setSourceRectHint(sourceRect);
            }
        }
        Intent discIntent = new Intent(MirrorSessionService.ACTION_DISCONNECT).setPackage(getPackageName());
        PendingIntent discPi = PendingIntent.getBroadcast(
                this, 10, discIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        android.app.RemoteAction discAction = new android.app.RemoteAction(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_close),
                getString(R.string.notif_action_disconnect),
                getString(R.string.notif_action_disconnect),
                discPi);
        builder.setActions(java.util.Collections.singletonList(discAction));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter);
        }
        return builder.build();
    }

    private void updatePipParams(boolean autoEnter) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            return;
        }
        try {
            setPictureInPictureParams(buildPipParams(autoEnter));
        } catch (IllegalStateException | UnsupportedOperationException ignored) {
        }
    }

    public void enterPipMode() {
        if (!connected || isFinishing() || isDestroyed()) {
            return;
        }
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            return;
        }
        try {
            enterPictureInPictureMode(buildPipParams(true));
        } catch (IllegalStateException | UnsupportedOperationException ignored) {
        }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && connected && !isFinishing()) {
            enterPipMode();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isInPictureInPictureMode()) {
            stopSession(true);
            finish();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (isInPictureInPictureMode) {
            setToolbarVisible(false);
            if (menuButton != null) {
                menuButton.setVisibility(View.GONE);
            }
            toolbarScrim.setVisibility(View.GONE);
            statusOverlay.setVisibility(View.GONE);
        } else {
            if (menuButton != null) {
                menuButton.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    public void surfaceCreated(@NonNull SurfaceHolder holder) {
        if (session != null) {
            session.updateSurface(holder.getSurface());
        } else {
            startSession(holder.getSurface());
        }
    }

    @Override
    public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        handler.removeCallbacks(recoveryPoll);
        handler.removeCallbacks(statsRunnable);
        recovering = false;
        if (isFinishing() || !isInPictureInPictureMode()) {
            stopSession(true);
        }
    }

    private void startSession(Surface surface) {
        if (session != null || surface == null || !surface.isValid()) {
            return;
        }
        appendLog(getString(R.string.log_starting_session));
        errorDialogShown = false;
        connected = false;
        setToolbarVisible(false);
        statusOverlay.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        statusHint.setVisibility(View.GONE);
        statusText.setText(R.string.mirror_connecting);
        cancelButton.setText(R.string.cancel);

        session = new ScrcpySession();
        ScrcpySession.Listener sessionListener = new ScrcpySession.Listener() {
            @Override
            public void onUhidOutput(int id, byte[] data) {
                if (gamepad != null) {
                    gamepad.handleUhidOutput(id, data);
                }
            }

            @Override
            public void onTargetChanged(ConnectionTarget newTarget) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && newTarget != null) {
                        target = newTarget;
                    }
                });
            }

            @Override
            public void onStage(String stage) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    statusOverlay.setVisibility(connected ? View.GONE : View.VISIBLE);
                    statusText.setText(stage);
                });
            }

            @Override
            public void onAuthRequired() {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    statusOverlay.setVisibility(View.VISIBLE);
                    statusHint.setText(target != null && target.isWifi()
                            ? R.string.mirror_auth_wifi : R.string.mirror_auth);
                    statusHint.setVisibility(View.VISIBLE);
                    statusText.setText(R.string.mirror_waiting_auth);
                });
            }

            @Override
            public void onLog(String line) {
                appendLog(line);
            }

            @Override
            public void onVideoSize(int width, int height) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    videoWidth = width;
                    videoHeight = height;
                    surfaceView.setVideoSize(width, height);
                    if (connected) {
                        updatePipParams(true);
                    }
                });
            }

            @Override
            public void onConnected(String deviceName) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    connected = true;
                    connectedSenderName = (deviceName != null && !deviceName.trim().isEmpty())
                            ? deviceName : (target != null && target.displayName != null
                            ? target.displayName : getString(R.string.app_name));
                    recovering = false;
                    recoveryAttempts = 0;
                    usbErrorShown = false;
                    handler.removeCallbacks(recoveryPoll);
                    statusOverlay.setVisibility(View.GONE);
                    if (session != null) {
                        gamepad.setControls(session.getControls());
                        gamepad.attachIfGamepadPresent(MirrorActivity.this);
                        startAndBindSessionService(session, connectedSenderName);
                        session.setAudioMuted(audioMuted);
                        if (turnScreenOff) {
                            senderScreenOff = true;
                            buttonScreenPower.setText(R.string.mirror_screen_on);
                            withControls(c -> c.sendDisplayPower(false));
                        } else {
                            senderScreenOff = false;
                            buttonScreenPower.setText(R.string.mirror_screen_off);
                        }
                        if (statsVisible) {
                            handler.removeCallbacks(statsRunnable);
                            lastStatsTime = 0;
                            lastStatsBytes = 0;
                            lastStatsRendered = 0;
                            lastStatsDropped = 0;
                            handler.post(statsRunnable);
                        }
                    }
                    updatePipParams(true);
                    if (getIntent().getBooleanExtra(EXTRA_TEST_GAMEPAD, false) && isDebuggable()) {
                        gamepad.sendDebugState();
                    }
                    Toast.makeText(MirrorActivity.this,
                            getString(R.string.mirror_connected, deviceName), Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    showError(message);
                });
            }

            @Override
            public void onRemoteClipboard(String text) {
                runOnUiThread(() -> {
                    if (clipboardSync && text != null && !text.equals(lastSyncedClipboard) && clipboardManager != null) {
                        lastSyncedClipboard = text;
                        try {
                            clipboardManager.setPrimaryClip(ClipData.newPlainText("scrcpy", text));
                        } catch (Exception ignored) {}
                    }
                });
            }
        };
        session.start(this, target, options, surface, sessionListener);
    }

    private void onUsbDetached() {
        android.util.Log.w("ScrcpyUSB", "USB detached while mirroring");
        appendLog(getString(R.string.log_usb_detached));
        if (recovering) {
            return;
        }
        stopSession();
        recoveryAttempts++;
        if (recoveryAttempts > 3) {
            showUsbFailure();
            return;
        }
        beginRecovery();
    }

    private void beginRecovery() {
        recovering = true;
        permissionRequested = false;
        recoveryDeadline = SystemClock.uptimeMillis() + 15_000;
        setToolbarVisible(false);
        statusOverlay.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        statusText.setText(R.string.usb_lost_title);
        statusHint.setText(R.string.usb_waiting);
        statusHint.setVisibility(View.VISIBLE);
        cancelButton.setText(R.string.close);
        handler.removeCallbacks(recoveryPoll);
        appendLog(getString(R.string.log_waiting_sender));
        handler.postDelayed(recoveryPoll, 1500);
    }

    private UsbAdb.DeviceInfo findMatchingUsbDevice() {
        if (usbManager == null) {
            return null;
        }
        List<UsbAdb.DeviceInfo> devices = UsbAdb.findAdbDevices(usbManager);
        if (devices.isEmpty()) {
            return null;
        }
        UsbDevice currentUsb = target != null ? target.usbDevice : null;
        if (currentUsb == null) {
            return devices.get(0);
        }
        for (UsbAdb.DeviceInfo info : devices) {
            if (info.device.getVendorId() == currentUsb.getVendorId()
                    && info.device.getProductId() == currentUsb.getProductId()) {
                return info;
            }
        }
        return devices.size() == 1 ? devices.get(0) : null;
    }

    private void requestUsbPermission(UsbDevice usbDevice) {
        if (usbManager == null) {
            showUsbFailure();
            return;
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags |= PendingIntent.FLAG_MUTABLE;
        }
        Intent intent = new Intent(ACTION_USB_PERMISSION_RECONNECT).setPackage(getPackageName());
        PendingIntent pi = PendingIntent.getBroadcast(this, 1, intent, flags);
        usbManager.requestPermission(usbDevice, pi);
        statusText.setText(R.string.usb_permission_waiting);
    }

    private void showUsbFailure() {
        appendLog(getString(R.string.log_usb_recovery_failed));
        recovering = false;
        permissionRequested = false;
        handler.removeCallbacks(recoveryPoll);
        statusOverlay.setVisibility(View.VISIBLE);
        progress.setVisibility(View.GONE);
        statusText.setText(R.string.usb_lost_title);
        statusHint.setText(R.string.usb_lost_help);
        statusHint.setVisibility(View.VISIBLE);
        cancelButton.setText(R.string.close);
        if (usbErrorShown || isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialog();
        usbErrorShown = true;
        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.usb_lost_title)
                .setMessage(R.string.usb_lost_help)
                .setPositiveButton(R.string.retry, (dialog, which) -> {
                    usbErrorShown = false;
                    recoveryAttempts = 0;
                    beginRecovery();
                })
                .setNegativeButton(R.string.close, (dialog, which) -> finish())
                .create();
        activeDialog.setOnDismissListener(dialog -> {
            usbErrorShown = false;
            if (activeDialog == dialog) {
                activeDialog = null;
            }
        });
        activeDialog.show();
    }


    private void stopSession() {
        stopSession(false);
    }

    private void startAndBindSessionService(ScrcpySession active, String senderName) {
        Intent serviceIntent = new Intent(this, MirrorSessionService.class);
        try {
            ContextCompat.startForegroundService(this, serviceIntent);
        } catch (RuntimeException ignored) {
        }
        if (!serviceBound) {
            serviceBound = bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);
        }
        if (sessionService != null) {
            sessionService.setSession(active, senderName);
        }
    }

    private void stopAndUnbindSessionService() {
        if (sessionService != null) {
            sessionService.setSession(null, null);
            sessionService = null;
        }
        if (serviceBound) {
            try {
                unbindService(serviceConnection);
            } catch (IllegalArgumentException ignored) {
            }
            serviceBound = false;
        }
        stopService(new Intent(this, MirrorSessionService.class));
    }

    private void stopSession(boolean stopVideoSynchronously) {
        if (gamepad != null) {
            gamepad.detach();
            gamepad.setControls(null);
        }
        ScrcpySession current = session;
        session = null;
        if (current != null) {
            if (stopVideoSynchronously) {
                current.stopVideoNow(SURFACE_RELEASE_TIMEOUT_MS);
            }
            current.stop();
        }
        stopAndUnbindSessionService();
        connected = false;
        updatePipParams(false);
    }

    private void showError(String message) {
        stopSession();
        stopRetryDiscovery();
        statusOverlay.setVisibility(View.VISIBLE);
        progress.setVisibility(View.GONE);
        statusText.setText(R.string.mirror_error);
        statusHint.setText(message);
        statusHint.setVisibility(View.VISIBLE);
        cancelButton.setText(R.string.close);
        appendLog("ERROR: " + message);
        if (errorDialogShown || isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialog();
        errorDialogShown = true;
        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.mirror_error)
                .setMessage(message)
                .setPositiveButton(R.string.retry, (dialog, which) -> {
                    errorDialogShown = false;
                    if (target != null && target.type == ConnectionTarget.Type.TLS) {
                        statusOverlay.setVisibility(View.VISIBLE);
                        progress.setVisibility(View.VISIBLE);
                        statusText.setText(R.string.wifi_retrying_discover);
                        statusHint.setVisibility(View.GONE);
                        cancelButton.setText(R.string.cancel);

                        stopRetryDiscovery();
                        retryDiscoveryRunning = true;
                        SavedSendersStore savedStore = new SavedSendersStore(MirrorActivity.this);
                        SavedSender savedSender = target.savedSenderId != null
                                ? savedStore.findById(target.savedSenderId)
                                : null;
                        String expectedMdnsName = savedSender != null ? savedSender.mdnsServiceName : null;
                        wifiDiscoveryManager.startDiscovery((connectServices, pairingServices) -> {
                            if (!retryDiscoveryRunning) {
                                return;
                            }
                            for (DiscoveredService svc : connectServices) {
                                boolean matchesService = (expectedMdnsName != null && expectedMdnsName.equals(svc.serviceName))
                                        || (target.savedSenderId != null && target.savedSenderId.equals(svc.serviceName))
                                        || (target.host != null && target.host.equals(svc.host));
                                if (matchesService && svc.port > 0) {
                                    stopRetryDiscovery();
                                    target = ConnectionTarget.tls(svc.host, svc.port, target.savedSenderId, target.displayName, target.enableQuickReconnect);
                                    if (savedSender != null) {
                                        savedStore.upsert(savedSender.withUpdatedConnection(
                                                savedSender.displayName,
                                                svc.serviceName,
                                                svc.host,
                                                savedSender.lastTcpPort,
                                                svc.port,
                                                savedSender.mode,
                                                System.currentTimeMillis()));
                                    }
                                    runOnUiThread(() -> {
                                        if (isFinishing() || isDestroyed()) {
                                            return;
                                        }
                                        startSession(surfaceView.getHolder().getSurface());
                                    });
                                    return;
                                }
                            }
                        });

                        retryDiscoveryTimeoutRunnable = () -> {
                            if (!retryDiscoveryRunning || isFinishing() || isDestroyed()) {
                                return;
                            }
                            stopRetryDiscovery();
                            startSession(surfaceView.getHolder().getSurface());
                        };
                        handler.postDelayed(retryDiscoveryTimeoutRunnable, 2500);
                    } else {
                        startSession(surfaceView.getHolder().getSurface());
                    }
                })
                .setNegativeButton(R.string.close, (dialog, which) -> finish())
                .create();
        activeDialog.setOnDismissListener(dialog -> {
            errorDialogShown = false;
            if (activeDialog == dialog) {
                activeDialog = null;
            }
        });
        activeDialog.show();
    }

    private void stopRetryDiscovery() {
        if (retryDiscoveryTimeoutRunnable != null) {
            handler.removeCallbacks(retryDiscoveryTimeoutRunnable);
            retryDiscoveryTimeoutRunnable = null;
        }
        if (retryDiscoveryRunning && wifiDiscoveryManager != null) {
            wifiDiscoveryManager.stopDiscovery();
            retryDiscoveryRunning = false;
        }
    }

    private void appendLog(String line) {
        android.util.Log.d("ScrcpyUSB", line);
    }

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        if (pipReceiverRegistered) {
            try {
                unregisterReceiver(pipActionReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            pipReceiverRegistered = false;
        }
        if (clipboardManager != null && clipListener != null) {
            try {
                clipboardManager.removePrimaryClipChangedListener(clipListener);
            } catch (Exception ignored) {
            }
        }
        stopRetryDiscovery();
        if (usbReceiversRegistered) {
            try {
                unregisterReceiver(detachReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            try {
                unregisterReceiver(usbPermissionReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            usbReceiversRegistered = false;
        }
        handler.removeCallbacksAndMessages(null);
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(inputDeviceListener);
        }
        stopSession();
        super.onDestroy();
    }

    private boolean isDebuggable() {
        return (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    private ConnectionTarget resolveConnectionTarget(Intent intent) {
        ConnectionTarget explicit = getParcelableExtraCompat(
                intent, EXTRA_TARGET, ConnectionTarget.class);
        if (explicit != null && explicit.isValid()) {
            return explicit;
        }
        UsbDevice legacyDevice = getParcelableExtraCompat(
                intent, EXTRA_DEVICE, UsbDevice.class);
        if (legacyDevice != null) {
            return ConnectionTarget.usb(legacyDevice);
        }
        if (isDebuggable()) {
            String tcpHost = intent.getStringExtra(EXTRA_TCP_HOST);
            int tcpPort = intent.getIntExtra(EXTRA_TCP_PORT, 0);
            if (tcpHost != null && !tcpHost.trim().isEmpty() && tcpPort >= 1 && tcpPort <= 65535) {
                return ConnectionTarget.tcp(tcpHost, tcpPort, null, null);
            }
        }
        return null;
    }

    private UsbDevice getUsbDevice(Intent intent) {
        return getParcelableExtraCompat(intent, UsbManager.EXTRA_DEVICE, UsbDevice.class);
    }

    @SuppressWarnings("deprecation")
    private <T extends android.os.Parcelable> T getParcelableExtraCompat(
            Intent intent, String key, Class<T> clazz) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(key, clazz);
        }
        return clazz.cast(intent.getParcelableExtra(key));
    }

    private interface ControlAction {
        void run(ControlWriter controls);
    }
}
