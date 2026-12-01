package org.scrcpyandroid.adb.pairing;

import androidx.annotation.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-128-GCM session cipher for ADB wireless pairing, keyed via HKDF-SHA256 from the
 * SPAKE2 transcript secret.
 */
public final class PairingCipher {

    private static final String HKDF_INFO = "adb pairing_auth aes-128-gcm key";
    private static final int KEY_LENGTH_BYTES = 16;
    private static final int NONCE_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final SecretKeySpec aesKey;
    private long encSeq;
    private long decSeq;

    public PairingCipher(@NonNull byte[] sharedSecret) throws GeneralSecurityException {
        if (sharedSecret == null || sharedSecret.length == 0) {
            throw new IllegalArgumentException("sharedSecret must not be empty");
        }
        byte[] keyBytes = hkdfSha256(
                sharedSecret,
                HKDF_INFO.getBytes(StandardCharsets.UTF_8),
                KEY_LENGTH_BYTES);
        this.aesKey = new SecretKeySpec(keyBytes, "AES");
        Arrays.fill(keyBytes, (byte) 0);
    }

    /** Encrypts {@code plaintext} using the next monotonic little-endian 64-bit nonce. */
    @NonNull
    public synchronized byte[] encrypt(@NonNull byte[] plaintext) throws GeneralSecurityException {
        if (encSeq == Long.MAX_VALUE) {
            throw new GeneralSecurityException("Sequence number overflow");
        }
        byte[] nonce = buildNonce(encSeq++);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
        return cipher.doFinal(plaintext);
    }

    /** Decrypts {@code ciphertext} using the next expected monotonic little-endian 64-bit nonce. */
    @NonNull
    public synchronized byte[] decrypt(@NonNull byte[] ciphertext) throws GeneralSecurityException {
        if (decSeq == Long.MAX_VALUE) {
            throw new GeneralSecurityException("Sequence number overflow");
        }
        byte[] nonce = buildNonce(decSeq++);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
        return cipher.doFinal(ciphertext);
    }

    private static byte[] buildNonce(long seq) {
        byte[] nonce = new byte[NONCE_LENGTH_BYTES];
        ByteBuffer.wrap(nonce).order(ByteOrder.LITTLE_ENDIAN).putLong(seq);
        return nonce;
    }

    private static byte[] hkdfSha256(byte[] ikm, byte[] info, int length)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        // RFC 5869: empty salt is replaced by HashLen (32) zero bytes.
        byte[] zeroSalt = new byte[32];
        mac.init(new SecretKeySpec(zeroSalt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);

        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] okm = new byte[length];
        byte[] t = new byte[0];
        int offset = 0;
        byte counter = 1;
        while (offset < length) {
            mac.update(t);
            mac.update(info);
            mac.update(counter++);
            t = mac.doFinal();
            int copy = Math.min(t.length, length - offset);
            System.arraycopy(t, 0, okm, offset, copy);
            offset += copy;
        }
        Arrays.fill(prk, (byte) 0);
        Arrays.fill(t, (byte) 0);
        return okm;
    }
}
