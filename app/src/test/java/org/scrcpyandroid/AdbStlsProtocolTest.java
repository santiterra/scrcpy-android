package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.AdbChannel;
import org.scrcpyandroid.adb.AdbConnection;
import org.scrcpyandroid.adb.AdbCrypto;
import org.scrcpyandroid.adb.AdbKeyCert;
import org.scrcpyandroid.adb.AdbMessage;
import org.scrcpyandroid.adb.AdbProtocol;
import org.scrcpyandroid.adb.TcpAdbChannel;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AdbStlsProtocolTest {

    @Test
    public void stlsConstantsAndGeneration() {
        assertEquals(0x534C5453, AdbProtocol.CMD_STLS);
        assertEquals(0x01000000, AdbProtocol.STLS_VERSION);

        AdbMessage stls = AdbProtocol.generateStls();
        assertEquals(AdbProtocol.CMD_STLS, stls.getCommand());
        assertEquals(AdbProtocol.STLS_VERSION, stls.getArg0());
        assertEquals(0, stls.getArg1());
        assertEquals(0, stls.getPayloadLength());
        assertEquals(AdbProtocol.CMD_STLS ^ 0xFFFFFFFF, stls.getMagic());
        assertTrue(AdbProtocol.validateMessage(stls));
    }

    @Test
    public void stlsWireEncodingAndBadMagicRejected() throws Exception {
        AdbMessage stls = AdbProtocol.generateStls();
        byte[] header = stls.getMessage();
        assertEquals(AdbProtocol.ADB_HEADER_LENGTH, header.length);
        // Corrupt magic bytes (offset 20..23)
        byte[] corrupted = header.clone();
        corrupted[20] ^= (byte) 0xFF;
        AdbMessage bad = AdbMessage.parseAdbMessage(new AdbChannel() {
            int pos = 0;

            @Override
            public void readx(byte[] buffer, int length) {
                System.arraycopy(corrupted, pos, buffer, 0, length);
                pos += length;
            }

            @Override
            public void writex(AdbMessage message) {
            }

            @Override
            public void close() {
            }
        });
        assertFalse(AdbProtocol.validateMessage(bad));
    }

    @Test
    public void adbConnectionRejectsUnexpectedStlsWhenSslContextNull() throws Exception {
        AdbCrypto crypto = AdbCrypto.generateAdbKeyPair(Base64.getEncoder()::encodeToString);
        try (ServerSocket ss = new ServerSocket(0)) {
            int port = ss.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (Socket sock = ss.accept()) {
                    TcpAdbChannel serverChannel = new TcpAdbChannel(sock);
                    AdbMessage cnxn = AdbMessage.parseAdbMessage(serverChannel);
                    assertEquals(AdbProtocol.CMD_CNXN, cnxn.getCommand());
                    serverChannel.writex(AdbProtocol.generateStls());
                    Thread.sleep(200);
                } catch (Exception ignored) {
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            Socket clientSock = new Socket("127.0.0.1", port);
            clientSock.setSoTimeout(5000);
            TcpAdbChannel channel = new TcpAdbChannel(clientSock);
            AdbConnection conn = AdbConnection.create(channel, crypto, null, null, 0);
            try {
                conn.connect();
                fail("Expected IOException when peer sends STLS without SSLContext");
            } catch (IOException expected) {
                // Expected
            } finally {
                conn.close();
            }
        }
    }

    @Test
    public void adbStlsEndToEndLoopbackUpgradeSucceeds() throws Exception {
        AdbCrypto crypto = AdbCrypto.generateAdbKeyPair(Base64.getEncoder()::encodeToString);
        KeyPair kp = crypto.getKeyPair();
        X509Certificate cert = AdbKeyCert.generateSelfSignedCert(kp, "test", System.currentTimeMillis());

        SSLContext clientSslContext = AdbKeyCert.createClientSslContext(kp, cert);
        SSLContext serverSslContext = createServerSslContext(kp, cert);

        AtomicReference<Throwable> serverError = new AtomicReference<>();
        try (ServerSocket ss = new ServerSocket(0)) {
            int port = ss.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (Socket rawSock = ss.accept()) {
                    rawSock.setSoTimeout(5000);
                    TcpAdbChannel plainChannel = new TcpAdbChannel(rawSock);
                    AdbMessage clientCnxn = AdbMessage.parseAdbMessage(plainChannel);
                    assertEquals(AdbProtocol.CMD_CNXN, clientCnxn.getCommand());

                    // Request STLS upgrade and wait for client's STLS ack
                    plainChannel.writex(AdbProtocol.generateStls());
                    AdbMessage clientStls = AdbMessage.parseAdbMessage(plainChannel);
                    assertEquals(AdbProtocol.CMD_STLS, clientStls.getCommand());
                    assertEquals(AdbProtocol.STLS_VERSION, clientStls.getArg0());

                    // Upgrade server side in-place to TLS 1.3 with client auth
                    SSLSocket serverSsl = (SSLSocket) serverSslContext.getSocketFactory()
                            .createSocket(rawSock, "127.0.0.1", port, true);
                    serverSsl.setUseClientMode(false);
                    serverSsl.setNeedClientAuth(true);
                    serverSsl.setEnabledProtocols(new String[] { "TLSv1.3" });
                    serverSsl.startHandshake();

                    TcpAdbChannel tlsChannel = new TcpAdbChannel(serverSsl);
                    tlsChannel.writex(AdbProtocol.generateMessage(
                            AdbProtocol.CMD_CNXN,
                            AdbProtocol.CONNECT_VERSION,
                            AdbProtocol.CONNECT_MAXDATA,
                            "device::ro.product.model=TestSender;\0".getBytes("UTF-8")));
                    Thread.sleep(200);
                    serverSsl.close();
                } catch (Throwable t) {
                    serverError.set(t);
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            Socket clientSock = new Socket("127.0.0.1", port);
            clientSock.setSoTimeout(5000);
            TcpAdbChannel channel = new TcpAdbChannel(clientSock);
            AdbConnection conn = AdbConnection.create(
                    channel, crypto, clientSslContext, "127.0.0.1", port);
            try {
                conn.connect();
                assertTrue(conn.isConnected());
                assertTrue(conn.getDeviceBanner().contains("TestSender"));
            } finally {
                conn.close();
            }
            serverThread.join(3000);
            assertNull("Server thread failed: " + serverError.get(), serverError.get());
        }
    }

    private static SSLContext createServerSslContext(KeyPair kp, X509Certificate cert) throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setKeyEntry("server", kp.getPrivate(), new char[0], new Certificate[] { cert });
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, new char[0]);
        X509TrustManager trustAll = new X509TrustManager() {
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
        };
        SSLContext ctx = SSLContext.getInstance("TLSv1.3");
        ctx.init(kmf.getKeyManagers(), new TrustManager[] { trustAll }, null);
        return ctx;
    }
}
