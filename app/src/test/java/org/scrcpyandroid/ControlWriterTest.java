package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.scrcpy.ControlWriter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class ControlWriterTest {

    @Test
    public void truncateUtf8AsciiAndMultibyte() {
        // ASCII
        String ascii = "Hello world";
        assertArrayEquals(ascii.getBytes(StandardCharsets.UTF_8), ControlWriter.truncateUtf8(ascii, 100));
        assertArrayEquals("Hello".getBytes(StandardCharsets.UTF_8), ControlWriter.truncateUtf8(ascii, 5));

        // 2-byte accented Spanish characters (e.g. 'á' is 2 bytes: C3 A1)
        String spanish = "Hola áéíóú";
        byte[] truncatedSpanish = ControlWriter.truncateUtf8(spanish, 6);
        String decodedSpanish = new String(truncatedSpanish, StandardCharsets.UTF_8);
        // Should not split 'á' mid-sequence
        assertEquals("Hola ", decodedSpanish);

        // 3-byte CJK
        String cjk = "你好世界";
        byte[] truncatedCjk = ControlWriter.truncateUtf8(cjk, 5); // '你' is 3 bytes, so 5 bytes only fits 1 char ('你')
        assertEquals("你", new String(truncatedCjk, StandardCharsets.UTF_8));

        // 4-byte emoji
        String emoji = "😀🚀";
        byte[] truncatedEmoji = ControlWriter.truncateUtf8(emoji, 4); // '😀' is 4 bytes
        assertEquals("😀", new String(truncatedEmoji, StandardCharsets.UTF_8));

        // Zero and negative maxBytes
        assertEquals(0, ControlWriter.truncateUtf8("abc", 0).length);
        assertEquals(0, ControlWriter.truncateUtf8("abc", -5).length);
    }

    @Test
    public void encodeSetClipboardFormat() {
        long sequence = 42L;
        String text = "test-clip";
        boolean paste = true;

        byte[] packet = ControlWriter.encodeSetClipboard(sequence, text, paste);
        ByteBuffer b = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN);

        assertEquals(ControlWriter.TYPE_SET_CLIPBOARD, b.get() & 0xFF);
        assertEquals(sequence, b.getLong());
        assertEquals(1, b.get() & 0xFF);

        int len = b.getInt();
        byte[] utf8Bytes = new byte[len];
        b.get(utf8Bytes);
        assertEquals(text, new String(utf8Bytes, StandardCharsets.UTF_8));
    }
}
