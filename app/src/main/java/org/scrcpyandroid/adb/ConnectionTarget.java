package org.scrcpyandroid.adb;

import android.hardware.usb.UsbDevice;
import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/** Immutable description of an ADB connection target (USB OTG, plain TCP, or TLS Wi-Fi). */
public final class ConnectionTarget implements Parcelable {

    public enum Type {
        USB,
        TCP,
        TLS
    }

    public final Type type;
    @Nullable
    public final UsbDevice usbDevice;
    @Nullable
    public final String host;
    public final int port;
    @Nullable
    public final String savedSenderId;
    @Nullable
    public final String displayName;
    public final boolean enableQuickReconnect;

    private ConnectionTarget(@NonNull Type type,
                             @Nullable UsbDevice usbDevice,
                             @Nullable String host,
                             int port,
                             @Nullable String savedSenderId,
                             @Nullable String displayName,
                             boolean enableQuickReconnect) {
        this.type = Objects.requireNonNull(type, "type");
        this.usbDevice = usbDevice;
        this.host = host;
        this.port = port;
        this.savedSenderId = savedSenderId;
        this.displayName = displayName;
        this.enableQuickReconnect = enableQuickReconnect;
    }

    /** Creates a USB OTG connection target. */
    @NonNull
    public static ConnectionTarget usb(@NonNull UsbDevice device) {
        Objects.requireNonNull(device, "device");
        return new ConnectionTarget(Type.USB, device, null, 0, null, null, false);
    }

    /** Creates a plain-TCP ADB connection target (e.g. {@code adb tcpip 5555}). */
    @NonNull
    public static ConnectionTarget tcp(@NonNull String host,
                                       int port,
                                       @Nullable String savedSenderId,
                                       @Nullable String displayName) {
        String validHost = validateHost(host);
        validatePort(port);
        return new ConnectionTarget(Type.TCP, null, validHost, port, savedSenderId, displayName, false);
    }

    /** Creates an ADB-over-TLS Wi-Fi connection target (Android 11+ Wireless debugging). */
    @NonNull
    public static ConnectionTarget tls(@NonNull String host,
                                       int port,
                                       @Nullable String savedSenderId,
                                       @Nullable String displayName,
                                       boolean enableQuickReconnect) {
        String validHost = validateHost(host);
        validatePort(port);
        return new ConnectionTarget(
                Type.TLS, null, validHost, port, savedSenderId, displayName, enableQuickReconnect);
    }

    private static String validateHost(@NonNull String host) {
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("host must not be empty");
        }
        return host.trim();
    }

    private static void validatePort(int port) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port out of range [1, 65535]: " + port);
        }
    }

    /** Returns {@code true} if this target connects over Wi-Fi (TCP or TLS). */
    public boolean isWifi() {
        return type == Type.TCP || type == Type.TLS;
    }

    /** Returns a human-readable label for logs and UI status. */
    @NonNull
    public String label() {
        if (displayName != null && !displayName.trim().isEmpty()) {
            return displayName.trim();
        }
        if (type == Type.USB && usbDevice != null) {
            return UsbAdb.displayName(usbDevice);
        }
        if (host != null) {
            return host + ":" + port;
        }
        return "";
    }

    protected ConnectionTarget(@NonNull Parcel in) {
        String typeName = in.readString();
        Type parsedType = Type.USB;
        if (typeName != null) {
            try {
                parsedType = Type.valueOf(typeName);
            } catch (IllegalArgumentException ignored) {}
        }
        this.type = parsedType;
        this.usbDevice = readUsbDevice(in);
        this.host = in.readString();
        this.port = in.readInt();
        this.savedSenderId = in.readString();
        this.displayName = in.readString();
        this.enableQuickReconnect = in.readInt() != 0;
    }

    public boolean isValid() {
        if (type == Type.USB) {
            return usbDevice != null;
        } else {
            return host != null && !host.trim().isEmpty() && port >= 1 && port <= 65535;
        }
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static UsbDevice readUsbDevice(@NonNull Parcel in) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return in.readParcelable(UsbDevice.class.getClassLoader(), UsbDevice.class);
        }
        return in.readParcelable(UsbDevice.class.getClassLoader());
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(type.name());
        dest.writeParcelable(usbDevice, flags);
        dest.writeString(host);
        dest.writeInt(port);
        dest.writeString(savedSenderId);
        dest.writeString(displayName);
        dest.writeInt(enableQuickReconnect ? 1 : 0);
    }

    @Override
    public int describeContents() {
        return usbDevice != null ? usbDevice.describeContents() : 0;
    }

    public static final Creator<ConnectionTarget> CREATOR = new Creator<ConnectionTarget>() {
        @Override
        public ConnectionTarget createFromParcel(Parcel in) {
            return new ConnectionTarget(in);
        }

        @Override
        public ConnectionTarget[] newArray(int size) {
            return new ConnectionTarget[size];
        }
    };
}
