package org.scrcpyandroid.wifi;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Discovers ADB-over-Wi-Fi TLS connect and pairing mDNS services via {@link NsdManager}, holding a
 * non-reference-counted {@link WifiManager.MulticastLock} while active.
 */
public final class WifiDiscoveryManager {

    private static final String TAG = "ScrcpyWifiDiscovery";

    public static final String SERVICE_TLS_CONNECT = "_adb-tls-connect._tcp.";
    public static final String SERVICE_TLS_PAIRING = "_adb-tls-pairing._tcp.";
    private static final String MULTICAST_LOCK_TAG = "scrcpy:mdns";

    public interface Listener {
        void onServicesChanged(
                @NonNull List<DiscoveredService> connectServices,
                @NonNull List<DiscoveredService> pairingServices);

        default void onDiscoveryError(@NonNull String serviceType, int errorCode) {
        }
    }

    private static final class PendingResolve {
        final String canonicalType;
        final NsdServiceInfo serviceInfo;

        PendingResolve(String canonicalType, NsdServiceInfo serviceInfo) {
            this.canonicalType = canonicalType;
            this.serviceInfo = serviceInfo;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private final NsdManager nsdManager;
    @Nullable
    private final WifiManager wifiManager;
    private final Object lock = new Object();

    private final Map<String, DiscoveredService> connectServices = new LinkedHashMap<>();
    private final Map<String, DiscoveredService> pairingServices = new LinkedHashMap<>();
    private final List<NsdManager.DiscoveryListener> discoveryListeners = new ArrayList<>(2);
    private final Map<String, Object> activeInfoCallbacks = new LinkedHashMap<>();
    private final Queue<PendingResolve> resolveQueue = new ArrayDeque<>();

    @Nullable
    private Listener listener;
    @Nullable
    private WifiManager.MulticastLock multicastLock;
    @Nullable
    private Executor api34CallbackExecutor;
    private boolean active;
    private boolean resolving;
    private long generation;
    private long currentResolveSeq;

    public WifiDiscoveryManager(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        this.nsdManager = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
        this.wifiManager = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
    }

    public void startDiscovery(@NonNull Listener listener) {
        synchronized (lock) {
            stopDiscoveryLocked();

            this.listener = listener;
            this.active = true;

            if (nsdManager == null) {
                Log.w(TAG, "NsdManager unavailable on this device");
                postErrorLocked(SERVICE_TLS_CONNECT, NsdManager.FAILURE_INTERNAL_ERROR);
                return;
            }

            acquireMulticastLockLocked();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                api34CallbackExecutor = mainHandler::post;
            }

            startServiceTypeDiscoveryLocked(SERVICE_TLS_CONNECT);
            startServiceTypeDiscoveryLocked(SERVICE_TLS_PAIRING);
        }
    }

    public void stopDiscovery() {
        synchronized (lock) {
            stopDiscoveryLocked();
        }
    }

    private void stopDiscoveryLocked() {
        active = false;
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        listener = null;
        resolving = false;
        resolveQueue.clear();
        connectServices.clear();
        pairingServices.clear();

        try {
            if (nsdManager != null) {
                for (NsdManager.DiscoveryListener dl : discoveryListeners) {
                    try {
                        nsdManager.stopServiceDiscovery(dl);
                    } catch (IllegalArgumentException | IllegalStateException ignored) {
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    Api34Helper.unregisterAllCallbacks(nsdManager, activeInfoCallbacks.values());
                }
            }
            discoveryListeners.clear();
            activeInfoCallbacks.clear();

            if (api34CallbackExecutor != null) {
                api34CallbackExecutor = null;
            }
        } finally {
            releaseMulticastLockLocked();
        }
    }

    private void startServiceTypeDiscoveryLocked(final String canonicalType) {
        if (nsdManager == null) {
            return;
        }
        final long gen = generation;
        NsdManager.DiscoveryListener dl = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                Log.w(TAG, "onStartDiscoveryFailed type=" + serviceType + " code=" + errorCode);
                synchronized (lock) {
                    discoveryListeners.remove(this);
                    if (active && gen == generation) {
                        postErrorLocked(canonicalType, errorCode);
                    }
                }
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                Log.w(TAG, "onStopDiscoveryFailed type=" + serviceType + " code=" + errorCode);
            }

            @Override
            public void onDiscoveryStarted(String serviceType) {
                Log.d(TAG, "Discovery started: " + serviceType);
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                Log.d(TAG, "Discovery stopped: " + serviceType);
            }

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                if (serviceInfo == null || serviceInfo.getServiceName() == null) {
                    return;
                }
                synchronized (lock) {
                    if (!active || gen != generation || nsdManager == null) {
                        return;
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        registerApi34ServiceCallbackLocked(canonicalType, serviceInfo, gen);
                    } else {
                        enqueuePre34ResolveLocked(canonicalType, serviceInfo);
                    }
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                if (serviceInfo == null || serviceInfo.getServiceName() == null) {
                    return;
                }
                String name = serviceInfo.getServiceName();
                synchronized (lock) {
                    if (!active || gen != generation) {
                        return;
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                            && nsdManager != null) {
                        Object cb = activeInfoCallbacks.remove(serviceKey(canonicalType, name));
                        if (cb != null) {
                            Api34Helper.unregisterCallback(nsdManager, cb);
                        }
                    }
                    if (removeServiceLocked(canonicalType, name)) {
                        postSnapshotLocked();
                    }
                }
            }
        };

