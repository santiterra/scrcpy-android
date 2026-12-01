package org.scrcpyandroid.wifi;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java /24 fallback subnet scanner for legacy {@code adb tcpip 5555} hosts, plus a helper
 * to query the host device's active Wi-Fi IPv4 address.
 */
public final class SubnetScanner {

    public static final int DEFAULT_TCP_PORT = 5555;
    private static final int SCAN_THREADS = 24;
    private static final int CONNECT_TIMEOUT_MS = 250;

    private SubnetScanner() {
    }

    public interface Cancelable {
        void cancel();

        boolean isCancelled();
    }

    public interface ScanListener {
        void onHostFound(@NonNull String ip, int port);

        void onScanComplete(boolean cancelled);
    }

    /** Active Wi-Fi IPv4 address and prefix length for the local Host device. */
    public static final class WifiNetworkInfo {
        public final String ipv4;
        public final int prefixLength;

        public WifiNetworkInfo(@NonNull String ipv4, int prefixLength) {
            this.ipv4 = ipv4;
            this.prefixLength = prefixLength;
        }

        /**
         * Returns the active Wi-Fi IPv4 address and prefix length via {@link ConnectivityManager},
         * or {@code null} if Wi-Fi is off, disconnected, or has no IPv4 address.
         */
        @SuppressLint("MissingPermission")
        @Nullable
        public static WifiNetworkInfo getLocalWifiIpv4(@NonNull Context context) {
            try {
                ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                        .getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm == null) {
                    return null;
                }
                Network[] candidates = cm.getAllNetworks();
                Network active = cm.getActiveNetwork();
                // Prefer Wi-Fi (even if active network is cellular/ethernet, e.g. offline hotspot or emulator),
                // then fall back to Ethernet.
                WifiNetworkInfo ethernetFallback = null;
                if (active != null) {
                    WifiNetworkInfo info = extractLocalIpv4(cm, active, NetworkCapabilities.TRANSPORT_WIFI);
                    if (info != null) {
                        return info;
                    }
                    ethernetFallback = extractLocalIpv4(cm, active, NetworkCapabilities.TRANSPORT_ETHERNET);
                }
                for (Network net : candidates) {
                    if (net == null || net.equals(active)) {
                        continue;
                    }
                    WifiNetworkInfo info = extractLocalIpv4(cm, net, NetworkCapabilities.TRANSPORT_WIFI);
                    if (info != null) {
                        return info;
                    }
                    if (ethernetFallback == null) {
                        ethernetFallback = extractLocalIpv4(cm, net, NetworkCapabilities.TRANSPORT_ETHERNET);
                    }
                }
                return ethernetFallback;
            } catch (RuntimeException e) {
                return null;
            }
        }

