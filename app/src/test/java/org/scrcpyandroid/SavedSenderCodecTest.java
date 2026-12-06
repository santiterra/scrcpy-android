package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.wifi.SavedSender;
import org.scrcpyandroid.wifi.SavedSenderCodec;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SavedSenderCodecTest {

    @Test
    public void roundTripCodecWithSpecialCharactersAndModes() {
        SavedSender s1 = new SavedSender(
                "id-1",
                "Sender \"One\", Special, \\/ \u4F8B",
                "mdns-1",
                "192.168.1.100",
                5555,
                5556,
                SavedSender.Mode.TLS,
                1000L
        );
        SavedSender s2 = new SavedSender(
                "id-2",
                "Sender Two",
                null,
                "10.0.0.5",
                5555,
                0,
                SavedSender.Mode.TCP_5555,
                2000L
        );

        List<SavedSender> original = Arrays.asList(s1, s2);
        String json = SavedSenderCodec.encodeList(original);
        assertNotNull(json);

        List<SavedSender> decoded = SavedSenderCodec.decodeList(json);
        assertEquals(2, decoded.size());
        assertEquals(s1.id, decoded.get(0).id);
        assertEquals(s1.displayName, decoded.get(0).displayName);
        assertEquals(s1.mode, decoded.get(0).mode);
        assertEquals(s2.id, decoded.get(1).id);
        assertEquals(s2.mode, decoded.get(1).mode);
    }

    @Test
    public void roundTripWithProfileFieldsAndPinning() {
        SavedSender original = new SavedSender(
                "id-1",
                "Test Sender",
                "service-1",
                "192.168.1.50",
                5555,
                37123,
                SavedSender.Mode.TLS,
                123456789L,
                true,
                1,
                2,
                Boolean.FALSE,
                "xbox"
        );

        String json = SavedSenderCodec.encodeList(Collections.singletonList(original));
        List<SavedSender> decodedList = SavedSenderCodec.decodeList(json);
        assertEquals(1, decodedList.size());
        SavedSender decoded = decodedList.get(0);

        assertEquals(original, decoded);
        assertTrue(decoded.pinned);
        assertEquals(1, decoded.resolutionIndex);
        assertEquals(2, decoded.bitrateIndex);
        assertEquals(Boolean.FALSE, decoded.audioEnabled);
        assertEquals("xbox", decoded.gamepadMode);
    }

    @Test
    public void legacyJsonCompatibilityDefaultsProfileFields() {
        String legacyJson = "[{\"id\":\"legacy-id\",\"displayName\":\"Legacy Sender\",\"lastIp\":\"10.0.0.5\",\"lastTcpPort\":5555}]";
        List<SavedSender> decodedList = SavedSenderCodec.decodeList(legacyJson);
        assertEquals(1, decodedList.size());
        SavedSender decoded = decodedList.get(0);

        assertEquals("legacy-id", decoded.id);
        assertEquals("Legacy Sender", decoded.displayName);
        assertFalse(decoded.pinned);
        assertEquals(-1, decoded.resolutionIndex);
        assertEquals(-1, decoded.bitrateIndex);
        assertNull(decoded.audioEnabled);
        assertNull(decoded.gamepadMode);
    }

    @Test
    public void upsertReplacesAndSortsPinnedFirstThenLastConnectedDesc() {
        SavedSender s1 = new SavedSender("id-1", "One", null, "1.1.1.1", 5555, 0, SavedSender.Mode.TCP_5555, 100L);
        SavedSender s2 = new SavedSender("id-2", "Two", null, "2.2.2.2", 5555, 0, SavedSender.Mode.TCP_5555, 300L);

        List<SavedSender> list = SavedSenderCodec.upsert(null, s1);
        list = SavedSenderCodec.upsert(list, s2);

        // s2 has higher lastConnectedMs, should be first
        assertEquals("id-2", list.get(0).id);

        // Pin s1 (even with older timestamp) -> pinned should come first
        list = SavedSenderCodec.upsert(list, s1.withPinned(true));
        assertEquals("id-1", list.get(0).id);

        // Unpin s1 and update with higher timestamp
        SavedSender s1Updated = new SavedSender("id-1", "One Updated", null, "1.1.1.1", 5555, 0, SavedSender.Mode.TCP_5555, 500L);
        list = SavedSenderCodec.upsert(list, s1Updated);

        assertEquals(2, list.size());
        assertEquals("id-1", list.get(0).id);
        assertEquals("One Updated", list.get(0).displayName);
        assertEquals(500L, list.get(0).lastConnectedMs);
    }

    @Test
    public void trailingGarbageAfterArrayReturnsEmptyList() {
        String jsonWithTrailing = "[{\"id\":\"1\",\"displayName\":\"A\",\"lastTcpPort\":5555}] trailing";
        List<SavedSender> decoded = SavedSenderCodec.decodeList(jsonWithTrailing);
        assertEquals(0, decoded.size());
    }

    @Test
    public void outOfRangePortsClampedToZero() {
        String json = "[{\"id\":\"1\",\"displayName\":\"A\",\"lastTcpPort\":-1,\"lastTlsPort\":70000}]";
        List<SavedSender> decoded = SavedSenderCodec.decodeList(json);
        assertEquals(1, decoded.size());
        assertEquals(0, decoded.get(0).lastTcpPort);
        assertEquals(0, decoded.get(0).lastTlsPort);
    }

    @Test
    public void encodeListSkipsNullEntriesCleanly() {
        SavedSender s1 = new SavedSender("id-1", "One", null, "1.1.1.1", 5555, 0, SavedSender.Mode.TCP_5555, 100L);
        List<SavedSender> listWithNulls = Arrays.asList(s1, null);
        String json = SavedSenderCodec.encodeList(listWithNulls);
        assertNotNull(json);
        List<SavedSender> decoded = SavedSenderCodec.decodeList(json);
        assertEquals(1, decoded.size());
        assertEquals("id-1", decoded.get(0).id);
    }
}
