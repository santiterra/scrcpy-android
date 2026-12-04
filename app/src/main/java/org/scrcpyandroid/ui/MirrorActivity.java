package org.scrcpyandroid.ui;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.hardware.input.InputManager;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.text.InputType;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.scrcpyandroid.R;
import org.scrcpyandroid.adb.ConnectionTarget;
import org.scrcpyandroid.adb.UsbAdb;
import org.scrcpyandroid.scrcpy.ControlWriter;
import org.scrcpyandroid.scrcpy.GamepadController;
import org.scrcpyandroid.scrcpy.MirrorSessionService;
import org.scrcpyandroid.scrcpy.ScrcpyOptions;
import org.scrcpyandroid.scrcpy.ScrcpySession;

import java.util.List;

@android.annotation.SuppressLint("ClickableViewAccessibility")
public class MirrorActivity extends AppCompatActivity implements SurfaceHolder.Callback {

    public static final String EXTRA_TARGET = "connection_target";
    public static final String EXTRA_DEVICE = "device";
    public static final String EXTRA_MAX_SIZE = "max_size";
    public static final String EXTRA_BITRATE = "bitrate";
    public static final String EXTRA_STAY_AWAKE = "stay_awake";
    public static final String EXTRA_AUDIO = "audio";
    public static final String EXTRA_TCP_HOST = "tcp_host";
    public static final String EXTRA_TCP_PORT = "tcp_port";
    public static final String EXTRA_TEST_GAMEPAD = "test_gamepad";
    public static final String EXTRA_GAMEPAD_MODE = "gamepad_mode";

    private static final int KEYCODE_BACK_ANDROID = 4;
    private static final int KEYCODE_HOME_ANDROID = 3;
    private static final int KEYCODE_APP_SWITCH_ANDROID = 187;
    private static final int KEYCODE_POWER_ANDROID = 26;
    private static final int KEYCODE_VOLUME_UP_ANDROID = 24;
    private static final int KEYCODE_VOLUME_DOWN_ANDROID = 25;
    private static final String ACTION_USB_PERMISSION_RECONNECT = "org.scrcpyandroid.USB_PERMISSION_RECONNECT";
    /** Max UI-thread wait in surfaceDestroyed for the codec to release the Surface. */
    private static final long SURFACE_RELEASE_TIMEOUT_MS = 500;

    private AspectSurfaceView surfaceView;
    private View statusOverlay;
    private ProgressBar progress;
    private TextView statusText;
    private TextView statusHint;
    private TextView cancelButton;
    private TextView gamepadStatus;
    private View toolbar;
    private View toolbarScrim;
    private View menuButton;

    private GamepadController gamepad;
    private InputManager inputManager;
    private UsbManager usbManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean permissionRequested;
    private boolean recovering;
    private boolean usbErrorShown;
    private int recoveryAttempts;
    private long recoveryDeadline;