        @SuppressLint("MissingPermission")
        @Nullable
        private static WifiNetworkInfo extractLocalIpv4(
                @NonNull ConnectivityManager cm,
                @NonNull Network network,
                int requiredTransport) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps == null || !caps.hasTransport(requiredTransport) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return null;
            }
            LinkProperties lp = cm.getLinkProperties(network);
            if (lp == null) {
                return null;
            }
            for (LinkAddress linkAddr : lp.getLinkAddresses()) {
                InetAddress addr = linkAddr.getAddress();
                if (addr instanceof Inet4Address
                        && !addr.isLoopbackAddress()
                        && !addr.isLinkLocalAddress()) {
                    String hostAddress = addr.getHostAddress();
                    if (hostAddress != null) {
                        return new WifiNetworkInfo(hostAddress, linkAddr.getPrefixLength());
                    }
                }
            }
            return null;
        }
    }

    /**
     * Enumerates all local IPv4 addresses across all network interfaces on the device,
     * returning them as a set of host address strings (or an empty set on exception).
     */
    @NonNull
    public static Set<String> getAllLocalIpv4Addresses() {
        Set<String> ips = new HashSet<>();
        try {
            java.util.Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces != null) {
                while (interfaces.hasMoreElements()) {
                    NetworkInterface ni = interfaces.nextElement();
                    try {
                        java.util.Enumeration<InetAddress> addrs = ni.getInetAddresses();
                        while (addrs.hasMoreElements()) {
                            InetAddress addr = addrs.nextElement();
                            if (addr instanceof Inet4Address) {
                                String hostAddress = addr.getHostAddress();
                                if (hostAddress != null && !hostAddress.isEmpty()) {
                                    ips.add(hostAddress);
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        } catch (SocketException | RuntimeException ignored) {
        }
        return ips;
    }

    /**
     * Enumerates scan targets in the local IPv4 subnet, capping large networks to {@code /24}
     * (at most 254 host addresses) and excluding network, broadcast, and {@code localIpv4} itself.
     */
    @NonNull
    public static List<String> enumerateIpv4Targets(
            @Nullable String localIpv4,
            int prefixLength) {
        int[] octets = parseIpv4Octets(localIpv4);
        if (octets == null || octets[0] == 127) {
            return Collections.emptyList();
        }
        if (prefixLength < 0 || prefixLength > 30) {
            return Collections.emptyList();
        }
        int effectivePrefix = Math.max(24, prefixLength);
        long ip = ((long) octets[0] << 24)
                | ((long) octets[1] << 16)
                | ((long) octets[2] << 8)
                | (long) octets[3];
        long mask = (0xFFFFFFFFL << (32 - effectivePrefix)) & 0xFFFFFFFFL;
        long network = ip & mask;
        long broadcast = network | (~mask & 0xFFFFFFFFL);

        int capacity = (int) Math.max(0L, broadcast - network - 1L);
        List<String> targets = new ArrayList<>(capacity);
        for (long addr = network + 1L; addr < broadcast; addr++) {
            if (addr == ip) {
                continue;
            }
            targets.add(formatIpv4(addr));
        }
        return Collections.unmodifiableList(targets);
    }

    /**
     * Scans the target subnet on TCP port 5555 using a bounded 24-thread daemon pool and a 250 ms
     * connect timeout per host.
     */
    @NonNull
    public static Cancelable scanPort5555(
            @Nullable String localIpv4,
            int prefixLength,
            @NonNull ScanListener listener) {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicBoolean completed = new AtomicBoolean(false);
        final List<String> rawTargets = enumerateIpv4Targets(localIpv4, prefixLength);
        final Set<String> localIps = getAllLocalIpv4Addresses();
        final List<String> targets = new ArrayList<>();
        for (String t : rawTargets) {
            if (!localIps.contains(t)) {
                targets.add(t);
            }
        }

        if (targets.isEmpty()) {
            completed.set(true);
            listener.onScanComplete(false);
            return new Cancelable() {
                @Override
                public void cancel() {
                    cancelled.set(true);
                }

                @Override
                public boolean isCancelled() {
                    return cancelled.get();
                }
            };
        }

        final AtomicInteger threadSeq = new AtomicInteger(1);
        final ThreadFactory daemonFactory = r -> {
            Thread t = new Thread(r, "scrcpy-subnet-scan-" + threadSeq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        final int poolSize = Math.min(SCAN_THREADS, targets.size());
        final ExecutorService executor = Executors.newFixedThreadPool(poolSize, daemonFactory);
        final AtomicInteger remaining = new AtomicInteger(targets.size());

        for (final String ip : targets) {
            try {
                executor.execute(() -> {
                    try {
                        if (!cancelled.get()) {
                            try (Socket socket = new Socket()) {
                                socket.connect(
                                        new InetSocketAddress(ip, DEFAULT_TCP_PORT),
                                        CONNECT_TIMEOUT_MS);
                                if (!cancelled.get()) {
                                    listener.onHostFound(ip, DEFAULT_TCP_PORT);
                                }
                            } catch (IOException | IllegalArgumentException | SecurityException ignored) {
                            }
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0
                                && completed.compareAndSet(false, true)) {
                            executor.shutdown();
                            listener.onScanComplete(cancelled.get());
                        }
                    }
                });
            } catch (RuntimeException rejected) {
                if (remaining.decrementAndGet() == 0 && completed.compareAndSet(false, true)) {
                    executor.shutdown();
                    listener.onScanComplete(cancelled.get());
                }
            }
        }

        return new Cancelable() {
            @Override
            public void cancel() {
                if (cancelled.compareAndSet(false, true)) {
                    executor.shutdownNow();
                    if (completed.compareAndSet(false, true)) {
                        listener.onScanComplete(true);
                    }
                }
            }

            @Override
            public boolean isCancelled() {
                return cancelled.get();
            }
        };
    }

    @Nullable
    static int[] parseIpv4Octets(@Nullable String ip) {
        if (ip == null) {
            return null;
        }
        String trimmed = ip.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String[] parts = trimmed.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            int value = 0;
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') {
                    return null;
                }
                value = value * 10 + (c - '0');
            }
            if (value < 0 || value > 255) {
                return null;
            }
            octets[i] = value;
        }
        return octets;
    }

    @NonNull
    private static String formatIpv4(long addr) {
        return ((addr >> 24) & 0xFFL)
                + "." + ((addr >> 16) & 0xFFL)
                + "." + ((addr >> 8) & 0xFFL)
                + "." + (addr & 0xFFL);
    }
}
