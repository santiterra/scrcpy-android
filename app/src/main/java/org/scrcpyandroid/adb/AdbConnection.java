package org.scrcpyandroid.adb;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;

/**
 * This class represents an ADB connection.
 * @author Cameron Gutman
 */
public class AdbConnection implements Closeable {

    /** Optional callbacks used by the UI to explain what is happening. */
    public interface Listener {
        /** The device asks for authorization: the user must accept the dialog on the target device. */
        void onAuthRequested();

        /** The ADB connection is ready. */
        void onConnected(String banner);

        /** Detailed ADB progress, shown in the in-app log. */
        default void onDebug(String message) {
        }

        /** A failure in the ADB background thread. */
        default void onError(String message) {
        }
    }

    AdbChannel channel;

    private volatile Listener listener;
    private volatile String deviceBanner = "";

    /** Details of the last background-thread failure, surfaced through connect(). */
    private volatile String lastError;
    private volatile Throwable lastCause;
    private boolean tlsUpgraded;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isConnected() {
        return connected;
    }

    public String getDeviceBanner() {
        return deviceBanner;
    }

	/** The last allocated local stream ID. The ID
	 * chosen for the next stream will be this value + 1.
	 */
	private final AtomicInteger lastLocalId = new AtomicInteger(0);

	/**
	 * The backend thread that handles responding to ADB packets.
	 */
	private Thread connectionThread;
	
	/**
	 * Specifies whether a connect has been attempted
	 */
	private volatile boolean connectAttempted;
	
	/**
	 * Specifies whether a CNXN packet has been received from the peer.
	 */
	private volatile boolean connected;
	
	/**
	 * Specifies the maximum amount data that can be sent to the remote peer.
	 * This is only valid after connect() returns successfully.
	 */
	private int maxData;
	
	/**
	 * An initialized ADB crypto object that contains a key pair.
	 */
	private AdbCrypto crypto;

	@Nullable
	private SSLContext sslContext;

	@Nullable
	private String tlsHost;

	private int tlsPort;

	/**
	 * Specifies whether this connection has already sent a signed token.
	 */
	private boolean sentSignature;
	
	/** 
	 * A hash map of our open streams indexed by local ID.
	 **/
	private ConcurrentHashMap<Integer, AdbStream> openStreams;
	
	/**
	 * Internal constructor to initialize some internal state
	 */
	private AdbConnection()
	{
		openStreams = new ConcurrentHashMap<Integer, AdbStream>();
		connectionThread = createConnectionThread();
	}
	
	/**
	 * Creates a AdbConnection object associated with the socket and
	 * crypto object specified.
	 * @param channel The channel that the connection will use for communcation.
	 * @param crypto The crypto object that stores the key pair for authentication.
	 * @return A new AdbConnection object.
	 * @throws java.io.IOException If there is a socket error
	 */
	public static AdbConnection create(AdbChannel channel, AdbCrypto crypto) throws IOException
	{
		return create(channel, crypto, null, null, 0);
	}

	/**
	 * Creates an AdbConnection object with optional TLS (STLS) support over TCP.
	 */
	public static AdbConnection create(AdbChannel channel, AdbCrypto crypto,
									   @Nullable SSLContext sslContext,
									   @Nullable String tlsHost, int tlsPort) throws IOException
	{
		AdbConnection newConn = new AdbConnection();
		newConn.crypto = crypto;
		newConn.channel = channel;
		newConn.sslContext = sslContext;
		newConn.tlsHost = tlsHost;
		newConn.tlsPort = tlsPort;
		return newConn;
	}

