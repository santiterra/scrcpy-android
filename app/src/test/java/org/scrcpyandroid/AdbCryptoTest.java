package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.AdbBase64;
import org.scrcpyandroid.adb.AdbCrypto;

import java.io.File;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AdbCryptoTest {

    private static final AdbBase64 JVM_BASE64 = data -> Base64.getEncoder().encodeToString(data);

    /**
     * Reconstructs an {@link RSAPublicKey} from the 524-byte ADB RSAPublicKey struct
     * so we can verify signatures using the exact public key payload sent during AUTH.
     */
    private static RSAPublicKey decodeAdbPublicKeyStruct(byte[] struct) throws Exception {
        assertEquals(524, struct.length);
        ByteBuffer buf = ByteBuffer.wrap(struct).order(ByteOrder.LITTLE_ENDIAN);
        int len = buf.getInt();
        assertEquals(AdbCrypto.KEY_LENGTH_WORDS, len);

        buf.getInt(); // n0inv

        byte[] modulusBe = new byte[AdbCrypto.KEY_LENGTH_BYTES];
        for (int i = 0; i < AdbCrypto.KEY_LENGTH_WORDS; i++) {
            int word = buf.getInt();
            int beOffset = AdbCrypto.KEY_LENGTH_BYTES - (i + 1) * 4;
            modulusBe[beOffset] = (byte) (word >>> 24);
            modulusBe[beOffset + 1] = (byte) (word >>> 16);
            modulusBe[beOffset + 2] = (byte) (word >>> 8);
            modulusBe[beOffset + 3] = (byte) word;
        }

        // Skip rr[KEY_LENGTH_WORDS]
        buf.position(buf.position() + AdbCrypto.KEY_LENGTH_WORDS * 4);
        int exponent = buf.getInt();

        BigInteger modulus = new BigInteger(1, modulusBe);
        RSAPublicKeySpec spec = new RSAPublicKeySpec(modulus, BigInteger.valueOf(exponent));
        return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
    }

    @Test
    public void generateSignAndVerifyAuthTokenWithAdbPublicKey() throws Exception {
        AdbCrypto crypto = AdbCrypto.generateAdbKeyPair(JVM_BASE64);

        byte[] pubPayload = crypto.getAdbPublicKeyPayload();
        assertEquals(0, pubPayload[pubPayload.length - 1]);
        String pubText = new String(pubPayload, 0, pubPayload.length - 1, StandardCharsets.UTF_8);
        assertTrue(pubText.endsWith(" scrcpy-android@host"));

        String base64Part = pubText.substring(0, pubText.indexOf(' '));
        byte[] adbKeyStruct = Base64.getDecoder().decode(base64Part);
        RSAPublicKey publicKey = decodeAdbPublicKeyStruct(adbKeyStruct);

        // 20-byte SHA-1 token sent by adbd in AUTH_TYPE_TOKEN.
        byte[] token = new byte[20];
        for (int i = 0; i < token.length; i++) {
            token[i] = (byte) (i * 7 + 3);
        }

        byte[] signature = crypto.signAdbTokenPayload(token);
        assertEquals(AdbCrypto.KEY_LENGTH_BYTES, signature.length);

        // Verify signature using the public key decoded from the ADB wire payload.
        Cipher verifier = Cipher.getInstance("RSA/ECB/NoPadding");
        verifier.init(Cipher.DECRYPT_MODE, publicKey);
        byte[] decrypted = verifier.doFinal(signature);

        byte[] expectedPadded = new byte[AdbCrypto.SIGNATURE_PADDING.length + token.length];
        System.arraycopy(AdbCrypto.SIGNATURE_PADDING, 0, expectedPadded, 0, AdbCrypto.SIGNATURE_PADDING.length);
        System.arraycopy(token, 0, expectedPadded, AdbCrypto.SIGNATURE_PADDING.length, token.length);
        assertArrayEquals(expectedPadded, decrypted);
    }

    @Test
    public void saveAndLoadKeyPairPreservesPublicKeyAndSignatures() throws Exception {
        File dir = Files.createTempDirectory("adb-crypto-test").toFile();
        File privFile = new File(dir, "adbkey");
        File pubFile = new File(dir, "adbkey.pub");
        try {
            AdbCrypto original = AdbCrypto.generateAdbKeyPair(JVM_BASE64);
            original.saveAdbKeyPair(privFile, pubFile);

            AdbCrypto loaded = AdbCrypto.loadAdbKeyPair(JVM_BASE64, privFile, pubFile);
            assertArrayEquals(original.getAdbPublicKeyPayload(), loaded.getAdbPublicKeyPayload());

            byte[] token = new byte[20];
            Arrays.fill(token, (byte) 0x5A);
            assertArrayEquals(
                    original.signAdbTokenPayload(token),
                    loaded.signAdbTokenPayload(token));
        } finally {
            privFile.delete();
            pubFile.delete();
            dir.delete();
        }
    }
}