    private ScrcpySession session;
    private ConnectionTarget target;
    private androidx.appcompat.app.AlertDialog activeDialog;
    private boolean usbReceiversRegistered;
    private ScrcpyOptions options;
    private volatile int videoWidth;
    private volatile int videoHeight;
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
            if (granted) {
                appendLog(getString(R.string.log_opening_after_permission));
            }
            if (granted && grantedDevice != null) {
                target = ConnectionTarget.usb(grantedDevice);
                recovering = false;
                handler.removeCallbacks(recoveryPoll);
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
                    // A controller can re-enumerate (BT -> USB hub) with new
                    // axis ranges; recompute the layout so the sticks work.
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
        int maxSize = getIntent().getIntExtra(EXTRA_MAX_SIZE, 0);
        int bitrate = getIntent().getIntExtra(EXTRA_BITRATE, 8_000_000);
        boolean stayAwake = getIntent().getBooleanExtra(EXTRA_STAY_AWAKE, true);
        boolean audio = getIntent().getBooleanExtra(EXTRA_AUDIO, true);
        options = new ScrcpyOptions(maxSize, bitrate);
        options.stayAwake = stayAwake;
        options.audio = audio;

        surfaceView = findViewById(R.id.surface_view);
        statusOverlay = findViewById(R.id.status_overlay);
        progress = findViewById(R.id.progress);
        statusText = findViewById(R.id.status_text);
        statusHint = findViewById(R.id.status_hint);
        cancelButton = findViewById(R.id.button_cancel);
        gamepadStatus = findViewById(R.id.gamepad_status);
        toolbar = findViewById(R.id.toolbar);
        toolbarScrim = findViewById(R.id.toolbar_scrim);
        toolbarScrim.setOnClickListener(v -> setToolbarVisible(false));
        toolbar.setOnClickListener(v -> setToolbarVisible(false));

        gamepad = new GamepadController();
        gamepad.setContext(this);
        gamepad.setAxisMode(getIntent().getStringExtra(EXTRA_GAMEPAD_MODE));
        gamepad.setListener(new GamepadController.Listener() {
            @Override
            public void onGamepadInfo(String info) {
                appendLog(info);
            }

            @Override
            public void onGamepadAttached(String name) {
                runOnUiThread(() -> {
                    gamepadStatus.setText(getString(R.string.gamepad_status_on, name));
                    Toast.makeText(MirrorActivity.this,
                            getString(R.string.gamepad_attached, name), Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onGamepadDetached() {
                runOnUiThread(() -> gamepadStatus.setText(R.string.gamepad_status_none));
            }
        });
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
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
        surfaceView.setOnTouchListener(this::onSurfaceTouch);

        menuButton = findViewById(R.id.button_menu);
        menuButton.setOnClickListener(v -> toggleToolbar());
        cancelButton.setOnClickListener(v -> finish());

        findViewById(R.id.button_back).setOnClickListener(v -> tapKey(KEYCODE_BACK_ANDROID));
        findViewById(R.id.button_home).setOnClickListener(v -> tapKey(KEYCODE_HOME_ANDROID));
        findViewById(R.id.button_recents).setOnClickListener(v -> tapKey(KEYCODE_APP_SWITCH_ANDROID));
        findViewById(R.id.button_rotate).setOnClickListener(v -> withControls(ControlWriter::sendRotateDevice));
        findViewById(R.id.button_vol_down).setOnClickListener(v -> tapKey(KEYCODE_VOLUME_DOWN_ANDROID));
        findViewById(R.id.button_vol_up).setOnClickListener(v -> tapKey(KEYCODE_VOLUME_UP_ANDROID));
        findViewById(R.id.button_power).setOnClickListener(v -> tapKey(KEYCODE_POWER_ANDROID));
        findViewById(R.id.button_notifications).setOnClickListener(v -> withControls(ControlWriter::sendExpandNotificationPanel));
        findViewById(R.id.button_text).setOnClickListener(v -> showTextDialog());
        findViewById(R.id.button_pip).setOnClickListener(v -> enterPipMode());
        findViewById(R.id.button_exit).setOnClickListener(v -> finish());

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (toolbarVisible) {
                    setToolbarVisible(false);
                    return;
                }
                tapKey(KEYCODE_BACK_ANDROID);
            }
        });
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

    private void showTextDialog() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        dismissActiveDialog();
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint(R.string.mirror_text);
        activeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.send_text_title)
                .setView(input)
                .setPositiveButton(R.string.send, (dialog, which) -> {
                    String text = input.getText().toString();
                    if (!text.isEmpty()) {
                        withControls(c -> c.sendText(text));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        activeDialog.setOnDismissListener(dialog -> {
            if (activeDialog == dialog) {
                activeDialog = null;
            }
        });
        activeDialog.show();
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
    public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
        // No-op: the decoder renders to the surface directly.
    }

    @Override
    public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        handler.removeCallbacks(recoveryPoll);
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
        // The device re-enumerated with different IDs (rare hub case).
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
                    startSession(surfaceView.getHolder().getSurface());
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
    private <T extends Parcelable> T getParcelableExtraCompat(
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