	/**
	 * Creates a new connection thread.
	 * @return A new connection thread.
	 */
	private Thread createConnectionThread()
	{
		@SuppressWarnings("resource")
		final AdbConnection conn = this;
		return new Thread(new Runnable() {
			@Override
			public void run() {
				while (!connectionThread.isInterrupted())
				{
					try {
						/* Read and parse a message off the socket's input stream */
						AdbMessage msg = AdbMessage.parseAdbMessage(channel);

						/* Verify magic and checksum */
						if (!AdbProtocol.validateMessage(msg))
							continue;

						switch (msg.getCommand())
						{
						/* Stream-oriented commands */
						case AdbProtocol.CMD_OKAY:
						case AdbProtocol.CMD_WRTE:
						case AdbProtocol.CMD_CLSE:
							/* We must ignore all packets when not connected */
							if (!conn.connected)
								continue;

							/* Get the stream object corresponding to the packet */
							AdbStream waitingStream = openStreams.get(msg.getArg1());
							if (waitingStream == null)
								continue;

							synchronized (waitingStream) {
								if (msg.getCommand() == AdbProtocol.CMD_OKAY)
								{
									/* We're ready for writes */
									waitingStream.updateRemoteId(msg.getArg0());
									waitingStream.readyForWrite();

									/* Unwait an open/write */
									waitingStream.notify();
								}
								else if (msg.getCommand() == AdbProtocol.CMD_WRTE)
								{
									/* Got some data from our partner */
									waitingStream.addPayload(msg.getPayload());

									/* Video: read() sends OKAY upon consuming the
									 * payload so the queue cannot grow unbounded. */
									if (waitingStream.isAutoReady()) {
										waitingStream.sendReady();
									}
								}
								else if (msg.getCommand() == AdbProtocol.CMD_CLSE)
								{
									/* He doesn't like us anymore :-( */
									conn.openStreams.remove(msg.getArg1());

									/* Notify readers and writers */
									waitingStream.notifyClose();
								}
							}

							break;

						case AdbProtocol.CMD_AUTH:
							if (conn.connected) {
								break;
							}

							AdbMessage packet;

							if (msg.getArg0() == AdbProtocol.AUTH_TYPE_TOKEN)
							{
								if (conn.listener != null) {
									conn.listener.onAuthRequested();
								}
								/* This is an authentication challenge */
								if (conn.sentSignature)
								{
									/* We've already tried our signature, so send our public key */
									packet = AdbProtocol.generateAuth(AdbProtocol.AUTH_TYPE_RSA_PUBLIC,
                                            conn.crypto.getAdbPublicKeyPayload());
									if (conn.listener != null) {
										conn.listener.onDebug("ADB: sending RSA public key");
									}
								}
								else
								{
									/* We'll sign the token */
									packet = AdbProtocol.generateAuth(AdbProtocol.AUTH_TYPE_SIGNATURE,
                                            conn.crypto.signAdbTokenPayload(msg.getPayload()));
									conn.sentSignature = true;
									if (conn.listener != null) {
										conn.listener.onDebug("ADB: sending token signature");
									}
								}

								/* Write the AUTH reply */
								conn.channel.writex(packet);
								if (conn.listener != null) {
									conn.listener.onDebug("ADB: AUTH response sent");
								}
							}
							break;

						case AdbProtocol.CMD_STLS:
							if (!conn.connected && !conn.tlsUpgraded && conn.sslContext != null
									&& conn.channel instanceof TcpAdbChannel
									&& msg.getArg0() == AdbProtocol.STLS_VERSION
									&& msg.getArg1() == 0 && msg.getPayloadLength() == 0) {
								if (conn.listener != null) {
									conn.listener.onDebug("ADB: upgrading transport to TLS (STLS)");
								}
								conn.tlsUpgraded = true;
								conn.channel.writex(AdbProtocol.generateStls());
								((TcpAdbChannel) conn.channel).upgradeToTls(
										conn.sslContext.getSocketFactory(),
										conn.tlsHost,
										conn.tlsPort);
								// adbd sends CNXN immediately over TLS once the handshake completes
							} else {
								try {
									conn.channel.close();
								} catch (IOException ignored) {
								}
								throw new IOException("Unexpected STLS packet (connected="
										+ conn.connected + ", tlsUpgraded=" + conn.tlsUpgraded + ", tls=" + (conn.sslContext != null) + ")");
							}
							break;

						case AdbProtocol.CMD_CNXN:
							if (conn.connected) {
								break;
							}
							logInfo("ADB CNXN received");
							boolean firstConnect;
							synchronized (conn) {
								firstConnect = !conn.connected;
								if (firstConnect) {
									/* We need to store the max data size */
									conn.maxData = msg.getArg1();
									byte[] payload = msg.getPayload();
									if (payload != null) {
										conn.deviceBanner = new String(payload, "UTF-8").trim();
									}

									/* Mark us as connected and unwait anyone waiting on the connection */
									conn.connected = true;
									conn.notifyAll();
								}
							}
							if (firstConnect && conn.listener != null) {
								conn.listener.onConnected(conn.deviceBanner);
							}
							break;

						default:
							/* Unrecognized packet, just drop it */
							break;
						}
					} catch (Exception e) {
						/* The cleanup is taken care of by a combination of this thread
						 * and close() */
                        logError("ADB thread failed", e);
                        StringBuilder details = new StringBuilder(String.valueOf(e));
                        StackTraceElement[] trace = e.getStackTrace();
                        if (trace.length > 0) {
                            details.append(" @ ").append(trace[0].toString());
                        }
                        conn.lastError = details.toString();
                        conn.lastCause = e;
                        if (conn.listener != null) {
                            conn.listener.onError(details.toString());
                        }
                        break;
					}
				}

				/* This thread takes care of cleaning up pending streams */
				synchronized (conn) {
					cleanupStreams();
					conn.notifyAll();
					conn.connectAttempted = false;
				}
			}
		});
	}

