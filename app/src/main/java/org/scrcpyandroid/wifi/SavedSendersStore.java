package org.scrcpyandroid.wifi;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.scrcpyandroid.ScrcpyApp;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists saved Wi-Fi Senders and Wi-Fi connection preferences in {@link SharedPreferences}.
 */
public final class SavedSendersStore {

    public static final String PREFS_SENDERS = "scrcpy_wifi_senders";
    private static final String KEY_SENDERS_JSON = "senders_json";

    public static final String PREF_CONNECTION_MODE = "connection_mode";
    public static final String MODE_USB = "usb";
    public static final String MODE_WIFI = "wifi";
    public static final String PREF_WIFI_QUICK_RECONNECT = "wifi_quick_reconnect";

    private final SharedPreferences sendersPrefs;
    private static final Object LOCK = new Object();

    public SavedSendersStore(@NonNull Context context) {
        this.sendersPrefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_SENDERS, Context.MODE_PRIVATE);
    }

    @NonNull
    public List<SavedSender> loadAll() {
        synchronized (LOCK) {
            return SavedSenderCodec.sorted(
                    SavedSenderCodec.decodeList(sendersPrefs.getString(KEY_SENDERS_JSON, null)));
        }
    }

    @NonNull
    public List<SavedSender> getAll() {
        return loadAll();
    }

    @NonNull
    public List<SavedSender> upsert(@NonNull SavedSender sender) {
        synchronized (LOCK) {
            List<SavedSender> current = loadAll();
            List<SavedSender> updated = SavedSenderCodec.upsert(current, sender);
            sendersPrefs.edit()
                    .putString(KEY_SENDERS_JSON, SavedSenderCodec.encodeList(updated))
                    .apply();
            return updated;
        }
    }

    public boolean remove(@NonNull String id) {
        synchronized (LOCK) {
            List<SavedSender> current = loadAll();
            List<SavedSender> remaining = new ArrayList<>(current.size());
            boolean removed = false;
            for (SavedSender s : current) {
                if (id.equals(s.id)) {
                    removed = true;
                } else {
                    remaining.add(s);
                }
            }
            if (removed) {
                sendersPrefs.edit()
                        .putString(KEY_SENDERS_JSON, SavedSenderCodec.encodeList(remaining))
                        .apply();
            }
            return removed;
        }
    }

    @Nullable
    public SavedSender findById(@NonNull String id) {
        for (SavedSender s : loadAll()) {
            if (id.equals(s.id)) {
                return s;
            }
        }
        return null;
    }

    @Nullable
    public SavedSender findByMdnsName(@NonNull String serviceName) {
        for (SavedSender s : loadAll()) {
            if (serviceName.equals(s.mdnsServiceName)) {
                return s;
            }
        }
        return null;
    }

    @Nullable
    public SavedSender getMostRecent() {
        List<SavedSender> all = loadAll();
        if (all.isEmpty()) {
            return null;
        }
        SavedSender best = all.get(0);
        for (int i = 1; i < all.size(); i++) {
            SavedSender candidate = all.get(i);
            if (candidate.lastConnectedMs > best.lastConnectedMs) {
                best = candidate;
            }
        }
        return best;
    }

    @NonNull
    public static String getConnectionMode(@NonNull Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(ScrcpyApp.PREFS, Context.MODE_PRIVATE);
        String stored = prefs.getString(PREF_CONNECTION_MODE, MODE_USB);
        return MODE_WIFI.equals(stored) ? MODE_WIFI : MODE_USB;
    }

    public static void setConnectionMode(@NonNull Context context, @NonNull String mode) {
        String normalized = MODE_WIFI.equals(mode) ? MODE_WIFI : MODE_USB;
        context.getApplicationContext()
                .getSharedPreferences(ScrcpyApp.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_CONNECTION_MODE, normalized)
                .apply();
    }

    public static boolean isQuickReconnectEnabled(@NonNull Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(ScrcpyApp.PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_WIFI_QUICK_RECONNECT, false);
    }

    public static void setQuickReconnectEnabled(@NonNull Context context, boolean enabled) {
        context.getApplicationContext()
                .getSharedPreferences(ScrcpyApp.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_WIFI_QUICK_RECONNECT, enabled)
                .apply();
    }
}
