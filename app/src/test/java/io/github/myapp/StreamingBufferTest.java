package io.github.myapp;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class StreamingBufferTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void readsOnlyPublishedBytes() throws Exception {
        StreamingBuffer b = new StreamingBuffer(tmp.newFile("a.mp3"));
        try {
            byte[] dst = new byte[10];
            assertEquals(0, b.readAt(0, dst));
            assertEquals(0L, b.writtenLength());
            byte[] data = {1, 2, 3, 4, 5};
            b.append(data, 0, data.length);
            assertEquals(5L, b.writtenLength());
            byte[] small = new byte[3];
            assertEquals(3, b.readAt(0, small));
            assertArrayEquals(new byte[]{1, 2, 3}, small);
            assertEquals(2, b.readAt(3, dst));
            assertEquals(0, b.readAt(5, dst));
            assertEquals(0, b.readAt(-1, dst));
        } finally {
            b.close();
        }
    }

    @Test public void appendPartialRangeAndZeroLengthIsNoop() throws Exception {
        StreamingBuffer b = new StreamingBuffer(tmp.newFile("b.mp3"));
        try {
            byte[] data = {9, 8, 7, 6};
            b.append(data, 1, 2);
            b.append(data, 0, 0);
            assertEquals(2L, b.writtenLength());
            byte[] dst = new byte[4];
            assertEquals(2, b.readAt(0, dst));
            assertArrayEquals(new byte[]{8, 7, 0, 0}, dst);
        } finally {
            b.close();
        }
    }

    @Test public void awaitDataWakesOnAppendAndOnFinish() throws Exception {
        final StreamingBuffer b = new StreamingBuffer(tmp.newFile("c.mp3"));
        try {
            final AtomicBoolean woken = new AtomicBoolean(false);
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        b.awaitData(0, 2000);
                        woken.set(true);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            t.start();
            byte[] data = {1, 2};
            b.append(data, 0, 2);
            t.join(2000);
            assertTrue(woken.get());
            assertEquals(1, b.readAt(0, new byte[1]));

            final AtomicBoolean finishedWake = new AtomicBoolean(false);
            Thread t2 = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        b.awaitData(2, 2000);
                        finishedWake.set(true);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            t2.start();
            b.finish();
            t2.join(2000);
            assertTrue(finishedWake.get());
            assertTrue(b.isFinished());
        } finally {
            b.close();
        }
    }

    @Test public void closeIsIdempotentAndUnblocksAwait() throws Exception {
        final StreamingBuffer b = new StreamingBuffer(tmp.newFile("d.mp3"));
        final AtomicBoolean returned = new AtomicBoolean(false);
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    b.awaitData(0, 5000);
                    returned.set(true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        t.start();
        b.close();
        b.close();
        t.join(2000);
        assertTrue(returned.get());
        assertTrue(b.isFinished());
        assertEquals(0, b.readAt(0, new byte[4]));
    }

    @Test public void fileExistsAndIsWrittenToDisk() throws Exception {
        File f = tmp.newFile("e.mp3");
        StreamingBuffer b = new StreamingBuffer(f);
        try {
            byte[] data = {5, 6, 7};
            b.append(data, 0, 3);
            assertEquals(3L, f.length());
            assertEquals(3L, b.writtenLength());
            assertSame(f, b.file());
        } finally {
            b.close();
        }
    }
}
