package io.github.myapp;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class StreamingSessionTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** 记录回调的测试 listener。 */
    static class Recorder implements StreamingSession.Listener {
        final CountDownLatch bridgeReady = new CountDownLatch(1);
        final CountDownLatch allReceived = new CountDownLatch(1);
        final CountDownLatch cancelledBefore = new CountDownLatch(1);
        final CountDownLatch failed = new CountDownLatch(1);
        final List<Integer> started = Collections.synchronizedList(new ArrayList<Integer>());
        final AtomicReference<String> failReason = new AtomicReference<String>();
        volatile String url;
        @Override public void onBridgeReady(String u) { url = u; bridgeReady.countDown(); }
        @Override public void onSegmentStarted(int index, int total) { started.add(index); }
        @Override public void onAllSegmentsReceived() { allReceived.countDown(); }
        @Override public void onCancelledBeforeReceived() { cancelledBefore.countDown(); }
        @Override public void onFailed(String reason) { failReason.set(reason); failed.countDown(); }
        @Override public void onLog(String msg) { }
    }

    private static final String FULL = "第一句。第二句。";
    private static final SpeechMarkup.Result MARKUP = SpeechMarkup.parse(FULL);
    private static final List<String> PIECES = Arrays.asList("第一句。", "第二句。");

    private static SegmentStreamFactory twoSegmentFactory(final EdgeStreamClient.Listener[] sink) {
        return new SegmentStreamFactory() {
            @Override public SegmentStream create(String locale, String voiceName, String content,
                                                  int ratePercent, int connectTimeoutMs,
                                                  EdgeStreamClient.Listener listener) {
                sink[0] = listener;
                final boolean first = content.equals(PIECES.get(0));
                return new SegmentStream() {
                    @Override public void start() {
                        byte[] audio = first
                            ? new byte[]{(byte) 0xFF, (byte) 0xF3, 1}
                            : new byte[]{(byte) 0xFF, (byte) 0xF3, 2};
                        listener.onAudio(audio, audio.length);
                        if (first) listener.onWordBoundary(0, 100, "第一句");
                        else listener.onWordBoundary(0, 200, "第二句");
                    }
                    @Override public void cancel() {}
                };
            }
        };
    }

    @Test public void receivesSegmentsInOrderMapsWordsAndFinishesBuffer() throws Exception {
        File cache = tmp.newFolder("cache1");
        Recorder rec = new Recorder();
        final EdgeStreamClient.Listener[] sink = new EdgeStreamClient.Listener[1];
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, MARKUP, PIECES, 1000, twoSegmentFactory(sink), rec);
        s.start();
        try {
            assertTrue(rec.bridgeReady.await(2, TimeUnit.SECONDS));
            assertNotNull(s.url());
            assertTrue(s.url().startsWith("http://127.0.0.1:"));
            assertTrue(rec.allReceived.await(3, TimeUnit.SECONDS));
            assertNull("unexpected fail: " + rec.failReason.get(), rec.failReason.get());
            assertArrayEquals(new byte[]{(byte) 0xFF, (byte) 0xF3, 1, (byte) 0xFF, (byte) 0xF3, 2},
                Files.readAllBytes(s.rawFile().toPath()));
            assertEquals(s.estimator().completedMs(), s.estimator().estimatedTotalMs());
            assertEquals(300L, s.estimator().completedMs());
            List<long[]> b = s.wordBoundariesSnapshot();
            assertEquals(2, b.size());
            assertArrayEquals(new long[]{0, 100, 0}, b.get(0));
            assertArrayEquals(new long[]{100, 300, 4}, b.get(1));
            assertTrue(s.buffer().isFinished());
            assertEquals(StreamState.RECEIVING_DONE, s.state());
            assertEquals(Arrays.asList(0, 1), rec.started);
            assertEquals(2, s.totalSegments());
            assertEquals(PIECES, s.pieces());
            // snapshot 是深拷贝：改返回值不影响内部条目
            b.get(0)[0] = 9999;
            assertEquals(0L, s.wordBoundariesSnapshot().get(0)[0]);
        } finally {
            s.cancel();
        }
        assertEquals(StreamState.CANCELLED, s.state());
        assertEquals(AudioState.STREAM_CACHED, s.audioState());
    }

    @Test public void failureDeletesRawAndReportsFailed() throws Exception {
        File cache = tmp.newFolder("cache2");
        Recorder rec = new Recorder();
        SegmentStreamFactory f = new SegmentStreamFactory() {
            @Override public SegmentStream create(String locale, String voiceName, String content,
                                                  int ratePercent, int connectTimeoutMs,
                                                  EdgeStreamClient.Listener listener) {
                return new SegmentStream() {
                    @Override public void start() {
                        listener.onAudio(new byte[]{(byte) 0xFF, (byte) 0xF3, 9}, 3);
                        throw new RuntimeException("boom");
                    }
                    @Override public void cancel() {}
                };
            }
        };
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, MARKUP, PIECES, 1000, f, rec);
        s.start();
        assertTrue(rec.failed.await(3, TimeUnit.SECONDS));
        assertNotNull(rec.failReason.get());
        assertTrue(rec.failReason.get().contains("boom"));
        assertEquals(StreamState.FAILED, s.state());
        assertEquals(AudioState.NONE, s.audioState());
        assertNotNull(s.rawFile());
        assertFalse(s.rawFile().exists());
    }

    @Test public void cancelWhileBlockedDeletesRawAndNotifiesCancelledBeforeReceived() throws Exception {
        File cache = tmp.newFolder("cache3");
        Recorder rec = new Recorder();
        final CountDownLatch inStart = new CountDownLatch(1);
        SegmentStreamFactory f = new SegmentStreamFactory() {
            @Override public SegmentStream create(String locale, String voiceName, String content,
                                                  int ratePercent, int connectTimeoutMs,
                                                  EdgeStreamClient.Listener listener) {
                return new SegmentStream() {
                    @Override public void start() {
                        listener.onAudio(new byte[]{(byte) 0xFF, (byte) 0xF3, 7}, 3);
                        inStart.countDown();
                        try {
                            new CountDownLatch(1).await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    @Override public void cancel() {}
                };
            }
        };
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, MARKUP, PIECES, 1000, f, rec);
        s.start();
        try {
            assertTrue(inStart.await(3, TimeUnit.SECONDS));
            File raw = s.rawFile();
            assertTrue(raw.exists());
            s.cancel();
            s.cancel(); // idempotent
            assertTrue(rec.cancelledBefore.await(2, TimeUnit.SECONDS));
            assertTrue(s.isCancelled());
            assertEquals(StreamState.CANCELLED, s.state());
            assertEquals(AudioState.NONE, s.audioState());
            assertFalse(raw.exists());
        } finally {
            s.cancel();
        }
    }

    @Test public void cancelAfterAllReceivedKeepsRawAndDoesNotNotifyCancelledBefore() throws Exception {
        File cache = tmp.newFolder("cache4");
        Recorder rec = new Recorder();
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, MARKUP, PIECES, 1000, twoSegmentFactory(new EdgeStreamClient.Listener[1]), rec);
        s.start();
        assertTrue(rec.allReceived.await(3, TimeUnit.SECONDS));
        File raw = s.rawFile();
        assertTrue(raw.exists());
        s.cancel();
        assertTrue(s.isCancelled());
        assertTrue(s.isAllReceived());
        assertTrue(raw.exists());
        assertEquals(StreamState.CANCELLED, s.state());
        assertEquals(AudioState.STREAM_CACHED, s.audioState());
        assertEquals(1, rec.cancelledBefore.getCount());
        assertEquals(1, rec.failed.getCount());
    }

    @Test public void zeroByteSegmentIsTreatedAsFailure() throws Exception {
        File cache = tmp.newFolder("cache5");
        Recorder rec = new Recorder();
        final AtomicInteger attempts = new AtomicInteger(0);
        SegmentStreamFactory f = new SegmentStreamFactory() {
            @Override public SegmentStream create(String locale, String voiceName, String content,
                                                  int ratePercent, int connectTimeoutMs,
                                                  EdgeStreamClient.Listener listener) {
                return new SegmentStream() {
                    @Override public void start() { attempts.incrementAndGet(); }
                    @Override public void cancel() {}
                };
            }
        };
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, MARKUP, PIECES, 1000, f, rec);
        s.start();
        assertTrue(rec.failed.await(3, TimeUnit.SECONDS));
        assertTrue(rec.failReason.get().contains("未收到音频数据"));
        assertEquals(StreamState.FAILED, s.state());
        assertEquals(AudioState.NONE, s.audioState());
        assertFalse(s.rawFile().exists());
        assertEquals(1, attempts.get());
    }

    @Test public void markedTextMapsBoundariesToDisplayAndSkipsPurePause() throws Exception {
        File cache = tmp.newFolder("cache6");
        Recorder rec = new Recorder();
        SpeechMarkup.Result markup = SpeechMarkup.parse("重(崇)庆[停]很重要");
        final List<String> pieces = Arrays.asList("崇庆，", "很重要");
        SegmentStreamFactory f = new SegmentStreamFactory() {
            @Override public SegmentStream create(String locale, String voiceName, String content,
                                                  int ratePercent, int connectTimeoutMs,
                                                  EdgeStreamClient.Listener listener) {
                final boolean first = content.equals(pieces.get(0));
                return new SegmentStream() {
                    @Override public void start() {
                        byte[] audio = first
                            ? new byte[]{(byte) 0xFF, (byte) 0xF3, 1}
                            : new byte[]{(byte) 0xFF, (byte) 0xF3, 2};
                        listener.onAudio(audio, audio.length);
                        if (first) {
                            listener.onWordBoundary(0, 100, "崇庆");
                            listener.onWordBoundary(100, 200, "，");
                        } else {
                            listener.onWordBoundary(0, 150, "很");
                            listener.onWordBoundary(150, 300, "重要");
                        }
                    }
                    @Override public void cancel() {}
                };
            }
        };
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, markup, pieces, 1000, f, rec);
        s.start();
        try {
            assertTrue(rec.allReceived.await(3, TimeUnit.SECONDS));
            assertNull("unexpected fail: " + rec.failReason.get(), rec.failReason.get());
            List<long[]> b = s.wordBoundariesSnapshot();
            assertEquals(3, b.size());
            assertArrayEquals(new long[]{0, 100, 0}, b.get(0));
            assertArrayEquals(new long[]{200, 350, 2}, b.get(1));
            assertArrayEquals(new long[]{350, 500, 3}, b.get(2));
        } finally {
            s.cancel();
        }
    }
}
