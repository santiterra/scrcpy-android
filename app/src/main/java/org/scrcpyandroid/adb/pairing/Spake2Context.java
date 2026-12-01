package org.scrcpyandroid.adb.pairing;

import androidx.annotation.NonNull;

import net.i2p.crypto.eddsa.math.Curve;
import net.i2p.crypto.eddsa.math.GroupElement;
import net.i2p.crypto.eddsa.math.ScalarOps;
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveSpec;
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Pure-Java BoringSSL-compatible SPAKE2 over Edwards25519 ({@code spake25519.c}).
 *
 * <p>Supports both {@link Role#CLIENT} and {@link Role#SERVER} for full loopback testing.
 */
public final class Spake2Context {

    public enum Role {
        CLIENT,
        SERVER
    }

    public static final String CLIENT_NAME = "adb pair client";
    public static final String SERVER_NAME = "adb pair server";
    public static final int MESSAGE_SIZE = 32;

    // AOSP pairing_auth.cpp passes sizeof(kClientName)/sizeof(kServerName), which includes the trailing NUL byte (16 bytes).
    private static final byte[] CLIENT_NAME_BYTES = (CLIENT_NAME + "\0").getBytes(StandardCharsets.UTF_8);
    private static final byte[] SERVER_NAME_BYTES = (SERVER_NAME + "\0").getBytes(StandardCharsets.UTF_8);

    // Standard BoringSSL spake25519 generator points M and N (32-byte compressed Edwards25519).
    private static final byte[] M_BYTES = hexToBytes(
            "5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e");
    private static final byte[] N_BYTES = hexToBytes(
            "10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778");

    private static final EdDSANamedCurveSpec ED25519_SPEC =
            EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519);
    private static final Curve CURVE = ED25519_SPEC.getCurve();
    private static final GroupElement BASE_B = ED25519_SPEC.getB();
    private static final ScalarOps SCALAR_OPS = ED25519_SPEC.getScalarOps();
    private static final GroupElement POINT_M = CURVE.createPoint(M_BYTES, true);
    private static final GroupElement POINT_N = CURVE.createPoint(N_BYTES, true);

    private final Role role;
    private final byte[] passwordHash;
    private final byte[] passwordScalar;
    private byte[] privateKey;
    private byte[] myMsg;
    private boolean messageGenerated;
    private boolean finished;

    public Spake2Context(@NonNull Role role, @NonNull byte[] password)
            throws GeneralSecurityException {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        if (password == null) {
            throw new IllegalArgumentException("password must not be null");
        }
        this.role = role;
        MessageDigest sha512 = MessageDigest.getInstance("SHA-512");
        this.passwordHash = sha512.digest(password);
        byte[] tempHash = Arrays.copyOf(this.passwordHash, this.passwordHash.length);
        this.passwordScalar = SCALAR_OPS.reduce(tempHash);
        Arrays.fill(tempHash, (byte) 0);
    }

    /** Generates this party's 32-byte SPAKE2 public share ({@code x*B + w*M/N}). */
    @NonNull
    public byte[] generateMessage() {
        if (messageGenerated) {
            throw new IllegalStateException("generateMessage() already called");
        }
        byte[] priv = new byte[32];
        new SecureRandom().nextBytes(priv);
        // Keep scalar < 2^252 so leftShift3 (multiplying by cofactor h = 8 in processMessage) stays < 2^255.
        priv[31] &= 0x0F;
        leftShift3(priv);
        this.privateKey = priv;

        GroupElement baseTerm = BASE_B.scalarMultiply(this.privateKey);
        GroupElement maskGenerator = (role == Role.CLIENT) ? POINT_M : POINT_N;
        GroupElement maskTerm = maskGenerator.scalarMultiply(passwordScalar);
        GroupElement msgPoint = baseTerm.add(maskTerm.toCached()).toP3();

        this.myMsg = msgPoint.toByteArray();
        this.messageGenerated = true;
        return Arrays.copyOf(this.myMsg, MESSAGE_SIZE);
    }

    /** Processes the peer's 32-byte SPAKE2 message and returns the 64-byte transcript key. */
    @NonNull
    public byte[] processMessage(@NonNull byte[] peerMsg) throws GeneralSecurityException {
        if (!messageGenerated) {
            throw new IllegalStateException("generateMessage() must be called first");
        }
        if (finished) {
            throw new IllegalStateException("processMessage() already called");
        }
        if (peerMsg == null || peerMsg.length != MESSAGE_SIZE) {
            throw new GeneralSecurityException("Invalid SPAKE2 message length");
        }

        final GroupElement peerPoint;
        try {
            peerPoint = new GroupElement(CURVE, peerMsg);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid SPAKE2 peer point", e);
        }

        GroupElement peerMaskGenerator = (role == Role.CLIENT) ? POINT_N : POINT_M;
        GroupElement peerMask = peerMaskGenerator.scalarMultiply(passwordScalar);
        GroupElement unmasked = peerPoint.sub(peerMask.toCached()).toP3();

        // Precompute table on the unmasked peer point so scalarMultiply executes cleanly.
        GroupElement unmaskedPrecomp = CURVE.createPoint(unmasked.toByteArray(), true);
        // Multiply by cofactor h = 8 * privateKey (matching BoringSSL spake25519.c SPAKE2_process_msg).
        GroupElement sharedPoint = unmaskedPrecomp.scalarMultiply(privateKey);
        byte[] sharedK = sharedPoint.toByteArray();

        if (sharedK.length == 32 && sharedK[0] == 1) {
            boolean allZero = true;
            for (int i = 1; i < 32; i++) {
                if (sharedK[i] != 0) {
                    allZero = false;
                    break;
                }
            }
            if (allZero) {
                Arrays.fill(privateKey, (byte) 0);
                Arrays.fill(passwordScalar, (byte) 0);
                Arrays.fill(passwordHash, (byte) 0);
                Arrays.fill(sharedK, (byte) 0);
                throw new GeneralSecurityException("Invalid SPAKE2 shared point (identity)");
            }
        }

        byte[] clientMsg = (role == Role.CLIENT) ? myMsg : peerMsg;
        byte[] serverMsg = (role == Role.CLIENT) ? peerMsg : myMsg;

        MessageDigest sha512 = MessageDigest.getInstance("SHA-512");
        updateWithLength(sha512, CLIENT_NAME_BYTES);
        updateWithLength(sha512, SERVER_NAME_BYTES);
        updateWithLength(sha512, clientMsg);
        updateWithLength(sha512, serverMsg);
        updateWithLength(sha512, sharedK);
        updateWithLength(sha512, passwordHash);

        finished = true;
        Arrays.fill(privateKey, (byte) 0);
        Arrays.fill(passwordScalar, (byte) 0);
        Arrays.fill(passwordHash, (byte) 0);
        return sha512.digest();
    }

    private static void updateWithLength(MessageDigest md, byte[] data) {
        byte[] lenBytes = ByteBuffer.allocate(8)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(data.length)
                .array();
        md.update(lenBytes);
        md.update(data);
    }

    /** Multiplies a 32-byte little-endian scalar by 8 in place. */
    private static void leftShift3(byte[] n) {
        int carry = 0;
        for (int i = 0; i < n.length; i++) {
            int unsigned = n[i] & 0xFF;
            int nextCarry = unsigned >>> 5;
            n[i] = (byte) ((unsigned << 3) | carry);
            carry = nextCarry;
        }
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(hex.substring(i, i + 2), 16);
        }
        return out;
    }
}
