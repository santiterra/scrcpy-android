package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.adb.SyncClient;

import static org.junit.Assert.assertEquals;

public class SyncClientTest {

    @Test
    public void testParseStatSizeValid() {
        byte[] response = new byte[16];
        response[0] = 'S';
        response[1] = 'T';
        response[2] = 'A';
        response[3] = 'T';
        // mode = 0100644 (33188)
        response[4] = (byte) 33188;
        response[5] = (byte) (33188 >> 8);
        response[6] = 0;
        response[7] = 0;
        // size = 123456
        response[8] = (byte) 123456;
        response[9] = (byte) (123456 >> 8);
        response[10] = (byte) (123456 >> 16);
        response[11] = (byte) (123456 >> 24);
        // mtime = 0
        assertEquals(123456L, SyncClient.parseStatSize(response));
    }

    @Test
    public void testParseStatSizeMissingFile() {
        byte[] response = new byte[16]; // all zeros -> mode=0, size=0, mtime=0
        response[0] = 'S';
        response[1] = 'T';
        response[2] = 'A';
        response[3] = 'T';
        assertEquals(-1L, SyncClient.parseStatSize(response));
    }

    @Test
    public void testParseStatSizeFailResponse() {
        byte[] response = new byte[8];
        response[0] = 'F';
        response[1] = 'A';
        response[2] = 'I';
        response[3] = 'L';
        assertEquals(-1L, SyncClient.parseStatSize(response));
    }

    @Test
    public void testParseStatSizeNullOrTruncated() {
        assertEquals(-1L, SyncClient.parseStatSize(null));
        assertEquals(-1L, SyncClient.parseStatSize(new byte[10]));
    }

    @Test
    public void testParseStatSizeUnsigned32() {
        byte[] response = new byte[16];
        response[0] = 'S';
        response[1] = 'T';
        response[2] = 'A';
        response[3] = 'T';
        response[4] = 1; // mode non-zero
        // size = 0xFFFFFFFF (-1 signed, but treated as unsigned 4GB-1)
        response[8] = (byte) 0xFF;
        response[9] = (byte) 0xFF;
        response[10] = (byte) 0xFF;
        response[11] = (byte) 0xFF;

        assertEquals(0xFFFFFFFFL, SyncClient.parseStatSize(response));
    }
}
