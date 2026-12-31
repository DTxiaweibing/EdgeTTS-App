package io.github.myapp;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 流式会话编排（纯 Java）：管理 StreamingBuffer / LocalAudioBridge / 逐段 EdgeStreamClient，
 * 把 WS 音频帧顺序追加到同一临时 mp3 并发布给本地桥，同时累计时长估计与逐词边界。
 * 后处理（响度校准/混音/登记标准模型）由 MainActivity 在收到 onAllSegmentsReceived 后执行。
 */
public final class StreamingSession {

    public interface Listener {
        void onBridgeReady(String url);
        void onSegmentStarted(int index, int total);
        void onAllSegmentsReceived();
        void onCancelledBeforeReceived();
        void onFailed(String reason);
        void onLog(String msg);
    }

    private final File cacheDir;
    private final String locale;
    private final String voiceName;
    private final int ratePercent;
    private final SpeechMarkup.Result markup;
    private final List<String> pieces;
    private final int connectTimeoutMs;
    private final SegmentStreamFactory streamFactory;
    private final Listener listener;

    private final Object lock = new Object();
    private final StreamingStateMachine state = new StreamingStateMachine();
    private final StreamDurationEstimator estimator = new StreamDurationEstimator();
    private final StreamWordMapper mapper;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private volatile StreamingBuffer buffer;
    private volatile LocalAudioBridge bridge;
    private volatile SegmentStream currentStream;
    private volatile Thread worker;
    private volatile File rawFile;
    private volatile String url;
    private volatile boolean allReceived = false;
    private volatile Throwable callbackError;
    private boolean cancelHandled = false;

    public StreamingSession(File cacheDir, String locale, String voiceName, int ratePercent,
                            SpeechMarkup.Result markup, List<String> pieces, int connectTimeoutMs,
                            SegmentStreamFactory streamFactory, Listener listener) {
        this.cacheDir = cacheDir;
        this.locale = locale;
        this.voiceName = voiceName;
        this.ratePercent = ratePercent;
        this.markup = markup == null ? SpeechMarkup.parse("") : markup;
        this.pieces = pieces == null
            ? new ArrayList<String>() : new ArrayList<String>(pieces);
        this.connectTimeoutMs = connectTimeoutMs;
        this.streamFactory = streamFactory;
        this.listener = listener;
        this.mapper = new StreamWordMapper(this.markup);
    }

