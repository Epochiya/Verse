package com.epochiya.verse.remote.adb;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** One ADB stream. Each WRTE waits for the TV's OKAY before the next, which is ADB's flow control. */
public final class AdbStream implements Closeable {
    private static final byte[] EOF = new byte[0];

    final int localId;
    volatile int remoteId;
    private final AdbConnection connection;
    private final CountDownLatch opened = new CountDownLatch(1);
    private final Semaphore writeReady = new Semaphore(0);
    private final LinkedBlockingQueue<byte[]> incoming = new LinkedBlockingQueue<>();
    private final Object writeLock = new Object();
    private volatile boolean closed;

    private final InputStream input = new InputStream() {
        private byte[] current;
        private int pos;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (current == null || pos >= current.length) {
                try {
                    current = incoming.take();
                } catch (InterruptedException e) {
                    throw new IOException("Interrupted");
                }
                pos = 0;
                if (current == EOF) {
                    incoming.offer(EOF);
                    current = null;
                    return -1;
                }
            }
            int n = Math.min(len, current.length - pos);
            System.arraycopy(current, pos, b, off, n);
            pos += n;
            return n;
        }
    };

    private final OutputStream output = new OutputStream() {
        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            AdbStream.this.write(b, off, len);
        }
    };

    AdbStream(AdbConnection connection, int localId) {
        this.connection = connection;
        this.localId = localId;
    }

    void awaitOpen(String service) throws IOException {
        try {
            if (!opened.await(10, TimeUnit.SECONDS) || remoteId == 0) {
                throw new IOException("TV refused " + service.split(":")[0]);
            }
        } catch (InterruptedException e) {
            throw new IOException("Interrupted");
        }
    }

    void onOkay(int remote) {
        if (remoteId == 0) {
            remoteId = remote;
            opened.countDown();
        } else {
            writeReady.release();
        }
    }

    void onData(byte[] data) {
        incoming.offer(data);
    }

    void onRemoteClose() {
        closed = true;
        incoming.offer(EOF);
        writeReady.release(Integer.MAX_VALUE / 2);
        opened.countDown();
    }

    public InputStream getInputStream() {
        return input;
    }

    public OutputStream getOutputStream() {
        return output;
    }

    public boolean isClosed() {
        return closed;
    }

    public void write(byte[] b, int off, int len) throws IOException {
        synchronized (writeLock) {
            while (len > 0) {
                if (closed) throw new IOException("Stream closed");
                int n = Math.min(len, connection.maxPayload);
                connection.send(AdbConnection.WRTE, localId, remoteId, Arrays.copyOfRange(b, off, off + n));
                try {
                    if (!writeReady.tryAcquire(15, TimeUnit.SECONDS)) throw new IOException("TV stopped responding");
                } catch (InterruptedException e) {
                    throw new IOException("Interrupted");
                }
                off += n;
                len -= n;
            }
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            connection.closeStream(this);
        }
        incoming.offer(EOF);
    }
}
