package com.epochiya.verse.remote.adb;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A minimal ADB client over TCP: the CNXN/AUTH handshake plus multiplexed streams (OPEN/WRTE/OKAY/CLSE).
 * See system/core/adb/protocol.txt in AOSP. Only what Synced needs is implemented.
 */
public final class AdbConnection implements Closeable {
    static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int VERSION = 0x01000001;
    private static final int MAX_PAYLOAD = 256 * 1024;
    private static final int AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;
    private static final int HANDSHAKE_TIMEOUT_MS = 10_000;
    private static final int APPROVAL_TIMEOUT_MS = 180_000;

    public interface ApprovalListener {
        /** The TV is showing "Allow debugging?"; the user must accept it there. */
        void onApprovalNeeded();
    }

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final Map<Integer, AdbStream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private volatile boolean closed;
    volatile int maxPayload = 4096;

    private AdbConnection(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 64 * 1024));
        this.out = socket.getOutputStream();
    }

    public static AdbConnection connect(String host, int port, AdbKey key, String deviceName,
                                        ApprovalListener listener) throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.connect(new InetSocketAddress(host, port), 4000);
        AdbConnection c = new AdbConnection(s);
        try {
            c.handshake(key, deviceName, listener);
        } catch (IOException e) {
            c.close();
            throw e;
        }
        Thread reader = new Thread(c::readLoop, "adb-reader");
        reader.setDaemon(true);
        reader.start();
        return c;
    }

    private void handshake(AdbKey key, String name, ApprovalListener listener) throws IOException {
        send(CNXN, VERSION, MAX_PAYLOAD, "host::\0".getBytes(StandardCharsets.US_ASCII));
        socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
        boolean signed = false;
        while (true) {
            Message m = readMessage();
            if (m.command == CNXN) {
                maxPayload = Math.min(m.arg1, MAX_PAYLOAD);
                socket.setSoTimeout(0);
                return;
            }
            if (m.command != AUTH || m.arg0 != AUTH_TOKEN) throw new IOException("Unexpected reply from TV");
            if (!signed) {
                send(AUTH, AUTH_SIGNATURE, 0, key.sign(m.payload));
                signed = true;
            } else {
                // Our key isn't trusted yet: offer it, which makes the TV ask the user.
                send(AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyPayload(name));
                socket.setSoTimeout(APPROVAL_TIMEOUT_MS);
                if (listener != null) listener.onApprovalNeeded();
            }
        }
    }

    /** Opens a service such as "exec:ls" or "tcp:1234". */
    public AdbStream open(String service) throws IOException {
        int id = nextId.getAndIncrement();
        AdbStream stream = new AdbStream(this, id);
        streams.put(id, stream);
        send(OPEN, id, 0, (service + "\0").getBytes(StandardCharsets.UTF_8));
        stream.awaitOpen(service);
        return stream;
    }

    /** Runs a command and returns everything it printed. */
    public String run(String command) throws IOException {
        try (AdbStream s = open("exec:" + command)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            InputStream is = s.getInputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = is.read(b)) > 0) buf.write(b, 0, n);
            return buf.toString("UTF-8");
        }
    }

    /** Writes a file on the TV. Uses head -c so the command ends by itself once every byte arrived. */
    public void push(byte[] data, String remotePath) throws IOException {
        try (AdbStream s = open("exec:head -c " + data.length + " > " + remotePath)) {
            s.getOutputStream().write(data);
            InputStream is = s.getInputStream();
            while (is.read() >= 0) {
                // drain until the command exits and the TV closes the stream
            }
        }
        String size = run("stat -c %s " + remotePath).trim();
        if (!size.equals(String.valueOf(data.length))) throw new IOException("Upload to TV was incomplete");
    }

    public boolean isClosed() {
        return closed;
    }

    synchronized void send(int command, int arg0, int arg1, byte[] payload) throws IOException {
        if (closed) throw new IOException("Connection closed");
        int length = payload == null ? 0 : payload.length;
        int sum = 0;
        for (int i = 0; i < length; i++) sum += payload[i] & 0xFF;
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(command).putInt(arg0).putInt(arg1).putInt(length).putInt(sum).putInt(~command);
        out.write(header.array());
        if (length > 0) out.write(payload);
        out.flush();
    }

    private Message readMessage() throws IOException {
        byte[] h = new byte[24];
        in.readFully(h);
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        Message m = new Message();
        m.command = b.getInt();
        m.arg0 = b.getInt();
        m.arg1 = b.getInt();
        int length = b.getInt();
        b.getInt();
        if (b.getInt() != ~m.command) throw new IOException("Corrupt message from TV");
        if (length < 0 || length > MAX_PAYLOAD) throw new IOException("Oversized message from TV");
        m.payload = new byte[length];
        in.readFully(m.payload);
        return m;
    }

    private void readLoop() {
        try {
            while (!closed) {
                Message m = readMessage();
                AdbStream s = streams.get(m.arg1);
                switch (m.command) {
                    case OKAY:
                        if (s != null) s.onOkay(m.arg0);
                        break;
                    case WRTE:
                        if (s != null) {
                            s.onData(m.payload);
                            send(OKAY, m.arg1, m.arg0, null);
                        }
                        break;
                    case CLSE:
                        if (s != null) {
                            streams.remove(m.arg1);
                            s.onRemoteClose();
                        }
                        break;
                    default:
                        break;
                }
            }
        } catch (IOException e) {
            close();
        }
    }

    void closeStream(AdbStream s) {
        if (streams.remove(s.localId) != null && s.remoteId != 0) {
            try {
                send(CLSE, s.localId, s.remoteId, null);
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        for (AdbStream s : streams.values()) s.onRemoteClose();
        streams.clear();
    }

    private static final class Message {
        int command, arg0, arg1;
        byte[] payload;
    }
}