        discoveryListeners.add(dl);
        try {
            nsdManager.discoverServices(canonicalType, NsdManager.PROTOCOL_DNS_SD, dl);
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.w(TAG, "discoverServices failed for " + canonicalType, e);
            discoveryListeners.remove(dl);
            postErrorLocked(canonicalType, NsdManager.FAILURE_INTERNAL_ERROR);
        }
    }

    @RequiresApi(34)
    private void registerApi34ServiceCallbackLocked(
            final String canonicalType,
            final NsdServiceInfo serviceInfo,
            final long gen) {
        if (nsdManager == null || api34CallbackExecutor == null) {
            return;
        }
        final String key = serviceKey(canonicalType, serviceInfo.getServiceName());
        Object existing = activeInfoCallbacks.remove(key);
        if (existing != null) {
            Api34Helper.unregisterCallback(nsdManager, existing);
        }

        final String initialName = serviceInfo.getServiceName();
        final AtomicReference<String> latestName = new AtomicReference<>(initialName);
        NsdManager.ServiceInfoCallback cb = Api34Helper.createCallback(new ServiceCallbackSink() {
            @Override
            public void onUpdated(NsdServiceInfo updated) {
                synchronized (lock) {
                    if (!active || gen != generation) {
                        return;
                    }
                }
                String host = pickBestAddress(Api34Helper.extractAddresses(updated));
                int port = updated.getPort();
                String name = updated.getServiceName() != null
                        ? updated.getServiceName()
                        : initialName;
                if (host == null || port <= 0) {
                    return;
                }
                synchronized (lock) {
                    if (!active || gen != generation) {
                        return;
                    }
                    String previousName = latestName.getAndSet(name);
                    if (previousName != null && !previousName.equals(name)) {
                        removeServiceLocked(canonicalType, previousName);
                    }
                    upsertServiceLocked(canonicalType, new DiscoveredService(
                            name,
                            canonicalType,
                            host,
                            port,
                            System.currentTimeMillis()));
                    postSnapshotLocked();
                }
            }

            @Override
            public void onLost() {
                synchronized (lock) {
                    if (!active || gen != generation) {
                        return;
                    }
                    String currentName = latestName.get();
                    boolean removed = removeServiceLocked(canonicalType, currentName);
                    if (!initialName.equals(currentName)) {
                        removed |= removeServiceLocked(canonicalType, initialName);
                    }
                    if (removed) {
                        postSnapshotLocked();
                    }
                }
            }

            @Override
            public void onRegistrationFailed(int errorCode) {
                Log.w(TAG, "ServiceInfoCallback registration failed: " + errorCode);
                synchronized (lock) {
                    if (!active || gen != generation) {
                        return;
                    }
                    activeInfoCallbacks.remove(key);
                }
            }
        });

        activeInfoCallbacks.put(key, cb);
        try {
            Api34Helper.registerCallback(nsdManager, serviceInfo, api34CallbackExecutor, cb);
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.w(TAG, "registerServiceInfoCallback failed for " + initialName, e);
            activeInfoCallbacks.remove(key);
        }
    }

