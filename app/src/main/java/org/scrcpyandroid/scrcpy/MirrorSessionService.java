package org.scrcpyandroid.scrcpy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import org.scrcpyandroid.R;
import org.scrcpyandroid.ui.MirrorActivity;

public class MirrorSessionService extends Service {

    public static final String ACTION_DISCONNECT = "org.scrcpyandroid.action.DISCONNECT";
    public static final String ACTION_TOGGLE_SCREEN = "org.scrcpyandroid.action.TOGGLE_SCREEN";
    public static final String ACTION_SESSION_DISCONNECTED = "org.scrcpyandroid.action.SESSION_DISCONNECTED";

    private static final String CHANNEL_ID = "mirror_session";
    private static final int NOTIF_ID = 101;

    private final IBinder binder = new LocalBinder();
    private ScrcpySession activeSession;
    private String senderName = "";
    private boolean senderScreenOff;

    private final BroadcastReceiver actionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_DISCONNECT.equals(action)) {
                if (activeSession != null) {
                    activeSession.stop();
                }
                Intent discIntent = new Intent(ACTION_SESSION_DISCONNECTED);
                discIntent.setPackage(getPackageName());
                sendBroadcast(discIntent);
                stopSelf();
            } else if (ACTION_TOGGLE_SCREEN.equals(action)) {
                ScrcpySession s = activeSession;
                ControlWriter cw = s != null ? s.getControls() : null;
                if (cw != null) {
                    senderScreenOff = !senderScreenOff;
                    cw.sendDisplayPower(!senderScreenOff);
                    updateNotification();
                }
            }
        }
    };

    public class LocalBinder extends Binder {
        public MirrorSessionService getService() {
            return MirrorSessionService.this;
        }
    }

    public void setSession(ScrcpySession session, String name) {
        this.activeSession = session;
        this.senderScreenOff = false;
        if (name != null) {
            this.senderName = name;
        }
        if (session != null) {
            updateNotification();
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_DISCONNECT);
        filter.addAction(ACTION_TOGGLE_SCREEN);
        ContextCompat.registerReceiver(this, actionReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notification = buildNotification(senderName);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(NOTIF_ID, notification);
            }
        } catch (SecurityException | IllegalStateException e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(actionReceiver);
        } catch (Throwable t) {
            // ignored
        }
        super.onDestroy();
    }

    private void createNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_mirror_channel),
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription(getString(R.string.notif_mirror_channel_desc));
            manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String name) {
        Intent contentIntent = new Intent(this, MirrorActivity.class);
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, contentIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent discIntent = new Intent(ACTION_DISCONNECT).setPackage(getPackageName());
        PendingIntent discPi = PendingIntent.getBroadcast(
                this, 1, discIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent screenIntent = new Intent(ACTION_TOGGLE_SCREEN).setPackage(getPackageName());
        PendingIntent screenPi = PendingIntent.getBroadcast(
                this, 2, screenIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String displayName = (name == null || name.isEmpty()) ? getString(R.string.app_name) : name;
        String title = getString(R.string.notif_mirror_title);
        String text = getString(R.string.notif_mirror_text, displayName);

        int screenActionLabel = senderScreenOff
                ? R.string.notif_action_screen_on
                : R.string.notif_action_screen_off;
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_usb)
                .setContentIntent(contentPi)
                .setOngoing(true)
                .addAction(R.drawable.ic_close, getString(R.string.notif_action_disconnect), discPi)
                .addAction(R.drawable.ic_settings, getString(screenActionLabel), screenPi)
                .build();
    }

    public void updateNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            try {
                manager.notify(NOTIF_ID, buildNotification(senderName));
            } catch (SecurityException ignored) {
            }
        }
    }
}
