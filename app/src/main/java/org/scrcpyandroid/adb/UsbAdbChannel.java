package org.scrcpyandroid.adb;

import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbRequest;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ADB transport over a USB bulk pair.
 *
 * <p>FunctionFS (the gadget backend used by modern adbd) treats each host bulk
 * transfer as a discrete unit. The ADB 24-byte header and its payload are sent
 * as separate transfers, with an explicit zero-length packet when a transfer
 * ends exactly on a packet boundary.</p>
 *
 * <p>Reads use an asynchronous {@link UsbRequest} rather than a blocking
 * {@code bulkTransfer}. A queued request can be cancelled, and it reports the
 * exact short packet that adbd sent. A blocking transfer with a large buffer
 * can time out and discard that short packet, which loses the AUTH token.</p>
 */
public final class UsbAdbChannel implements AdbChannel {

    private static final int CHUNK = 16 * 1024;
    private static final int IO_TIMEOUT_MS = 5000;
    private static final long WAIT_SLICE_MS = 100L;
    private static final byte[] EMPTY = new byte[0];

    private final UsbDeviceConnection connection;
    private final UsbInterface usbInterface;
    private final UsbEndpoint endpointIn;
    private final UsbEndpoint endpointOut;
    private final int inputPacketSize;
    private final int outputPacketSize;

    private final Object writeLock = new Object();
    private final Object readLock = new Object();

    private final ByteBuffer readDirectBuffer = ByteBuffer.allocateDirect(CHUNK);
    private final byte[] readBuffer = new byte[CHUNK];
    private UsbRequest readRequest;
    private int readPosition;
    private int readLength;

    private volatile boolean closed;
    private final AtomicBoolean closeStarted = new AtomicBoolean(false);

    public UsbAdbChannel(UsbDeviceConnection connection, UsbInterface usbInterface,
                         UsbEndpoint endpointIn, UsbEndpoint endpointOut) {
        this.connection = connection;
        this.usbInterface = usbInterface;
        this.endpointIn = endpointIn;
        this.endpointOut = endpointOut;
        this.inputPacketSize = Math.max(1, endpointIn.getMaxPacketSize());
        this.outputPacketSize = Math.max(1, endpointOut.getMaxPacketSize());
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void readx(byte[] buffer, int length) throws IOException {
        int offset = 0;
        while (offset < length) {
            if (closed) {
                throw new IOException("USB ADB channel closed");
            }
            if (readPosition < readLength) {
                int count = Math.min(length - offset, readLength - readPosition);
                System.arraycopy(readBuffer, readPosition, buffer, offset, count);
                readPosition += count;
                offset += count;
                continue;
            }
            int wanted = Math.min(CHUNK, roundUp(Math.min(length - offset, CHUNK), inputPacketSize));
            int read = receive(wanted, IO_TIMEOUT_MS);
            if (read <= 0) {
                continue;
            }
            readPosition = 0;
            readLength = read;
        }
    }

    /** One asynchronous bulk IN transfer, returning the exact number of bytes received. */
    private int receive(int wanted, int timeoutMs) throws IOException {
        synchronized (readLock) {
            if (closed) {
                throw new IOException("USB ADB channel closed");
            }
            if (readRequest == null) {
                UsbRequest created = new UsbRequest();
                if (!created.initialize(connection, endpointIn)) {
                    throw new IOException("No se pudo inicializar la lectura USB");
                }
                readRequest = created;
            }
            UsbRequest request = readRequest;
            readDirectBuffer.clear();
            readDirectBuffer.limit(wanted);
            if (!request.queue(readDirectBuffer, wanted)) {
                throw new IOException("No se pudo encolar la lectura USB");
            }

            long deadlineNanos = System.nanoTime() + timeoutMs * 1_000_000L;
            while (true) {
                if (closed) {
                    request.cancel();
                    throw new IOException("USB ADB channel closed");
                }
                long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) {
                    request.cancel();
                    throw new SocketTimeoutException("USB ADB read timeout");
                }
                long sliceMs = Math.min(WAIT_SLICE_MS, remainingMs);
                try {
                    UsbRequest completed = connection.requestWait(sliceMs);
                    if (closed || completed != request) {
                        throw new IOException("La lectura USB falló o el dispositivo se desconectó");
                    }
                    int count = readDirectBuffer.position();
                    readDirectBuffer.flip();
                    readDirectBuffer.get(readBuffer, 0, count);
                    return count;
                } catch (TimeoutException ignored) {
                    // Continue polling in short slices until deadline or close.
                }
            }
        }
    }

    @Override
    public void writex(AdbMessage message) throws IOException {
        byte[] header = message.getMessage();
        byte[] payload = message.getPayload();
        synchronized (writeLock) {
            // Header and payload in separate USB transfers, as FunctionFS expects.
            send(header);
            if (payload != null && payload.length > 0) {
                send(payload);
            }
        }
    }

    private void send(byte[] data) throws IOException {
        int offset = 0;
        while (offset < data.length) {
            int count = Math.min(CHUNK, data.length - offset);
            if (closed) {
                throw new IOException("USB ADB channel closed");
            }
            int written;
            try {
                written = connection.bulkTransfer(endpointOut, data, offset, count, IO_TIMEOUT_MS);
            } catch (RuntimeException e) {
                throw new IOException("Error de escritura USB: " + e.getMessage(), e);
            }
            if (written <= 0) {
                throw new IOException("El dispositivo USB no aceptó la escritura ADB");
            }
            offset += written;
        }
        // FunctionFS does not synthesize a short packet for an aligned payload.
        if (data.length > 0 && data.length % outputPacketSize == 0) {
            int written;
            try {
                written = connection.bulkTransfer(endpointOut, EMPTY, 0, 0, IO_TIMEOUT_MS);
            } catch (RuntimeException e) {
                throw new IOException("Error enviando paquete USB vacío: " + e.getMessage(), e);
            }
            if (written != 0) {
                throw new IOException("Falló el paquete USB vacío");
            }
        }
    }

    private static int roundUp(int size, int packet) {
        return ((size + packet - 1) / packet) * packet;
    }

    /**
     * Idempotent and safe against concurrent callers. Marks the channel closed,
     * then waits for any in-flight RX ({@code requestWait} slice, at most
     * {@link #WAIT_SLICE_MS}) and TX (up to 3 × {@link #IO_TIMEOUT_MS} ≈ 15 s
     * for header, payload, and ZLP) to leave before the native connection is
     * freed. Must not be called from the UI thread.
     */
    @Override
    public void close() throws IOException {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        closed = true;
        synchronized (readLock) {
            if (readRequest != null) {
                readRequest.close();
                readRequest = null;
            }
            // Writers check `closed` per chunk, so taking the lock here only
            // waits for the single bulkTransfer that may already be in flight.
            synchronized (writeLock) {
                releaseConnection();
            }
        }
    }

    private void releaseConnection() {
        try {
            connection.releaseInterface(usbInterface);
        } catch (RuntimeException ignored) {
        }
        try {
            connection.close();
        } catch (RuntimeException ignored) {
        }
    }
}