    /** 同步准备临时文件/缓冲/本地桥；返回时桥已绑定端口并回调 onBridgeReady。 */
    public void start() throws IOException {
        synchronized (lock) {
            if (worker != null) throw new IllegalStateException("session already started");
        }
        File dir = new File(cacheDir, "tts_stream");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        cleanupOldStreamFiles(dir);
        File raw = new File(dir, "stream_" + System.currentTimeMillis() + ".mp3");
        if (raw.exists()) raw.delete();
        rawFile = raw;
        StreamingBuffer b = new StreamingBuffer(raw);
        LocalAudioBridge br = new LocalAudioBridge(b, bridgeListener());
        synchronized (lock) {
            state.markConnecting();
            buffer = b;
            bridge = br;
        }
        try {
            br.start();
        } catch (IOException e) {
            fail(e);
            throw e;
        }
        url = br.url();
        synchronized (lock) {
            if (cancelled.get()) return;
            state.markReceiving();
        }
        listener.onBridgeReady(url);
        synchronized (lock) {
            if (cancelled.get()) return;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { runWorker(); }
            }, "EdgeStream-worker");
            worker = t;
            t.start();
        }
    }

    private void cleanupOldStreamFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith("stream_") && name.endsWith(".mp3")) {
                if (!f.delete() && f.exists()) log("清理旧临时文件失败: " + name);
            }
        }
    }

    private LocalAudioBridge.Listener bridgeListener() {
        return new LocalAudioBridge.Listener() {
            @Override public void onRequest(int connNo, String requestLine, String range) {
                log("bridge#" + connNo + " request: " + requestLine
                    + (range != null ? " range=" + range : ""));
            }
            @Override public void onSent(int connNo, long bytesSent) { }
            @Override public void onClosed(int connNo, String reason) {
                log("bridge#" + connNo + " closed: " + reason);
            }
            @Override public void onAcceptError(String reason) {
                log("bridge accept error: " + reason);
            }
        };
    }

    private void runWorker() {
        try {
            final int total = pieces.size();
            for (int i = 0; i < total; i++) {
                if (isStopped()) return;
                safeSegmentStarted(i, total);
                final long before = buffer.writtenLength();
                callbackError = null;
                final SegmentStream stream = streamFactory.create(locale, voiceName,
                    pieces.get(i), ratePercent, connectTimeoutMs, frameListener());
                synchronized (lock) {
                    if (cancelled.get()) {
                        stream.cancel();
                        return;
                    }
                    currentStream = stream;
                }
                try {
                    stream.start();
                } finally {
                    synchronized (lock) {
                        if (currentStream == stream) currentStream = null;
                    }
                }
                if (isStopped()) return;
                if (callbackError != null) {
                    throw new RuntimeException("写入缓存失败：" + callbackError.getMessage());
                }
                if (buffer.writtenLength() == before) {
                    throw new RuntimeException("第 " + (i + 1) + " 段未收到音频数据");
                }
                estimator.onSegmentDone();
            }
            finishReceiving();
        } catch (Throwable t) {
            if (isStopped()) return;
            fail(t);
        }
    }

    private void safeSegmentStarted(int index, int total) {
        try {
            listener.onSegmentStarted(index, total);
        } catch (RuntimeException e) {
            log("onSegmentStarted listener error: " + e.getMessage());
        }
    }

    private EdgeStreamClient.Listener frameListener() {
        return new EdgeStreamClient.Listener() {
            @Override public void onAudio(byte[] audio, int length) {
                if (cancelled.get()) return;
                try {
                    buffer.append(audio, 0, length);
                } catch (IOException e) {
                    callbackError = e;
                    SegmentStream cs = currentStream;
                    if (cs != null) cs.cancel();
                    return;
                }
                estimator.onAudioBytes(length);
            }

            @Override public void onWordBoundary(long startMs, long endMs, String word) {
                if (cancelled.get()) return;
                mapper.addWord(startMs, endMs, word, estimator.completedMs());
                estimator.onWordEnd(endMs);
            }
        };
    }

    private boolean isStopped() {
        return cancelled.get() || Thread.currentThread().isInterrupted();
    }

    private void finishReceiving() {
        synchronized (lock) {
            if (cancelled.get()) return;
            mapper.alignByRatioIfNeeded();
            buffer.finish();
            allReceived = true;
            state.markReceivingDone();
        }
        try {
            listener.onAllSegmentsReceived();
        } catch (RuntimeException e) {
            log("onAllSegmentsReceived listener error: " + e.getMessage());
        }
    }

    private void fail(Throwable t) {
        String reason = t == null ? "未知错误"
            : (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
        synchronized (lock) {
            if (cancelHandled || cancelled.get()) return;
            cancelHandled = true;
            cancelled.set(true);
            try {
                state.markFailed();
            } catch (IllegalStateException e) {
                log("markFailed ignored: " + e.getMessage());
            }
        }
        closeResources(true);
        try {
            listener.onFailed(reason);
        } catch (RuntimeException e) {
            log("onFailed listener error: " + e.getMessage());
        }
    }

    /**
     * 取消（任意线程，幂等）。未收完全部段：删已落盘 raw、关桥与缓冲、状态 CANCELLED/NONE，
     * 回调 onCancelledBeforeReceived；已收完：保留 raw、关桥与缓冲、状态 CANCELLED/STREAM_CACHED，
     * 不回调 onCancelledBeforeReceived。
     */
    public void cancel() {
        SegmentStream cs;
        Thread w;
        boolean notifyCancel = false;
        boolean deleteRaw = false;
        synchronized (lock) {
            if (cancelHandled) return;
            cancelHandled = true;
            cancelled.set(true);
            cs = currentStream;
            w = worker;
            StreamState st = state.streamState();
            if (st == StreamState.CONNECTING || st == StreamState.RECEIVING) {
                state.markCancelled(false);
                notifyCancel = true;
                deleteRaw = true;
            } else if (st == StreamState.RECEIVING_DONE || st == StreamState.POST_PROCESSING) {
                state.markCancelled(true);
                deleteRaw = false;
            }
            // IDLE / COMPLETED / CANCELLED / FAILED: 只关资源，不再迁移
        }
        if (cs != null) cs.cancel();
        if (w != null) w.interrupt();
        closeResources(deleteRaw);
        if (notifyCancel) {
            try {
                listener.onCancelledBeforeReceived();
            } catch (RuntimeException e) {
                log("onCancelledBeforeReceived listener error: " + e.getMessage());
            }
        }
    }

    private void closeResources(boolean deleteRaw) {
        LocalAudioBridge br = bridge;
        if (br != null) br.stop();
        StreamingBuffer b = buffer;
        if (b != null) {
            try { b.close(); } catch (IOException e) {
                log("buffer close failed: " + e.getMessage());
            }
        }
        if (deleteRaw) {
            File rf = rawFile;
            if (rf != null && rf.exists() && !rf.delete() && rf.exists()) {
                log("删除流式临时文件失败: " + rf.getAbsolutePath());
            }
        }
    }

    private void log(String msg) {
        try {
            listener.onLog(msg);
        } catch (RuntimeException e) {
            System.err.println("StreamingSession log listener: " + e.getMessage());
        }
    }

    public boolean isCancelled() { return cancelled.get(); }

    public boolean isAllReceived() { return allReceived; }

    public StreamState state() { return state.streamState(); }

    public AudioState audioState() { return state.audioState(); }

    public String url() { return url; }

    public File rawFile() { return rawFile; }

    public StreamingBuffer buffer() { return buffer; }

    public StreamDurationEstimator estimator() { return estimator; }

    /** mapper 条目深拷贝，供 UI 线程 / 后处理 worker 安全读取。 */
    public List<long[]> wordBoundariesSnapshot() {
        synchronized (mapper) {
            List<long[]> copy = new ArrayList<long[]>();
            for (long[] e : mapper.entries()) {
                copy.add(new long[]{e[0], e[1], e[2]});
            }
            return copy;
        }
    }

    public List<String> pieces() { return pieces; }

    public int totalSegments() { return pieces.size(); }

    public long completedSegmentsMs() { return estimator.completedMs(); }
}
