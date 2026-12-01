package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.pairing.Spake2Context;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

public class Spake2ProtocolTest {

    @Test
    public void spake2LoopbackSuccess() throws Exception {
        byte[] password = "secret-pairing-pin".getBytes(StandardCharsets.UTF_8);

        Spake2Context client = new Spake2Context(Spake2Context.Role.CLIENT, password);
        Spake2Context server = new Spake2Context(Spake2Context.Role.SERVER, password);

        byte[] clientMsg = client.generateMessage();
        byte[] serverMsg = server.generateMessage();

        byte[] clientKey = client.processMessage(serverMsg);
        byte[] serverKey = server.processMessage(clientMsg);

        assertArrayEquals(clientKey, serverKey);
    }

    @Test
    public void spake2MismatchedPasswordProducesDifferentKeys() throws Exception {
        byte[] clientPassword = "pin-one".getBytes(StandardCharsets.UTF_8);
        byte[] serverPassword = "pin-two".getBytes(StandardCharsets.UTF_8);

        Spake2Context client = new Spake2Context(Spake2Context.Role.CLIENT, clientPassword);
        Spake2Context server = new Spake2Context(Spake2Context.Role.SERVER, serverPassword);

        byte[] clientMsg = client.generateMessage();
        byte[] serverMsg = server.generateMessage();

        byte[] clientKey = client.processMessage(serverMsg);
        byte[] serverKey = server.processMessage(clientMsg);

        assertFalse(java.util.Arrays.equals(clientKey, serverKey));
    }

    @Test
    public void spake2RejectsInvalidPeerMessageLength() throws Exception {
        Spake2Context client = new Spake2Context(Spake2Context.Role.CLIENT, "pin".getBytes(StandardCharsets.UTF_8));
        client.generateMessage();

        try {
            client.processMessage(new byte[16]);
            fail();
        } catch (java.security.GeneralSecurityException | IllegalArgumentException expected) {}
    }

    @Test
    public void spake2TranscriptUses64BytePasswordHashAndExactClientServerNames() throws Exception {
        org.junit.Assert.assertEquals("adb pair client", Spake2Context.CLIENT_NAME);
        org.junit.Assert.assertEquals("adb pair server", Spake2Context.SERVER_NAME);

        byte[] password = "123456".getBytes(StandardCharsets.UTF_8);
        Spake2Context client = new Spake2Context(Spake2Context.Role.CLIENT, password);
        Spake2Context server = new Spake2Context(Spake2Context.Role.SERVER, password);

        byte[] clientMsg = client.generateMessage();
        byte[] serverMsg = server.generateMessage();

        byte[] clientKey = client.processMessage(serverMsg);
        byte[] serverKey = server.processMessage(clientMsg);

        org.junit.Assert.assertEquals(64, clientKey.length);
        assertArrayEquals(clientKey, serverKey);
    }

    @Test
    public void spake2RejectsZeroSharedPointWhenPeerSendsPureMask() throws Exception {
        byte[] password = "password".getBytes(StandardCharsets.UTF_8);
        Spake2Context client = new Spake2Context(Spake2Context.Role.CLIENT, password);
        client.generateMessage();

        // Construct peerMsg = w * N (which makes unmasked = peerMsg - w*N = identity -> sharedK = identity)
        net.i2p.crypto.eddsa.spec.EdDSANamedCurveSpec spec =
                net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable.getByName(
                        net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable.ED_25519);
        byte[] hash = java.security.MessageDigest.getInstance("SHA-512").digest(password);
        byte[] w = spec.getScalarOps().reduce(hash);
        byte[] nBytes = new byte[32];
        String nHex = "10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778";
        for (int i = 0; i < 32; i++) {
            nBytes[i] = (byte) Integer.parseInt(nHex.substring(i * 2, i * 2 + 2), 16);
        }
        byte[] pureMask = spec.getCurve().createPoint(nBytes, true).scalarMultiply(w).toByteArray();

        try {
            client.processMessage(pureMask);
            fail("Expected GeneralSecurityException for identity shared point");
        } catch (java.security.GeneralSecurityException expected) {
            // Expected
        }
    }
}
