package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.AdbChannel;
import org.scrcpyandroid.adb.AdbMessage;
import org.scrcpyandroid.adb.AdbProtocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AdbProtocolTest {

    private static final class FakeAdbChannel implements AdbChannel {
        private final ByteArrayInputStream in;

        FakeAdbChannel(byte[] bytes) {
            this.in = new ByteArrayInputStream(bytes);
        }

        @Override
        public void readx(byte[] buffer, int length) throws IOException {
            int offset = 0;
            while (offset < length) {
                int n = in.read(buffer, offset, length - offset);
                if (n < 0) {
                    throw new EOFException("Unexpected EOF");
                }
                offset += n;
            }
        }

        @Override
        public void writex(AdbMessage message) {
            // Not used by parseAdbMessage tests.
        }

        @Override
        public void close() {
            // No-op.
        }
    }

    private static byte[] buildRawHeader(int cmd, int arg0, int arg1, int length, int checksum, int magic) {
        return ByteBuffer.allocate(AdbProtocol.ADB_HEADER_LENGTH)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(cmd)
                .putInt(arg0)
                .putInt(arg1)
                .putInt(length)
                .putInt(checksum)
                .putInt(magic)
                .array();
    }

    private static byte[] concat(byte[] a, byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(a.length + b.length);
        out.write(a);
        out.write(b);
        return out.toByteArray();
    }

    @Test
    public void checksumUsesUnsignedBytes() {
        assertEquals(0, AdbMessage.checksum(new byte[0]));
        assertEquals(255 + 128 + 1, AdbMessage.checksum(new byte[]{(byte) 0xFF, (byte) 0x80, 0x01}));

        byte[] connectPayload = "host::\0".getBytes(StandardCharsets.UTF_8);
        int expected = 'h' + 'o' + 's' + 't' + ':' + ':';
        assertEquals(expected, AdbMessage.checksum(connectPayload));
    }

    @Test
    public void headerLayoutIs24BytesLittleEndian() {
        byte[] payload = "abc".getBytes(StandardCharsets.UTF_8);
        int cmd = AdbProtocol.CMD_WRTE;
        int arg0 = 0x11223344;
        int arg1 = 0x55667788;
        AdbMessage msg = new AdbMessage(cmd, arg0, arg1, payload);

        byte[] header = msg.getMessage();
        assertEquals(24, header.length);
        assertEquals(AdbProtocol.ADB_HEADER_LENGTH, header.length);

        ByteBuffer buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(cmd, buf.getInt(0));
        assertEquals(arg0, buf.getInt(4));
        assertEquals(arg1, buf.getInt(8));
        assertEquals(payload.length, buf.getInt(12));
        assertEquals('a' + 'b' + 'c', buf.getInt(16));
        assertEquals(cmd ^ 0xFFFFFFFF, buf.getInt(20));

        // Verify explicit little-endian byte ordering for arg0 (0x11223344).
        assertEquals((byte) 0x44, header[4]);
        assertEquals((byte) 0x33, header[5]);
        assertEquals((byte) 0x22, header[6]);
        assertEquals((byte) 0x11, header[7]);

        assertEquals(cmd, msg.getCommand());
        assertEquals(arg0, msg.getArg0());
        assertEquals(arg1, msg.getArg1());
        assertEquals(payload.length, msg.getPayloadLength());
        assertEquals('a' + 'b' + 'c', msg.getChecksum());
        assertEquals(cmd ^ 0xFFFFFFFF, msg.getMagic());
        assertArrayEquals(payload, msg.getPayload());
    }

    @Test
    public void messageWithoutPayloadHasZeroLengthAndChecksum() {
        AdbMessage msg = new AdbMessage(AdbProtocol.CMD_OKAY, 1, 2);
        assertEquals(0, msg.getPayloadLength());
        assertEquals(0, msg.getChecksum());
        assertNull(msg.getPayload());
        assertEquals(AdbProtocol.CMD_OKAY ^ 0xFFFFFFFF, msg.getMagic());
        assertTrue(AdbProtocol.validateMessage(msg));
    }

    @Test
    public void validateMessageChecksMagicAndChecksum() throws IOException {
        byte[] payload = "hello".getBytes(StandardCharsets.UTF_8);
        AdbMessage valid = new AdbMessage(AdbProtocol.CMD_WRTE, 1, 2, payload);
        assertTrue(AdbProtocol.validateMessage(valid));

        // Bad magic must fail validation.
        byte[] badMagicHeader = buildRawHeader(
                AdbProtocol.CMD_OKAY, 1, 2, 0, 0, AdbProtocol.CMD_OKAY ^ 0x12345678);
        AdbMessage badMagic = AdbMessage.parseAdbMessage(new FakeAdbChannel(badMagicHeader));
        assertFalse(AdbProtocol.validateMessage(badMagic));

        // Non-zero checksum mismatch must fail validation.
        byte[] badChecksumHeader = buildRawHeader(
                AdbProtocol.CMD_WRTE, 1, 2, payload.length, AdbMessage.checksum(payload) + 1,
                AdbProtocol.CMD_WRTE ^ 0xFFFFFFFF);
        AdbMessage badChecksum = AdbMessage.parseAdbMessage(
                new FakeAdbChannel(concat(badChecksumHeader, payload)));
        assertFalse(AdbProtocol.validateMessage(badChecksum));
    }

    @Test
    public void validateMessageAcceptsZeroChecksumForProtocolV1000001Tolerance() throws IOException {
        // Protocol >= 0x01000001 allows peers to omit the payload checksum (0).
        // validateMessage() intentionally accepts checksum == 0 on non-empty payloads.
        byte[] token = new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        byte[] header = buildRawHeader(
                AdbProtocol.CMD_AUTH,
                AdbProtocol.AUTH_TYPE_TOKEN,
                0,
                token.length,
                0,
                AdbProtocol.CMD_AUTH ^ 0xFFFFFFFF);

        AdbMessage msg = AdbMessage.parseAdbMessage(new FakeAdbChannel(concat(header, token)));
        assertEquals(token.length, msg.getPayloadLength());
        assertEquals(0, msg.getChecksum());
        assertTrue(AdbProtocol.validateMessage(msg));
    }

    @Test
    public void generateHelpersProduceExpectedMessages() throws IOException {
        AdbMessage connect = AdbProtocol.generateConnect();
        assertEquals(AdbProtocol.CMD_CNXN, connect.getCommand());
        assertEquals(AdbProtocol.CONNECT_VERSION, connect.getArg0());
        assertEquals(AdbProtocol.CONNECT_MAXDATA, connect.getArg1());
        assertArrayEquals("host::\0".getBytes(StandardCharsets.UTF_8), connect.getPayload());
        assertTrue(AdbProtocol.validateMessage(connect));

        byte[] sig = new byte[]{0x0A, 0x0B, 0x0C};
        AdbMessage auth = AdbProtocol.generateAuth(AdbProtocol.AUTH_TYPE_SIGNATURE, sig);
        assertEquals(AdbProtocol.CMD_AUTH, auth.getCommand());
        assertEquals(AdbProtocol.AUTH_TYPE_SIGNATURE, auth.getArg0());
        assertEquals(0, auth.getArg1());
        assertArrayEquals(sig, auth.getPayload());
        assertTrue(AdbProtocol.validateMessage(auth));

        AdbMessage open = AdbProtocol.generateOpen(7, "shell:echo hi");
        assertEquals(AdbProtocol.CMD_OPEN, open.getCommand());
        assertEquals(7, open.getArg0());
        assertEquals(0, open.getArg1());
        byte[] openPayload = open.getPayload();
        byte[] expectedDest = "shell:echo hi".getBytes(StandardCharsets.UTF_8);
        assertEquals(expectedDest.length + 1, openPayload.length);
        assertEquals(0, openPayload[openPayload.length - 1]);
        assertEquals("shell:echo hi", new String(openPayload, 0, openPayload.length - 1, StandardCharsets.UTF_8));
        assertTrue(AdbProtocol.validateMessage(open));

        byte[] data = new byte[]{1, 2, 3, 4};
        AdbMessage write = AdbProtocol.generateWrite(7, 99, data);
        assertEquals(AdbProtocol.CMD_WRTE, write.getCommand());
        assertEquals(7, write.getArg0());
        assertEquals(99, write.getArg1());
        assertArrayEquals(data, write.getPayload());
        assertTrue(AdbProtocol.validateMessage(write));

        AdbMessage ready = AdbProtocol.generateReady(7, 99);
        assertEquals(AdbProtocol.CMD_OKAY, ready.getCommand());
        assertEquals(7, ready.getArg0());
        assertEquals(99, ready.getArg1());
        assertEquals(0, ready.getPayloadLength());
        assertNull(ready.getPayload());
        assertTrue(AdbProtocol.validateMessage(ready));

        AdbMessage close = AdbProtocol.generateClose(7, 99);
        assertEquals(AdbProtocol.CMD_CLSE, close.getCommand());
        assertEquals(7, close.getArg0());
        assertEquals(99, close.getArg1());
        assertEquals(0, close.getPayloadLength());
        assertNull(close.getPayload());
        assertTrue(AdbProtocol.validateMessage(close));
    }

    @Test
    public void parseAdbMessageReadsValidHeaderAndPayload() throws IOException {
        byte[] payload = "localabstract:scrcpy_01234567\0".getBytes(StandardCharsets.UTF_8);
        AdbMessage original = AdbProtocol.generateWrite(12, 34, payload);
        byte[] wire = concat(original.getMessage(), original.getPayload());

        AdbMessage parsed = AdbMessage.parseAdbMessage(new FakeAdbChannel(wire));
        assertEquals(AdbProtocol.CMD_WRTE, parsed.getCommand());
        assertEquals(12, parsed.getArg0());
        assertEquals(34, parsed.getArg1());
        assertEquals(payload.length, parsed.getPayloadLength());
        assertEquals(original.getChecksum(), parsed.getChecksum());
        assertEquals(original.getMagic(), parsed.getMagic());
        assertArrayEquals(payload, parsed.getPayload());
        assertTrue(AdbProtocol.validateMessage(parsed));
    }

    @Test
    public void parseAdbMessageRejectsNegativePayloadLength() {
        byte[] header = buildRawHeader(
                AdbProtocol.CMD_WRTE, 1, 2, -1, 0, AdbProtocol.CMD_WRTE ^ 0xFFFFFFFF);
        try {
            AdbMessage.parseAdbMessage(new FakeAdbChannel(header));
            fail("Expected IOException for negative payload length");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("-1"));
        }
    }

    @Test
    public void parseAdbMessageRejectsPayloadExceedingMaxData() {
        int tooLarge = AdbProtocol.CONNECT_MAXDATA + 1;
        byte[] header = buildRawHeader(
                AdbProtocol.CMD_WRTE, 1, 2, tooLarge, 0, AdbProtocol.CMD_WRTE ^ 0xFFFFFFFF);
        try {
            AdbMessage.parseAdbMessage(new FakeAdbChannel(header));
            fail("Expected IOException for oversized payload length");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains(String.valueOf(tooLarge)));
        }
    }
}
