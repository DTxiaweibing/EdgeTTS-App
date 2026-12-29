package io.github.myapp;

/**
 * 音频状态（AudioState）与流式状态（StreamState）的显式状态机，全部方法线程安全。
 * 非法迁移抛 IllegalStateException，调用方据此尽早暴露竞态 bug。
 */
public final class StreamingStateMachine {

    private AudioState audioState = AudioState.NONE;
    private StreamState streamState = StreamState.IDLE;

    public synchronized AudioState audioState() { return audioState; }

    public synchronized StreamState streamState() { return streamState; }

    public synchronized boolean canExport() {
        return audioState == AudioState.GENERATED || audioState == AudioState.STREAM_CACHED;
    }

    public synchronized boolean canStreamNow(boolean routeIsLaoxia, boolean workshopVoice,
                                             boolean textEmpty, boolean showingLostPlaceholder,
                                             boolean loadedFromLibrary) {
        return !routeIsLaoxia && !workshopVoice && !textEmpty
            && !showingLostPlaceholder && !loadedFromLibrary
            && audioState == AudioState.NONE;
    }

    public synchronized void onSynthesizeStart() {
        if (audioState == AudioState.GENERATING) {
            throw new IllegalStateException("synthesize already running");
        }
        audioState = AudioState.GENERATING;
    }

    public synchronized void onSynthesizeDone(boolean playable) {
        if (audioState != AudioState.GENERATING) {
            throw new IllegalStateException("synthesize not running: " + audioState);
        }
        audioState = playable ? AudioState.GENERATED : AudioState.NONE;
    }

    public synchronized void onImport() {
        audioState = AudioState.GENERATED;
    }

    public synchronized void onCleared() {
        audioState = AudioState.NONE;
    }

    /**
     * 开始一条新的流式会话。IDLE 视为首次；COMPLETED/CANCELLED/FAILED 视为上一会话终态，
     * 允许重新开始（比如失败重试、清空后再次点播放）。
     */
    public synchronized void markConnecting() {
        StreamState s = streamState;
        if (s != StreamState.IDLE && s != StreamState.COMPLETED
            && s != StreamState.CANCELLED && s != StreamState.FAILED) {
            throw new IllegalStateException("cannot connect from " + s);
        }
        streamState = StreamState.CONNECTING;
        audioState = AudioState.STREAMING;
    }

    public synchronized void markReceiving() {
        require(StreamState.CONNECTING, StreamState.RECEIVING);
        streamState = StreamState.RECEIVING;
    }

    public synchronized void markReceivingDone() {
        require(StreamState.RECEIVING, StreamState.RECEIVING_DONE);
        streamState = StreamState.RECEIVING_DONE;
    }

    public synchronized void markPostProcessing() {
        require(StreamState.RECEIVING_DONE, StreamState.POST_PROCESSING);
        streamState = StreamState.POST_PROCESSING;
    }

    public synchronized void markCompleted() {
        require(StreamState.POST_PROCESSING, StreamState.COMPLETED);
        streamState = StreamState.COMPLETED;
        audioState = AudioState.STREAM_CACHED;
    }

    /**
     * 取消。receivedComplete 必须与当前会话进度一致：
     * RECEIVING_DONE/POST_PROCESSING 时传 true（保留完整缓存 → STREAM_CACHED），
     * CONNECTING/RECEIVING 时传 false（删除残片 → NONE）。
     */
    public synchronized void markCancelled(boolean receivedComplete) {
        StreamState s = streamState;
        boolean receivedStage = s == StreamState.RECEIVING_DONE || s == StreamState.POST_PROCESSING;
        boolean cancellable = s == StreamState.CONNECTING || s == StreamState.RECEIVING
            || receivedStage;
        if (!cancellable) throw new IllegalStateException("cannot cancel from " + s);
        if (receivedComplete != receivedStage) {
            throw new IllegalStateException("receivedComplete=" + receivedComplete
                + " mismatches state " + s);
        }
        streamState = StreamState.CANCELLED;
        audioState = receivedComplete ? AudioState.STREAM_CACHED : AudioState.NONE;
    }

    public synchronized void markFailed() {
        StreamState s = streamState;
        if (s != StreamState.CONNECTING && s != StreamState.RECEIVING
            && s != StreamState.POST_PROCESSING) {
            throw new IllegalStateException("cannot fail from " + s);
        }
        streamState = StreamState.FAILED;
        audioState = AudioState.NONE;
    }

    private void require(StreamState from, StreamState to) {
        if (streamState != from) {
            throw new IllegalStateException("illegal stream transition "
                + streamState + " -> " + to);
        }
    }
}
