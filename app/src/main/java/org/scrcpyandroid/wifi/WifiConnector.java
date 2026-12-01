package org.scrcpyandroid.wifi;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Resolves the best reachable Wi-Fi ADB endpoint using cached sender metadata, live mDNS services,
 * and an optional /24 port-5555 fallback scan.
 */
public final class WifiConnector {

    private static final int PREFERRED_TCP_PROBE_TIMEOUT_MS = 2500;

    private WifiConnector() {
    }

    /** Lightweight endpoint resolution result independent of transport session classes. */
    public static final class ResolvedTarget {
        public final String host;
        public final int port;
        public final boolean useTls;
        @Nullable
        public final String savedSenderId;
        @Nullable
        public final String displayName;

        public ResolvedTarget(
                @NonNull String host,
                int port,
                boolean useTls,
                @Nullable String savedSenderId,
                @Nullable String displayName) {
            this.host = Objects.requireNonNull(host, "host");
            this.port = port;
            this.useTls = useTls;
            this.savedSenderId = savedSenderId;
            this.displayName = displayName;
        }

        @NonNull
        public String address() {
            return host + ":" + port;
        }

        @Override
        @NonNull
        public String toString() {
            return "ResolvedTarget{"
                    + "address='" + address() + '\''
                    + ", useTls=" + useTls
                    + ", savedSenderId='" + savedSenderId + '\''
                    + '}';
        }
    }

