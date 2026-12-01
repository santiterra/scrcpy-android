package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.AdbKeyCert;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class AdbKeyCertTest {

    @Test
    public void generateSelfSignedCertCreatesValidVersion3Cert() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        long now = System.currentTimeMillis();
        X509Certificate cert = AdbKeyCert.generateSelfSignedCert(kp, "scrcpy-test", now);

        assertNotNull(cert);
        assertEquals(3, cert.getVersion());
        assertEquals(kp.getPublic(), cert.getPublicKey());
        cert.verify(kp.getPublic());
    }
}
