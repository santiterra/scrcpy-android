package org.scrcpyandroid.adb;

import java.io.Closeable;
import java.io.IOException;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * This class abstracts the underlying ADB streams
 * @author Cameron Gutman
 */
public class AdbStream implements Closeable {
	
	/** The AdbConnection object that the stream communicates over */
	private AdbConnection adbConn;
	
	/** The local ID of the stream */
	private int localId;
	
	/** The remote ID of the stream */
	private int remoteId;
	
	/** Indicates whether a write is currently allowed */
	private AtomicBoolean writeReady;
	
	/** A queue of data from the target's write packets */
	private Queue<byte[]> readQueue;

    /** false = el OKAY se envía cuando el consumidor retira el payload (backpressure). */
    private final boolean autoReady;
	
	/** Indicates whether the connection is closed already */
	private volatile boolean isClosed;

	/** OKAY send failure deferred to the next read() so no dequeued payload is lost. */
	private volatile IOException pendingReadyError;
	
	/**
	 * Creates a new AdbStream object on the specified AdbConnection
	 * with the given local ID.
	 * @param adbConn AdbConnection that this stream is running on
	 * @param localId Local ID of the stream
	 */
	public AdbStream(AdbConnection adbConn, int localId)
	{
        this(adbConn, localId, true);
	}

    public AdbStream(AdbConnection adbConn, int localId, boolean autoReady)
	{
		this.adbConn = adbConn;
		this.localId = localId;
		this.readQueue = new ConcurrentLinkedQueue<byte[]>();
		this.writeReady = new AtomicBoolean(false);
		this.isClosed = false;
        this.autoReady = autoReady;
	}

    public boolean isAutoReady() {
        return autoReady;
    }
	
	/**
	 * Called by the connection thread to indicate newly received data.
	 * @param payload Data inside the write message
	 */
	void addPayload(byte[] payload)
	{
		synchronized (readQueue) {
			readQueue.add(payload);
			readQueue.notifyAll();
		}
	}
	
	/**
	 * Called by the connection thread to send an OKAY packet, allowing the
	 * other side to continue transmission.
	 * @throws java.io.IOException If the connection fails while sending the packet
	 */
	void sendReady() throws IOException
	{
		/* Generate and send a READY packet */
        adbConn.channel.writex(AdbProtocol.generateReady(localId, remoteId));
	}

	/**
	 * Called by the connection thread to update the remote ID for this stream
	 * @param remoteId New remote ID
	 */
	void updateRemoteId(int remoteId)
	{
		this.remoteId = remoteId;
	}

	/**
	 * Called by the connection thread to indicate the stream is okay to send data.
	 */
	void readyForWrite()
	{
		writeReady.set(true);
	}

	/**
	 * Called by the connection thread to notify that the stream was closed by the peer.
	 */
	void notifyClose()
	{
		/* We don't call close() because it sends another CLOSE */
		isClosed = true;

		/* Unwait readers and writers */
		synchronized (this) {
			notifyAll();
		}
		synchronized (readQueue) {
			readQueue.notifyAll();
		}
	}

	/**
	 * Reads a pending write payload from the other side.
	 * @return Byte array containing the payload of the write
	 * @throws InterruptedException If we are unable to wait for data
	 * @throws java.io.IOException If the stream fails while waiting
	 */
	public byte[] read() throws InterruptedException, IOException {
		IOException deferred = pendingReadyError;
		if (deferred != null) {
			throw deferred;
		}
		byte[] data;
		synchronized (readQueue) {
			/* Drain any already-queued data before propagating close */
			while ((data = readQueue.poll()) == null && !isClosed) {
				readQueue.wait(5000);
				if (!isClosed && !adbConn.isConnected()) {
					isClosed = true;
					break;
				}
			}

			if (data == null && isClosed) {
				throw new IOException("Stream closed");
			}
		}
		if (!autoReady && !isClosed) {
			// Only acknowledge once the payload leaves the queue, so the video
			// queue cannot grow unbounded (bufferbloat).
			try {
				sendReady();
			} catch (IOException e) {
				// The payload is already dequeued and valid: hand it to the
				// caller and surface the transport failure on the next read.
				pendingReadyError = e;
			}
		}
		return data;
	}

	/**
	 * Sends a write packet with a given String payload.
	 * @param payload Payload in the form of a String
	 * @throws java.io.IOException If the stream fails while sending data
	 * @throws InterruptedException If we are unable to wait to send data
	 */
	public void write(String payload) throws IOException, InterruptedException {
		/* ADB needs null-terminated strings */
		write((payload + "\0").getBytes("UTF-8"));
	}

	/**
	 * Sends a write packet with a given byte array payload.
	 * @param payload Payload in the form of a byte array
	 * @throws java.io.IOException If the stream fails while sending data
	 * @throws InterruptedException If we are unable to wait to send data
	 */
	public void write(byte[] payload) throws IOException, InterruptedException
	{
        synchronized (this) {
			/* Make sure we're ready for a write */
            while (!isClosed && !writeReady.compareAndSet(true, false))
                wait();

            if (isClosed) {
                throw new IOException("Stream closed");
            }
        }

		/* Generate a WRITE packet and send it */
        adbConn.channel.writex(AdbProtocol.generateWrite(localId, remoteId, payload));
	}

	/**
	 * Closes the stream. This sends a close message to the peer.
	 * @throws java.io.IOException If the stream fails while sending the close message.
	 */
	@Override
	public void close() throws IOException {
		synchronized (this) {
			/* This may already be closed by the remote host */
			if (isClosed)
				return;
			
			/* Notify readers/writers that we've closed */
			notifyClose();
		}

        adbConn.channel.writex(AdbProtocol.generateClose(localId, remoteId));
	}

	/**
	 * Retreives whether the stream is closed or not
	 * @return True if the stream is close, false if not
	 */
	public boolean isClosed() {
		return isClosed;
	}

	/** True once the peer has acknowledged our OPEN and we may send data. */
	public boolean isReady() {
		return writeReady.get();
	}
}
