package org.scrcpyandroid.scrcpy;

import org.scrcpyandroid.adb.AdbStream;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** Serializes scrcpy control messages and writes them on a dedicated thread. */
public final class ControlWriter {

    // ControlMessage types (must match scrcpy's protocol).
    public static final int TYPE_INJECT_KEYCODE = 0;
    public static final int TYPE_INJECT_TEXT = 1;
    public static final int TYPE_INJECT_TOUCH_EVENT = 2;
    public static final int TYPE_INJECT_SCROLL_EVENT = 3;
    public static final int TYPE_BACK_OR_SCREEN_ON = 4;
    public static final int TYPE_EXPAND_NOTIFICATION_PANEL = 5;
    public static final int TYPE_EXPAND_SETTINGS_PANEL = 6;
    public static final int TYPE_COLLAPSE_PANELS = 7;
    public static final int TYPE_GET_CLIPBOARD = 8;
    public static final int TYPE_SET_CLIPBOARD = 9;
    public static final int TYPE_SET_DISPLAY_POWER = 10;
    public static final int TYPE_ROTATE_DEVICE = 11;
    public static final int TYPE_UHID_CREATE = 12;
    public static final int TYPE_UHID_INPUT = 13;
    public static final int TYPE_UHID_DESTROY = 14;
    public static final int TYPE_START_APP = 16;
    public static final int TYPE_RESIZE_DISPLAY = 21;