	/**
	 * Gets the max data size that the remote client supports.
	 * A connection must have been attempted before calling this routine.
	 * This routine will block if a connection is in progress.
	 * @return The maximum data size indicated in the connect packet.
	 * @throws InterruptedException If a connection cannot be waited on.
	 * @throws java.io.IOException if the connection fails
	 */
	public int getMaxData() throws InterruptedException, IOException
	{
		if (!connectAttempted)
			throw new IllegalStateException("connect() must be called first");

		synchronized (this) {
			/* Block if a connection is pending, but not yet complete */
			while (!connected && connectAttempted) {
				wait();
			}

			if (!connected) {
				throw new IOException(connectionFailure(), lastCause);
			}
		}

		return maxData;
	}

	/**
	 * Connects to the remote device. This routine will block until the connection
	 * completes.
	 * @throws java.io.IOException If the socket fails while connecting
	 * @throws InterruptedException If we are unable to wait for the connection to finish
	 */
	public void connect() throws IOException, InterruptedException
	{
		if (connected)
			throw new IllegalStateException("Already connected");

		/* Write the CONNECT packet */
		logInfo("Sending ADB CNXN, maxdata=" + AdbProtocol.CONNECT_MAXDATA);
		channel.writex(AdbProtocol.generateConnect());

		/* Start the connection thread to respond to the peer */
		connectAttempted = true;
		connectionThread.start();

		/* Wait for the connection to go live */
		synchronized (this) {
			while (!connected && connectAttempted) {
				wait();
			}

			if (!connected) {
				throw new IOException(connectionFailure(), lastCause);
			}
		}
	}

    private String connectionFailure() {
        return lastError == null ? "Connection failed" : "Connection failed: " + lastError;
    }

    private static void logInfo(String message) {
        try {
            android.util.Log.i("ScrcpyUSB", message);
        } catch (RuntimeException ignored) {
            // Bare JVM unit test without Android Log stub.
        }
    }

    private static void logError(String message, Throwable error) {
        try {
            android.util.Log.e("ScrcpyUSB", message, error);
        } catch (RuntimeException ignored) {
            // Bare JVM unit test without Android Log stub.
        }
    }

	/**
	 * Opens an AdbStream object corresponding to the specified destination.
	 * This routine will block until the connection completes.
	 * @param destination The destination to open on the target
	 * @return AdbStream object corresponding to the specified destination
	 * @throws java.io.UnsupportedEncodingException If the destination cannot be encoded to UTF-8
	 * @throws java.io.IOException If the stream fails while sending the packet
	 * @throws InterruptedException If we are unable to wait for the connection to finish
	 */
	public AdbStream open(String destination) throws UnsupportedEncodingException, IOException, InterruptedException
	{
        return open(destination, true);
	}

    public AdbStream open(String destination, boolean autoReady)
            throws UnsupportedEncodingException, IOException, InterruptedException
	{
		int localId = lastLocalId.incrementAndGet();

		if (!connectAttempted)
			throw new IllegalStateException("connect() must be called first");

		/* Wait for the connect response */
		synchronized (this) {
			while (!connected && connectAttempted) {
				wait();
			}

			if (!connected) {
				throw new IOException(connectionFailure(), lastCause);
			}
		}

		/* Add this stream to this list of half-open streams */
		AdbStream stream = new AdbStream(this, localId, autoReady);
		openStreams.put(localId, stream);

		/* Send the open */
		try {
			channel.writex(AdbProtocol.generateOpen(localId, destination));

			/* Wait for the connection thread to receive the OKAY */
			synchronized (stream) {
				while (!stream.isClosed() && !stream.isReady()) {
					stream.wait();
				}
			}
		} catch (IOException | InterruptedException | RuntimeException e) {
			openStreams.remove(localId);
			throw e;
		}

		/* Check if the open was rejected */
		if (stream.isClosed() || !stream.isReady()) {
			openStreams.remove(localId);
			throw new ConnectException("Stream open actively rejected by remote peer");
		}

		/* We're fully setup now */
		return stream;
	}

	/**
	 * This function terminates all I/O on streams associated with this ADB connection
	 */
	private void cleanupStreams() {
		/* Close all streams on this connection */
		for (AdbStream s : openStreams.values()) {
			/* We handle exceptions for each close() call to avoid
			 * terminating cleanup for one failed close(). */
			try {
				s.close();
			} catch (IOException e) {}
		}

		/* No open streams anymore */
		openStreams.clear();
	}

	/** This routine closes the Adb connection and underlying socket
	 * @throws java.io.IOException if the socket fails to close
	 */
	@Override
	public void close() throws IOException {
		/* If the connection thread hasn't spawned yet, there's nothing to do */
		if (connectionThread == null)
			return;
		
		/* Closing the channel will kick the connection thread */
		try {
			channel.close();
		} catch (IOException ignored) {
		}

		/* Wait for the connection thread to die */
		connectionThread.interrupt();
		try {
			connectionThread.join(2000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
