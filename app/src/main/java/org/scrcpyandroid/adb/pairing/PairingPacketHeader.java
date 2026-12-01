package org.scrcpyandroid.adb.pairing;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 6-byte big-endian framing header used by Android's ADB wireless pairing protocol.
 */
public final class PairingPacketHeader {

    public static final int HEADER_SIZE = 6;
    public static final byte CURRENT_VERSION = 1;
    public static final byte TYPE_SPAKE2_MSG = 0;
    public static final byte TYPE_PEER_INFO = 1;
    public static final int MAX_PAYLOAD_SIZE = 16384;

    public final byte version;
    public final byte type;
    public final int payloadSize;

    public PairingPacketHeader(byte version, byte type, int payloadSize) {
        this.version = version;
        this.type = type;
        this.payloadSize = payloadSize;
    }

    /** Encodes a pairing packet header using {@link #CURRENT_VERSION}. */
    public static byte[] encode(byte type, int payloadSize) {
        return encode(CURRENT_VERSION, type, payloadSize);
    }

    /** Encodes a 6-byte big-endian pairing packet header. */
    public static byte[] encode(byte version, byte type, int payloadSize) {
        if (payloadSize < 0 || payloadSize > MAX_PAYLOAD_SIZE) {
            throw new IllegalArgumentException(
                    "payloadSize out of range [0, " + MAX_PAYLOAD_SIZE + "]: " + payloadSize);
        }
        return ByteBuffer.allocate(HEADER_SIZE)
                .order(ByteOrder.BIG_ENDIAN)
                .put(version)
                .put(type)
                .putInt(payloadSize)
                .array();
    }

    /** Decodes and validates a 6-byte big-endian pairing packet header. */
    public static PairingPacketHeader decode(byte[] raw) {
        if (raw == null || raw.length != HEADER_SIZE) {
            throw new IllegalArgumentException("Header must be exactly " + HEADER_SIZE + " bytes");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        byte version = buf.get();
        byte type = buf.get();
        int payloadSize = buf.getInt();
        if (version != CURRENT_VERSION) {
            throw new IllegalArgumentException("Unsupported pairing packet version: " + version);
        }
        if (type != TYPE_SPAKE2_MSG && type != TYPE_PEER_INFO) {
            throw new IllegalArgumentException("Unknown pairing packet type: " + type);
        }
        if (payloadSize < 0 || payloadSize > MAX_PAYLOAD_SIZE) {
            throw new IllegalArgumentException(
                    "Pairing payload size out of range: " + payloadSize);
        }
        return new PairingPacketHeader(version, type, payloadSize);
    }

    /** Reads and decodes a 6-byte pairing header from {@code in}. */
    public static PairingPacketHeader readFrom(InputStream in) throws IOException {
        byte[] buf = new byte[HEADER_SIZE];
        int offset = 0;
        while (offset < HEADER_SIZE) {
            int read = in.read(buf, offset, HEADER_SIZE - offset);
            if (read < 0) {
                throw new EOFException("Unexpected EOF reading pairing packet header");
            }
            offset += read;
        }
        try {
            return decode(buf);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
