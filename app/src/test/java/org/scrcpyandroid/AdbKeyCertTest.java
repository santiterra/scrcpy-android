package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.AdbKeyCert;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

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

    @Test
    public void clientSslContextCompletesTls13MutualAuthHandshake() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        X509Certificate cert = AdbKeyCert.generateSelfSignedCert(kp, "adb-test", System.currentTimeMillis());

        SSLContext clientCtx = AdbKeyCert.createClientSslContext(kp, cert);
        assertNotNull(clientCtx);

        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setKeyEntry("server", kp.getPrivate(), new char[0], new Certificate[] { cert });
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, new char[0]);
        SSLContext serverCtx = SSLContext.getInstance("TLSv1.3");
        serverCtx.init(kmf.getKeyManagers(), new TrustManager[] { new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        } }, null);

        AtomicReference<Throwable> serverErr = new AtomicReference<>();
        AtomicReference<Certificate[]> peerCerts = new AtomicReference<>();
        try (SSLServerSocket server = (SSLServerSocket) serverCtx.getServerSocketFactory().createServerSocket(0)) {
            server.setNeedClientAuth(true);
            server.setEnabledProtocols(new String[] { "TLSv1.3" });
            int port = server.getLocalPort();

            Thread t = new Thread(() -> {
                try (SSLSocket s = (SSLSocket) server.accept()) {
                    s.setSoTimeout(5000);
                    s.startHandshake();
                    peerCerts.set(s.getSession().getPeerCertificates());
                } catch (Throwable err) {
                    serverErr.set(err);
                }
            });
            t.setDaemon(true);
            t.start();

            try (SSLSocket client = (SSLSocket) clientCtx.getSocketFactory().createSocket("127.0.0.1", port)) {
                client.setSoTimeout(5000);
                client.setEnabledProtocols(new String[] { "TLSv1.3" });
                client.startHandshake();
                assertEquals("TLSv1.3", client.getSession().getProtocol());
            }
            t.join(3000);
            assertNull("Server handshake failed: " + serverErr.get(), serverErr.get());
            assertNotNull(peerCerts.get());
            assertEquals(1, peerCerts.get().length);
            assertEquals(kp.getPublic(), peerCerts.get()[0].getPublicKey());
        }
    }
}