    public static boolean probeTcpPort(@Nullable String host, int port, int timeoutMs) {
        if (host == null) {
            return false;
        }
        String trimmed = host.trim();
        if (trimmed.isEmpty() || port <= 0 || port > 65535 || timeoutMs <= 0) {
            return false;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(trimmed, port), timeoutMs);
            return true;
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            return false;
        }
    }

    /**
     * Runs the Wi-Fi ADB endpoint resolution cascade on the calling (background) thread.
     *
     * <ol>
     *   <li>If {@code preferred} uses {@link SavedSender.Mode#TCP_5555} and has a last IP, probe
     *       {@code lastIp:lastTcpPort} with a 2500 ms timeout.</li>
     *   <li>Match {@code liveConnectServices} by {@code preferred.mdnsServiceName} or
     *       {@code preferred.lastIp}, or accept a single live TLS connect service when
     *       {@code preferred == null}.</li>
     *   <li>If {@code allowSubnetScan} and {@code localIpv4 != null}, scan the /24 subnet on port
     *       5555 and return the first reachable host.</li>
     *   <li>Otherwise return {@code null}.</li>
     * </ol>
     */
    @Nullable
    public static ResolvedTarget resolveBestTarget(
            @Nullable SavedSender preferred,
            @Nullable List<DiscoveredService> liveConnectServices,
            @Nullable String localIpv4,
            int prefixLength,
            boolean allowSubnetScan,
            @Nullable AtomicBoolean cancelled) {
        if (isCancelled(cancelled)) {
            return null;
        }

        if (preferred != null
                && preferred.mode == SavedSender.Mode.TCP_5555
                && preferred.lastIp != null
                && !preferred.lastIp.trim().isEmpty()) {
            int tcpPort = preferred.lastTcpPort > 0
                    ? preferred.lastTcpPort
                    : SubnetScanner.DEFAULT_TCP_PORT;
            if (probeTcpPort(preferred.lastIp, tcpPort, PREFERRED_TCP_PROBE_TIMEOUT_MS)) {
                return new ResolvedTarget(
                        preferred.lastIp.trim(),
                        tcpPort,
                        false,
                        preferred.id,
                        preferred.displayName);
            }
        }

        if (isCancelled(cancelled)) {
            return null;
        }

        if (liveConnectServices != null && !liveConnectServices.isEmpty()) {
            DiscoveredService matched = matchLiveService(preferred, liveConnectServices);
            if (matched != null) {
                String id = preferred != null ? preferred.id : null;
                String name = preferred != null ? preferred.displayName : matched.serviceName;
                return new ResolvedTarget(matched.host, matched.port, true, id, name);
            }
        }

        if (isCancelled(cancelled)) {
            return null;
        }

        // If mDNS did not discover the Sender (e.g. emulator NAT or mDNS blocked), probe the
        // Sender's last known TLS port directly, and also check port 5555 in case Quick reconnect
        // previously switched it to TCP mode.
        if (preferred != null && preferred.lastIp != null && !preferred.lastIp.trim().isEmpty()) {
            String host = preferred.lastIp.trim();
            if (preferred.lastTlsPort > 0
                    && probeTcpPort(host, preferred.lastTlsPort, PREFERRED_TCP_PROBE_TIMEOUT_MS)) {
                return new ResolvedTarget(host, preferred.lastTlsPort, true, preferred.id, preferred.displayName);
            }
            if (isCancelled(cancelled)) {
                return null;
            }
            if (preferred.mode != SavedSender.Mode.TCP_5555
                    && probeTcpPort(host, SubnetScanner.DEFAULT_TCP_PORT, PREFERRED_TCP_PROBE_TIMEOUT_MS)) {
                return new ResolvedTarget(
                        host, SubnetScanner.DEFAULT_TCP_PORT, false, preferred.id, preferred.displayName);
            }
        }

        if (isCancelled(cancelled)) {
            return null;
        }

        if (allowSubnetScan
                && localIpv4 != null
                && (preferred == null || preferred.mode == SavedSender.Mode.TCP_5555)) {
            return scanForFirstTcpHost(preferred, localIpv4, prefixLength, cancelled);
        }

        return null;
    }

    @Nullable
    private static DiscoveredService matchLiveService(
            @Nullable SavedSender preferred,
            @NonNull List<DiscoveredService> liveConnectServices) {
        if (preferred == null) {
            return liveConnectServices.size() == 1 ? liveConnectServices.get(0) : null;
        }
        if (preferred.mdnsServiceName != null && !preferred.mdnsServiceName.isEmpty()) {
            for (DiscoveredService svc : liveConnectServices) {
                if (preferred.mdnsServiceName.equals(svc.serviceName)) {
                    return svc;
                }
            }
        }
        if (preferred.lastIp != null && !preferred.lastIp.isEmpty()) {
            for (DiscoveredService svc : liveConnectServices) {
                if (preferred.lastIp.equals(svc.host)) {
                    return svc;
                }
            }
        }
        return null;
    }

    @Nullable
    private static ResolvedTarget scanForFirstTcpHost(
            @Nullable SavedSender preferred,
            @NonNull String localIpv4,
            int prefixLength,
            @Nullable AtomicBoolean cancelled) {
        final CountDownLatch doneLatch = new CountDownLatch(1);
        final AtomicReference<String> foundIp = new AtomicReference<>();
        final AtomicReference<SubnetScanner.Cancelable> scanRef = new AtomicReference<>();

        SubnetScanner.Cancelable cancelable = SubnetScanner.scanPort5555(
                localIpv4,
                prefixLength,
                new SubnetScanner.ScanListener() {
                    @Override
                    public void onHostFound(@NonNull String ip, int port) {
                        if (foundIp.compareAndSet(null, ip)) {
                            SubnetScanner.Cancelable current = scanRef.get();
                            if (current != null) {
                                current.cancel();
                            }
                            doneLatch.countDown();
                        }
                    }

                    @Override
                    public void onScanComplete(boolean scanCancelled) {
                        doneLatch.countDown();
                    }
                });
        scanRef.set(cancelable);
        if (foundIp.get() != null) {
            cancelable.cancel();
            doneLatch.countDown();
        }

        try {
            while (!doneLatch.await(100L, TimeUnit.MILLISECONDS)) {
                if (isCancelled(cancelled)) {
                    cancelable.cancel();
                    return null;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancelable.cancel();
            return null;
        }

        if (isCancelled(cancelled)) {
            return null;
        }
        String ip = foundIp.get();
        if (ip == null) {
            return null;
        }
        return new ResolvedTarget(
                ip,
                SubnetScanner.DEFAULT_TCP_PORT,
                false,
                preferred != null ? preferred.id : null,
                preferred != null ? preferred.displayName : ip);
    }

    private static boolean isCancelled(@Nullable AtomicBoolean cancelled) {
        return cancelled != null && cancelled.get();
    }
}
