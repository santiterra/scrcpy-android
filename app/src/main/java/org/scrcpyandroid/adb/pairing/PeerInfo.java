package org.scrcpyandroid.adb.pairing;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Fixed 8192-byte peer info record exchanged (encrypted) at the end of ADB wireless pairing.
 */
public final class PeerInfo {

    public static final int RECORD_SIZE = 8192;
    public static final int DATA_SIZE = RECORD_SIZE - 1;
    public static final byte ADB_RSA_PUB_KEY = 0;
    public static final byte ADB_DEVICE_GUID = 1;

    public final byte type;
    public final byte[] data;

    public PeerInfo(byte type, @NonNull byte[] data) {
        if (type != ADB_RSA_PUB_KEY && type != ADB_DEVICE_GUID) {
            throw new IllegalArgumentException("Unknown PeerInfo type: " + type);
        }
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }
        if (data.length != DATA_SIZE) {
            throw new IllegalArgumentException("PeerInfo data must be " + DATA_SIZE + " bytes");
        }
        this.type = type;
        this.data = data;
    }

    /** Encodes a {@link PeerInfo} record as 8192 zero-padded bytes. */
    public static byte[] encode(byte type, @NonNull byte[] data) {
        if (type != ADB_RSA_PUB_KEY && type != ADB_DEVICE_GUID) {
            throw new IllegalArgumentException("Unknown PeerInfo type: " + type);
        }
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }
        if (data.length > DATA_SIZE) {
            throw new IllegalArgumentException(
                    "PeerInfo data exceeds " + DATA_SIZE + " bytes: " + data.length);
        }
        byte[] record = new byte[RECORD_SIZE];
        record[0] = type;
        System.arraycopy(data, 0, record, 1, data.length);
        return record;
    }

    /** Decodes a fixed 8192-byte {@link PeerInfo} record. */
    public static PeerInfo decode(@NonNull byte[] raw) {
        if (raw == null || raw.length != RECORD_SIZE) {
            throw new IllegalArgumentException("PeerInfo record must be " + RECORD_SIZE + " bytes");
        }
        byte type = raw[0];
        if (type != ADB_RSA_PUB_KEY && type != ADB_DEVICE_GUID) {
            throw new IllegalArgumentException("Unknown PeerInfo type: " + type);
        }
        byte[] data = Arrays.copyOfRange(raw, 1, RECORD_SIZE);
        return new PeerInfo(type, data);
    }

    /** Extracts the NUL-terminated UTF-8 string stored in {@link #data}. */
    @NonNull
    public String dataAsString() {
        int end = 0;
        while (end < data.length && data[end] != 0) {
            end++;
        }
        return new String(data, 0, end, StandardCharsets.UTF_8).trim();
    }
}
