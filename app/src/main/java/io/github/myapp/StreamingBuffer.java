package io.github.myapp;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * 只追加的音频字节缓冲：顺序写文件 + flush 后才发布 written 长度，
 * 供本地 HTTP 桥并发读取「已落盘」的部分。纯 Java，可 JVM 单测。
 */
public final class StreamingBuffer implements java.io.Closeable {

    private final File file;
    private RandomAccessFile raf;
    private long written = 0;
    private boolean finished = false;
    private boolean closed = false;

    public StreamingBuffer(File file) throws IOException {
        if (file == null) throw new IOException("file == null");
        this.file = file;
        this.raf = new RandomAccessFile(file, "rw");
        // 新会话总是从空文件开始（复用路径时避免旧内容混入）
        this.raf.setLength(0);
    }

    public synchronized void append(byte[] data, int offset, int length) throws IOException {
        if (length <= 0) return;
        if (closed || raf == null) throw new IOException("buffer closed");
        if (data == null || offset < 0 || length < 0 || offset + length > data.length) {
            throw new IOException("invalid append range");
        }
        raf.seek(written);
        raf.write(data, offset, length);
        raf.getFD().sync();
        written += length;
        notifyAll();
    }

    public synchronized void finish() {
        finished = true;
        notifyAll();
    }

    public synchronized long writtenLength() {
        return written;
    }

    public synchronized boolean isFinished() {
        return finished;
    }

    /** 等待 position 处有已发布数据；单次等待最多 timeoutMs，被 append/finish/close 唤醒。 */
    public synchronized void awaitData(long position, long timeoutMs) throws InterruptedException {
        if (position < written || finished || closed) return;
        wait(Math.max(1L, timeoutMs));
    }

    /** 从 position 读取最多 dst.length 字节（不超过已发布长度）。没有数据返回 0。 */
    public synchronized int readAt(long position, byte[] dst) throws IOException {
        if (closed || raf == null || dst == null || dst.length == 0) return 0;
        if (position < 0 || position >= written) return 0;
        int want = (int) Math.min(dst.length, written - position);
        raf.seek(position);
        int n = raf.read(dst, 0, want);
        return Math.max(n, 0);
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        finished = true;
        notifyAll();
        RandomAccessFile r = raf;
        raf = null;
        if (r != null) r.close();
    }

    public File file() {
        return file;
    }
}
