package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.pairing.PairingPacketHeader;
import org.scrcpyandroid.adb.pairing.PeerInfo;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class PairingPacketTest {

    @Test
    public void pairingPacketHeaderEncodeDecodeRoundTrip() throws Exception {
        byte[] encoded = PairingPacketHeader.encode(PairingPacketHeader.TYPE_SPAKE2_MSG, 32);
        assertEquals(6, encoded.length);

        PairingPacketHeader header = PairingPacketHeader.decode(encoded);
        assertEquals(PairingPacketHeader.CURRENT_VERSION, header.version);
        assertEquals(PairingPacketHeader.TYPE_SPAKE2_MSG, header.type);
        assertEquals(32, header.payloadSize);

        ByteArrayInputStream in = new ByteArrayInputStream(encoded);
        PairingPacketHeader readHeader = PairingPacketHeader.readFrom(in);
        assertEquals(header.type, readHeader.type);
        assertEquals(header.payloadSize, readHeader.payloadSize);
    }

    @Test
    public void pairingPacketHeaderRejectsInvalid() {
        try {
            PairingPacketHeader.decode(new byte[5]);
            fail();
        } catch (IllegalArgumentException expected) {}

        try {
            // Invalid version 2
            PairingPacketHeader.decode(new byte[] { 2, 0, 0, 0, 0, 32 });
            fail();
        } catch (IllegalArgumentException expected) {}

        try {
            // Negative payload size (-1 encoded)
            PairingPacketHeader.encode(PairingPacketHeader.TYPE_PEER_INFO, -1);
            fail();
        } catch (IllegalArgumentException expected) {}

        try {
            // Oversized payload size
            PairingPacketHeader.encode(PairingPacketHeader.TYPE_PEER_INFO, PairingPacketHeader.MAX_PAYLOAD_SIZE + 1);
            fail();
        } catch (IllegalArgumentException expected) {}
    }

    @Test
    public void peerInfoEncodeDecodeRoundTrip() {
        String guid = "test-device-guid-12345";
        byte[] data = guid.getBytes(StandardCharsets.UTF_8);

        byte[] record = PeerInfo.encode(PeerInfo.ADB_DEVICE_GUID, data);
        assertEquals(PeerInfo.RECORD_SIZE, record.length);
        assertEquals(PeerInfo.ADB_DEVICE_GUID, record[0]);

        PeerInfo peerInfo = PeerInfo.decode(record);
        assertEquals(PeerInfo.ADB_DEVICE_GUID, peerInfo.type);
        assertEquals(guid, peerInfo.dataAsString());
    }

    @Test
    public void peerInfoRsaPubKeyAndOversizedRejection() {
        byte[] rsaKey = new byte[100];
        byte[] record = PeerInfo.encode(PeerInfo.ADB_RSA_PUB_KEY, rsaKey);
        assertEquals(PeerInfo.ADB_RSA_PUB_KEY, record[0]);

        PeerInfo decoded = PeerInfo.decode(record);
        assertEquals(PeerInfo.ADB_RSA_PUB_KEY, decoded.type);

        try {
            new PeerInfo(PeerInfo.ADB_DEVICE_GUID, new byte[10]);
            fail();
        } catch (IllegalArgumentException expected) {}
    }

    @Test
    public void pairingPacketHeaderReadFromThrowsEofOnTruncated() {
        byte[] truncated = new byte[2];
        ByteArrayInputStream in = new ByteArrayInputStream(truncated);
        try {
            PairingPacketHeader.readFrom(in);
            fail();
        } catch (Exception expected) {}
    }
}
