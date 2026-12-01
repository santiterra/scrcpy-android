package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.pairing.PairingCipher;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import javax.crypto.AEADBadTagException;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.fail;

public class PairingCipherTest {

    @Test
    public void cipherEncryptDecryptRoundTripAndNonceIncrement() throws Exception {
        byte[] secret = new byte[64];
        for (int i = 0; i < secret.length; i++) {
            secret[i] = (byte) i;
        }

        PairingCipher encCipher = new PairingCipher(secret);
        PairingCipher decCipher = new PairingCipher(secret);

        byte[] msg1 = "hello adb pairing 1".getBytes(StandardCharsets.UTF_8);
        byte[] msg2 = "hello adb pairing 2".getBytes(StandardCharsets.UTF_8);

        byte[] ct1 = encCipher.encrypt(msg1);
        byte[] ct2 = encCipher.encrypt(msg2);

        assertArrayEquals(msg1, decCipher.decrypt(ct1));
        assertArrayEquals(msg2, decCipher.decrypt(ct2));
    }

    @Test
    public void cipherRejectsTamperedCiphertext() throws Exception {
        byte[] secret = new byte[64];
        PairingCipher encCipher = new PairingCipher(secret);
        PairingCipher decCipher = new PairingCipher(secret);

        byte[] ct = encCipher.encrypt("sensitive data".getBytes(StandardCharsets.UTF_8));
        ct[0] ^= 0xFF; // Tamper with ciphertext

        try {
            decCipher.decrypt(ct);
            fail();
        } catch (GeneralSecurityException expected) {}
    }

    @Test
    public void cipherRejectsOutOfOrderOrSequenceMismatch() throws Exception {
        byte[] secret = new byte[64];
        PairingCipher encCipher = new PairingCipher(secret);
        PairingCipher decCipher = new PairingCipher(secret);

        byte[] ct1 = encCipher.encrypt("msg1".getBytes(StandardCharsets.UTF_8));
        byte[] ct2 = encCipher.encrypt("msg2".getBytes(StandardCharsets.UTF_8));

        // Decrypt ct2 first when expecting ct1
        try {
            decCipher.decrypt(ct2);
            fail();
        } catch (GeneralSecurityException expected) {}
    }
}
