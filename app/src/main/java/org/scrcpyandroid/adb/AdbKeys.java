package org.scrcpyandroid.adb;

import android.content.Context;
import android.util.Base64;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;

/** Persists the RSA key used by the ADB authentication. */
public final class AdbKeys {

    private static final String PRIVATE_KEY = "adbkey";
    private static final String PUBLIC_KEY = "adbkey.pub";

    private AdbKeys() {
    }

    public static final AdbBase64 BASE64 = new AdbBase64() {
        @Override
        public String encodeToString(byte[] data) {
            return Base64.encodeToString(data, Base64.NO_WRAP);
        }
    };

    public static AdbCrypto loadOrCreate(Context context) throws IOException, GeneralSecurityException {
        File privateFile = new File(context.getFilesDir(), PRIVATE_KEY);
        File publicFile = new File(context.getFilesDir(), PUBLIC_KEY);

        if (privateFile.isFile() && publicFile.isFile()
                && privateFile.length() > 0 && publicFile.length() > 0) {
            try {
                return AdbCrypto.loadAdbKeyPair(BASE64, privateFile, publicFile);
            } catch (Exception ignored) {
                // Corrupt or from an older version: regenerate below.
                privateFile.delete();
                publicFile.delete();
            }
        }

        AdbCrypto crypto = AdbCrypto.generateAdbKeyPair(BASE64);
        crypto.saveAdbKeyPair(privateFile, publicFile);
        return crypto;
    }
}
