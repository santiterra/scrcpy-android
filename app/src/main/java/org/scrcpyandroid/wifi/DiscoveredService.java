package org.scrcpyandroid.wifi;

import androidx.annotation.NonNull;

import java.util.Objects;

/** Immutable representation of an ADB-over-Wi-Fi mDNS service discovered on the local network. */
public final class DiscoveredService {

    public final String serviceName;
    public final String serviceType;
    public final String host;
    public final int port;
    public final long discoveredAtMs;

    public DiscoveredService(
            @NonNull String serviceName,
            @NonNull String serviceType,
            @NonNull String host,
            int port,
            long discoveredAtMs) {
        this.serviceName = Objects.requireNonNull(serviceName, "serviceName");
        this.serviceType = Objects.requireNonNull(serviceType, "serviceType");
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
        this.discoveredAtMs = discoveredAtMs;
    }

    public boolean isPairing() {
        return WifiDiscoveryManager.SERVICE_TLS_PAIRING.equals(serviceType)
                || "_adb-tls-pairing._tcp".equals(serviceType);
    }

    public boolean isConnect() {
        return WifiDiscoveryManager.SERVICE_TLS_CONNECT.equals(serviceType)
                || "_adb-tls-connect._tcp".equals(serviceType);
    }

    @NonNull
    public String address() {
        return host + ":" + port;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DiscoveredService)) return false;
        DiscoveredService that = (DiscoveredService) o;
        return port == that.port
                && discoveredAtMs == that.discoveredAtMs
                && serviceName.equals(that.serviceName)
                && serviceType.equals(that.serviceType)
                && host.equals(that.host);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serviceName, serviceType, host, port, discoveredAtMs);
    }

    @Override
    @NonNull
    public String toString() {
        return "DiscoveredService{"
                + "serviceName='" + serviceName + '\''
                + ", serviceType='" + serviceType + '\''
                + ", address='" + address() + '\''
                + '}';
    }
}