    private void enqueuePre34ResolveLocked(String canonicalType, NsdServiceInfo serviceInfo) {
        String name = serviceInfo.getServiceName();
        for (PendingResolve pending : resolveQueue) {
            if (canonicalType.equals(pending.canonicalType)
                    && name.equals(pending.serviceInfo.getServiceName())) {
                return;
            }
        }
        resolveQueue.add(new PendingResolve(canonicalType, serviceInfo));
        if (!resolving) {
            resolveNextLocked();
        }
    }

    private static final long PRE34_RESOLVE_TIMEOUT_MS = 8_000L;

    @SuppressWarnings("deprecation")
    private void resolveNextLocked() {
        if (!active || nsdManager == null || resolving) {
            return;
        }
        final PendingResolve next = resolveQueue.poll();
        if (next == null) {
            return;
        }
        resolving = true;
        final long gen = generation;
        final long resolveToken = ++currentResolveSeq;
        final Runnable timeoutRunnable = () -> {
            synchronized (lock) {
                if (!active || gen != generation || !resolving || resolveToken != currentResolveSeq) {
                    return;
                }
                Log.w(TAG, "resolveService timed out for " + next.serviceInfo.getServiceName());
                resolving = false;
                resolveNextLocked();
            }
        };
        mainHandler.postDelayed(timeoutRunnable, PRE34_RESOLVE_TIMEOUT_MS);
        try {
            nsdManager.resolveService(next.serviceInfo, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    mainHandler.removeCallbacks(timeoutRunnable);
                    Log.w(TAG, "resolveService failed (" + errorCode + ") for "
                            + next.serviceInfo.getServiceName());
                    synchronized (lock) {
                        if (!active || gen != generation || resolveToken != currentResolveSeq) {
                            return;
                        }
                        resolving = false;
                        resolveNextLocked();
                    }
                }

                @Override
                public void onServiceResolved(NsdServiceInfo resolvedInfo) {
                    mainHandler.removeCallbacks(timeoutRunnable);
                    synchronized (lock) {
                        if (!active || gen != generation || resolveToken != currentResolveSeq) {
                            return;
                        }
                        resolving = false;
                    }
                    String host = pickBestAddress(
                            resolvedInfo.getHost() != null
                                    ? Collections.singletonList(resolvedInfo.getHost())
                                    : Collections.emptyList());
                    int port = resolvedInfo.getPort();
                    String name = resolvedInfo.getServiceName() != null
                            ? resolvedInfo.getServiceName()
                            : next.serviceInfo.getServiceName();
                    synchronized (lock) {
                        if (!active || gen != generation) {
                            return;
                        }
                        if (host != null && port > 0) {
                            upsertServiceLocked(next.canonicalType, new DiscoveredService(
                                    name,
                                    next.canonicalType,
                                    host,
                                    port,
                                    System.currentTimeMillis()));
                            postSnapshotLocked();
                        }
                        resolveNextLocked();
                    }
                }
            });
        } catch (IllegalArgumentException | IllegalStateException e) {
            mainHandler.removeCallbacks(timeoutRunnable);
            Log.w(TAG, "resolveService threw for " + next.serviceInfo.getServiceName(), e);
            resolving = false;
            resolveNextLocked();
        }
    }

    private void upsertServiceLocked(String canonicalType, DiscoveredService service) {
        mapForType(canonicalType).put(service.serviceName, service);
    }

    private boolean removeServiceLocked(String canonicalType, String serviceName) {
        return mapForType(canonicalType).remove(serviceName) != null;
    }

    private Map<String, DiscoveredService> mapForType(String canonicalType) {
        return SERVICE_TLS_PAIRING.equals(canonicalType) ? pairingServices : connectServices;
    }

    private void postSnapshotLocked() {
        final Listener target = listener;
        final long gen = generation;
        if (!active || target == null) {
            return;
        }
        final List<DiscoveredService> connectSnapshot =
                Collections.unmodifiableList(new ArrayList<>(connectServices.values()));
        final List<DiscoveredService> pairingSnapshot =
                Collections.unmodifiableList(new ArrayList<>(pairingServices.values()));
        mainHandler.post(() -> {
            synchronized (lock) {
                if (!active || gen != generation || listener != target) {
                    return;
                }
            }
            target.onServicesChanged(connectSnapshot, pairingSnapshot);
        });
    }

    private void postErrorLocked(final String serviceType, final int errorCode) {
        final Listener target = listener;
        final long gen = generation;
        if (target == null) {
            return;
        }
        mainHandler.post(() -> {
            synchronized (lock) {
                if (!active || gen != generation || listener != target) {
                    return;
                }
            }
            target.onDiscoveryError(serviceType, errorCode);
        });
    }

    private void acquireMulticastLockLocked() {
        if (wifiManager == null) {
            return;
        }
        try {
            if (multicastLock == null) {
                multicastLock = wifiManager.createMulticastLock(MULTICAST_LOCK_TAG);
                multicastLock.setReferenceCounted(false);
            }
            if (!multicastLock.isHeld()) {
                multicastLock.acquire();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not acquire MulticastLock", e);
        }
    }

    private void releaseMulticastLockLocked() {
        if (multicastLock != null) {
            try {
                if (multicastLock.isHeld()) {
                    multicastLock.release();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not release MulticastLock", e);
            } finally {
                multicastLock = null;
            }
        }
    }

    @Nullable
    static String pickBestAddress(@Nullable List<InetAddress> addresses) {
        if (addresses == null || addresses.isEmpty()) {
            return null;
        }
        for (InetAddress addr : addresses) {
            if (addr instanceof Inet4Address
                    && !addr.isLoopbackAddress()
                    && !addr.isLinkLocalAddress()) {
                String host = addr.getHostAddress();
                if (host != null && !host.isEmpty()) {
                    return host;
                }
            }
        }
        for (InetAddress addr : addresses) {
            if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                String host = addr.getHostAddress();
                if (host != null && !host.isEmpty()) {
                    return host;
                }
            }
        }
        for (InetAddress addr : addresses) {
            if (addr != null && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                String host = addr.getHostAddress();
                if (host != null && !host.isEmpty()) {
                    int pct = host.indexOf('%');
                    return pct >= 0 ? host.substring(0, pct) : host;
                }
            }
        }
        return null;
    }

    private static String serviceKey(String serviceType, String serviceName) {
        return serviceType + '\0' + serviceName;
    }

    private interface ServiceCallbackSink {
        void onUpdated(NsdServiceInfo info);

        void onLost();

        void onRegistrationFailed(int errorCode);
    }

    @RequiresApi(34)
    private static final class Api34Helper {
        private Api34Helper() {
        }

        static NsdManager.ServiceInfoCallback createCallback(final ServiceCallbackSink sink) {
            return new NsdManager.ServiceInfoCallback() {
                @Override
                public void onServiceInfoCallbackRegistrationFailed(int errorCode) {
                    sink.onRegistrationFailed(errorCode);
                }

                @Override
                public void onServiceUpdated(@NonNull NsdServiceInfo serviceInfo) {
                    sink.onUpdated(serviceInfo);
                }

                @Override
                public void onServiceLost() {
                    sink.onLost();
                }

                @Override
                public void onServiceInfoCallbackUnregistered() {
                }
            };
        }

        static void registerCallback(
                NsdManager nsdManager,
                NsdServiceInfo serviceInfo,
                Executor executor,
                NsdManager.ServiceInfoCallback callback) {
            nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback);
        }

        static void unregisterCallback(NsdManager nsdManager, Object callback) {
            if (callback instanceof NsdManager.ServiceInfoCallback) {
                try {
                    nsdManager.unregisterServiceInfoCallback(
                            (NsdManager.ServiceInfoCallback) callback);
                } catch (IllegalArgumentException | IllegalStateException ignored) {
                }
            }
        }

        static void unregisterAllCallbacks(NsdManager nsdManager, Iterable<Object> callbacks) {
            for (Object cb : callbacks) {
                unregisterCallback(nsdManager, cb);
            }
        }

        @SuppressWarnings("deprecation")
        static List<InetAddress> extractAddresses(NsdServiceInfo info) {
            List<InetAddress> addrs = info.getHostAddresses();
            if (addrs != null && !addrs.isEmpty()) {
                return addrs;
            }
            InetAddress legacy = info.getHost();
            return legacy != null ? Collections.singletonList(legacy) : Collections.emptyList();
        }
    }
}
