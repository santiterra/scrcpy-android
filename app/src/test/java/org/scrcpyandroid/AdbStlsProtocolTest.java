package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.AdbMessage;
import org.scrcpyandroid.adb.AdbProtocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
        AdbMessage bad = AdbMessage.parseAdbMessage(new org.scrcpyandroid.adb.AdbChannel() {
            int pos = 0;
            @Override public void readx(byte[] buffer, int length) {
                System.arraycopy(corrupted, pos, buffer, 0, length);
                pos += length;
            }
            @Override public void writex(AdbMessage message) {}
            @Override public void close() {}
        });
        assertFalse(AdbProtocol.validateMessage(bad));
    }
}
