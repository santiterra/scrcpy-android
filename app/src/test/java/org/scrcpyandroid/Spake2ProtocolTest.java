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
}
