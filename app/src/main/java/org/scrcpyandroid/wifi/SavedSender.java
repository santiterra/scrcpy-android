package org.scrcpyandroid.wifi;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/** Immutable saved Wi-Fi Sender entry for quick reconnect and history. */
public final class SavedSender {

    public enum Mode {
        TLS,
        TCP_5555
    }

    public final String id;
    public final String displayName;
    @Nullable
    public final String mdnsServiceName;
    @Nullable
    public final String lastIp;
    public final int lastTcpPort;
    public final int lastTlsPort;
    public final Mode mode;
    public final long lastConnectedMs;

    public SavedSender(
            @NonNull String id,
            @NonNull String displayName,
            @Nullable String mdnsServiceName,
            @Nullable String lastIp,
            int lastTcpPort,
            int lastTlsPort,
            @NonNull Mode mode,
            long lastConnectedMs) {
        this.id = Objects.requireNonNull(id, "id");
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.mdnsServiceName = mdnsServiceName;
        this.lastIp = lastIp;
        this.lastTcpPort = lastTcpPort;
        this.lastTlsPort = lastTlsPort;
        this.mode = Objects.requireNonNull(mode, "mode");
        this.lastConnectedMs = lastConnectedMs;
    }

    /** Returns a copy with updated connection metadata, preserving non-overridden fields. */
    @NonNull
    public SavedSender withUpdatedConnection(
            @Nullable String displayName,
            @Nullable String mdnsServiceName,
            @Nullable String lastIp,
            int lastTcpPort,
            int lastTlsPort,
            @NonNull Mode mode,
            long lastConnectedMs) {
        String resolvedName = (displayName != null && !displayName.isEmpty())
                ? displayName
                : this.displayName;
        String resolvedMdns = mdnsServiceName != null ? mdnsServiceName : this.mdnsServiceName;
        String resolvedIp = lastIp != null ? lastIp : this.lastIp;
        int resolvedTcp = lastTcpPort > 0 ? lastTcpPort : this.lastTcpPort;
        int resolvedTls = lastTlsPort > 0 ? lastTlsPort : this.lastTlsPort;
        return new SavedSender(
                this.id,
                resolvedName,
                resolvedMdns,
                resolvedIp,
                resolvedTcp,
                resolvedTls,
                mode,
                lastConnectedMs);
    }

    /** Convenience overload updating IP, active port for {@code mode}, and timestamp. */
    @NonNull
    public SavedSender withUpdatedConnection(
            @NonNull String ip,
            int port,
            @NonNull Mode mode,
            long lastConnectedMs) {
        int tcpPort = mode == Mode.TCP_5555 ? port : this.lastTcpPort;
        int tlsPort = mode == Mode.TLS ? port : this.lastTlsPort;
        return new SavedSender(
                this.id,
                this.displayName,
                this.mdnsServiceName,
                ip,
                tcpPort,
                tlsPort,
                mode,
                lastConnectedMs);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SavedSender)) return false;
        SavedSender that = (SavedSender) o;
        return lastTcpPort == that.lastTcpPort
                && lastTlsPort == that.lastTlsPort
                && lastConnectedMs == that.lastConnectedMs
                && id.equals(that.id)
                && displayName.equals(that.displayName)
                && Objects.equals(mdnsServiceName, that.mdnsServiceName)
                && Objects.equals(lastIp, that.lastIp)
                && mode == that.mode;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, displayName, mdnsServiceName, lastIp, lastTcpPort, lastTlsPort,
                mode, lastConnectedMs);
    }

    @Override
    @NonNull
    public String toString() {
        return "SavedSender{"
                + "id='" + id + '\''
                + ", displayName='" + displayName + '\''
                + ", lastIp='" + lastIp + '\''
                + ", mode=" + mode
                + '}';
    }
}
