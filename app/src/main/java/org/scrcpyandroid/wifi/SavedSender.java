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
    public final boolean pinned;
    public final int resolutionIndex;
    public final int bitrateIndex;
    @Nullable
    public final Boolean audioEnabled;
    @Nullable
    public final String gamepadMode;

    public SavedSender(
            @NonNull String id,
            @NonNull String displayName,
            @Nullable String mdnsServiceName,
            @Nullable String lastIp,
            int lastTcpPort,
            int lastTlsPort,
            @NonNull Mode mode,
            long lastConnectedMs) {
        this(id, displayName, mdnsServiceName, lastIp, lastTcpPort, lastTlsPort, mode, lastConnectedMs, false, -1, -1, null, null);
    }

    public SavedSender(
            @NonNull String id,
            @NonNull String displayName,
            @Nullable String mdnsServiceName,
            @Nullable String lastIp,
            int lastTcpPort,
            int lastTlsPort,
            @NonNull Mode mode,
            long lastConnectedMs,
            boolean pinned,
            int resolutionIndex,
            int bitrateIndex,
            @Nullable Boolean audioEnabled,
            @Nullable String gamepadMode) {
        this.id = Objects.requireNonNull(id, "id");
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.mdnsServiceName = mdnsServiceName;
        this.lastIp = lastIp;
        this.lastTcpPort = lastTcpPort;
        this.lastTlsPort = lastTlsPort;
        this.mode = Objects.requireNonNull(mode, "mode");
        this.lastConnectedMs = lastConnectedMs;
        this.pinned = pinned;
        this.resolutionIndex = resolutionIndex;
        this.bitrateIndex = bitrateIndex;
        this.audioEnabled = audioEnabled;
        this.gamepadMode = gamepadMode;
    }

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
                lastConnectedMs,
                this.pinned,
                this.resolutionIndex,
                this.bitrateIndex,
                this.audioEnabled,
                this.gamepadMode);
    }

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
                lastConnectedMs,
                this.pinned,
                this.resolutionIndex,
                this.bitrateIndex,
                this.audioEnabled,
                this.gamepadMode);
    }

    @NonNull
    public SavedSender withPinned(boolean pinned) {
        return new SavedSender(
                this.id,
                this.displayName,
                this.mdnsServiceName,
                this.lastIp,
                this.lastTcpPort,
                this.lastTlsPort,
                this.mode,
                this.lastConnectedMs,
                pinned,
                this.resolutionIndex,
                this.bitrateIndex,
                this.audioEnabled,
                this.gamepadMode);
    }

    @NonNull
    public SavedSender withProfile(
            @NonNull String displayName,
            @Nullable String lastIp,
            int lastTcpPort,
            int lastTlsPort,
            boolean pinned,
            int resolutionIndex,
            int bitrateIndex,
            @Nullable Boolean audioEnabled,
            @Nullable String gamepadMode) {
        return new SavedSender(
                this.id,
                displayName,
                this.mdnsServiceName,
                lastIp != null ? lastIp : this.lastIp,
                lastTcpPort > 0 ? lastTcpPort : this.lastTcpPort,
                lastTlsPort > 0 ? lastTlsPort : this.lastTlsPort,
                this.mode,
                this.lastConnectedMs,
                pinned,
                resolutionIndex,
                bitrateIndex,
                audioEnabled,
                gamepadMode);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SavedSender)) return false;
        SavedSender that = (SavedSender) o;
        return lastTcpPort == that.lastTcpPort
                && lastTlsPort == that.lastTlsPort
                && lastConnectedMs == that.lastConnectedMs
                && pinned == that.pinned
                && resolutionIndex == that.resolutionIndex
                && bitrateIndex == that.bitrateIndex
                && id.equals(that.id)
                && displayName.equals(that.displayName)
                && Objects.equals(mdnsServiceName, that.mdnsServiceName)
                && Objects.equals(lastIp, that.lastIp)
                && mode == that.mode
                && Objects.equals(audioEnabled, that.audioEnabled)
                && Objects.equals(gamepadMode, that.gamepadMode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, displayName, mdnsServiceName, lastIp, lastTcpPort, lastTlsPort, mode, lastConnectedMs, pinned, resolutionIndex, bitrateIndex, audioEnabled, gamepadMode);
    }
}