    public static byte[] truncateUtf8(String text, int maxBytes) {
        if (text == null || text.isEmpty() || maxBytes <= 0) {
            return new byte[0];
        }
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length <= maxBytes) {
            return utf8;
        }
        int len = maxBytes;
        // Back up over UTF-8 continuation bytes: (b & 0xC0) == 0x80
        while (len > 0 && (utf8[len] & 0xC0) == 0x80) {
            len--;
        }
        byte[] truncated = new byte[len];
        System.arraycopy(utf8, 0, truncated, 0, len);
        return truncated;
    }

    public static byte[] encodeSetClipboard(long sequence, String text, boolean paste) {
        byte[] utf8 = truncateUtf8(text != null ? text : "", 256 * 1024);
        ByteBuffer b = ByteBuffer.allocate(1 + 8 + 1 + 4 + utf8.length).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_SET_CLIPBOARD);
        b.putLong(sequence);
        b.put((byte) (paste ? 1 : 0));
        b.putInt(utf8.length);
        b.put(utf8);
        return b.array();
    }

    public void sendSetClipboard(long sequence, String text, boolean paste) {
        enqueue(encodeSetClipboard(sequence, text, paste));
    }

    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MOVE = 2;
    public static final int ACTION_CANCEL = 3;
    public static final int ACTION_POINTER_DOWN = 5;
    public static final int ACTION_POINTER_UP = 6;

    private final AdbStream stream;
    private final BlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(1024);
    private final Thread thread;
    private volatile boolean running = true;

    public ControlWriter(AdbStream stream) {
        this.stream = stream;
        this.thread = new Thread(this::writeLoop, "scrcpy-control");
        this.thread.setDaemon(true);
    }

    public void start() {
        thread.start();
    }

    private void writeLoop() {
        while (running) {
            try {
                byte[] message = queue.poll(500, TimeUnit.MILLISECONDS);
                if (message == null) {
                    continue;
                }
                stream.write(message);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException e) {
                if (running) {
                    running = false;
                }
                return;
            }
        }
    }

    private void enqueue(byte[] message) {
        if (!running) {
            return;
        }
        if (!queue.offer(message)) {
            // The USB link is slower than the UI. Dropping a move is safe, but
            // dropping down/up could leave a finger stuck, so make room.
            if (message.length > 0 && (message[0] != TYPE_INJECT_TOUCH_EVENT
                    || (message[1] != ACTION_MOVE && message[1] != ACTION_CANCEL))) {
                queue.poll();
                queue.offer(message);
            }
        }
    }

    public void sendKeycode(int keycode, int action, int repeat, int metaState) {
        ByteBuffer b = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_INJECT_KEYCODE);
        b.put((byte) action);
        b.putInt(keycode);
        b.putInt(repeat);
        b.putInt(metaState);
        enqueue(b.array());
    }

    public void sendText(String text) {
        byte[] utf8 = truncateUtf8(text, 300);
        ByteBuffer b = ByteBuffer.allocate(5 + utf8.length).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_INJECT_TEXT);
        b.putInt(utf8.length);
        b.put(utf8);
        enqueue(b.array());
    }

    public void sendTouch(int action, long pointerId, int x, int y,
                          int screenWidth, int screenHeight, float pressure,
                          int actionButton, int buttons) {
        ByteBuffer b = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_INJECT_TOUCH_EVENT);
        b.put((byte) action);
        b.putLong(pointerId);
        b.putInt(x);
        b.putInt(y);
        b.putShort((short) screenWidth);
        b.putShort((short) screenHeight);
        b.putShort((short) (Math.max(0f, Math.min(1f, pressure)) * 0xFFFF));
        b.putInt(actionButton);
        b.putInt(buttons);
        enqueue(b.array());
    }

    public void sendScroll(int x, int y, int screenWidth, int screenHeight,
                           float hScroll, float vScroll, int buttons) {
        // The protocol uses 16.16 fixed point in [-1, 1].
        short h = (short) (Math.max(-1f, Math.min(1f, hScroll / 16f)) * 0x7FFF);
        short v = (short) (Math.max(-1f, Math.min(1f, vScroll / 16f)) * 0x7FFF);
        ByteBuffer b = ByteBuffer.allocate(21).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_INJECT_SCROLL_EVENT);
        b.putInt(x);
        b.putInt(y);
        b.putShort((short) screenWidth);
        b.putShort((short) screenHeight);
        b.putShort(h);
        b.putShort(v);
        b.putInt(buttons);
        enqueue(b.array());
    }

    public void sendBackOrScreenOn(int action) {
        enqueue(new byte[]{(byte) TYPE_BACK_OR_SCREEN_ON, (byte) action});
    }

    public void sendExpandNotificationPanel() {
        enqueue(new byte[]{(byte) TYPE_EXPAND_NOTIFICATION_PANEL});
    }

    public void sendExpandSettingsPanel() {
        enqueue(new byte[]{(byte) TYPE_EXPAND_SETTINGS_PANEL});
    }

    public void sendCollapsePanels() {
        enqueue(new byte[]{(byte) TYPE_COLLAPSE_PANELS});
    }

    public void sendRotateDevice() {
        enqueue(new byte[]{(byte) TYPE_ROTATE_DEVICE});
    }

    public void sendDisplayPower(boolean on) {
        enqueue(new byte[]{(byte) TYPE_SET_DISPLAY_POWER, (byte) (on ? 1 : 0)});
    }

    public void sendGetClipboard(int copyKey) {
        enqueue(new byte[]{(byte) TYPE_GET_CLIPBOARD, (byte) copyKey});
    }

    /** Creates a virtual HID device on the target (scrcpy UHID protocol). */
    public void sendUhidCreate(int id, int vendorId, int productId, String name, byte[] reportDescriptor) {
        byte[] nameBytes = truncateUtf8(name, 127);
        int size = 1 + 2 + 2 + 2 + 1 + nameBytes.length + 2 + reportDescriptor.length;
        ByteBuffer b = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_UHID_CREATE);
        b.putShort((short) id);
        b.putShort((short) vendorId);
        b.putShort((short) productId);
        b.put((byte) nameBytes.length);
        b.put(nameBytes);
        b.putShort((short) reportDescriptor.length);
        b.put(reportDescriptor);
        enqueue(b.array());
    }

    public void sendUhidInput(int id, byte[] data) {
        if (data.length > 4096) {
            return;
        }
        ByteBuffer b = ByteBuffer.allocate(5 + data.length).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_UHID_INPUT);
        b.putShort((short) id);
        b.putShort((short) data.length);
        b.put(data);
        enqueue(b.array());
    }

    public void sendUhidDestroy(int id) {
        ByteBuffer b = ByteBuffer.allocate(3).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_UHID_DESTROY);
        b.putShort((short) id);
        enqueue(b.array());
    }

    public static byte[] encodeStartApp(String name) {
        byte[] utf8 = name != null ? name.getBytes(StandardCharsets.UTF_8) : new byte[0];
        int len = Math.min(255, utf8.length);
        ByteBuffer b = ByteBuffer.allocate(2 + len).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_START_APP);
        b.put((byte) len);
        b.put(utf8, 0, len);
        return b.array();
    }

    public void sendStartApp(String name) {
        enqueue(encodeStartApp(name));
    }

    public static byte[] encodeResizeDisplay(int width, int height) {
        ByteBuffer b = ByteBuffer.allocate(5).order(ByteOrder.BIG_ENDIAN);
        b.put((byte) TYPE_RESIZE_DISPLAY);
        b.putShort((short) width);
        b.putShort((short) height);
        return b.array();
    }

    public void sendResizeDisplay(int width, int height) {
        enqueue(encodeResizeDisplay(width, height));
    }

    public void stop() {
        running = false;
        thread.interrupt();
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }
}
