package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.io.InputStream;

/** 3.7: входной поток из кусков, которые приходят сами (уведомления Bluetooth LE, чтение USB в своём потоке). */
final class StreamBuffer extends InputStream {
    private byte[] buf = new byte[4096];
    private int head, tail;
    private boolean closed;

    synchronized void push(byte[] data, int len) {
        if (data == null || len <= 0) return;
        if (tail + len > buf.length) {
            int n = tail - head;
            byte[] nb = new byte[Math.max(buf.length, (n + len) * 2)];
            System.arraycopy(buf, head, nb, 0, n);
            buf = nb;
            head = 0;
            tail = n;
        }
        System.arraycopy(data, 0, buf, tail, len);
        tail += len;
        notifyAll();
    }

    synchronized void closeBuffer() {
        closed = true;
        notifyAll();
    }

    @Override
    public synchronized int available() throws IOException {
        if (closed && head == tail) throw new IOException("Соединение закрыто");
        return tail - head;
    }

    @Override
    public synchronized int read() throws IOException {
        while (head == tail) {
            if (closed) return -1;
            try {
                wait(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Прервано");
            }
        }
        return buf[head++] & 0xFF;
    }

    @Override
    public void close() {
        closeBuffer();
    }
}
