package io.github.myapp;

/**
 * 流式播放时长估算：Edge 音频 24kHz / 48kbps CBR = 6000 字节/秒。
 * 流式时 MediaPlayer.getDuration() 恒为 -1，用本估算器算进度/封面/高亮时间轴。
 */
public final class StreamDurationEstimator {

    public static final int BYTES_PER_SECOND = 6000;

    private long completedMs = 0;
    private long currentSegmentBytes = 0;
    private long lastWordEndInSegmentMs = 0;

    public static long bytesToMs(long bytes) {
        return bytes * 1000L / BYTES_PER_SECOND;
    }

    public synchronized void onAudioBytes(int bytes) {
        if (bytes > 0) currentSegmentBytes += bytes;
    }

    public synchronized void onWordEnd(long localEndMs) {
        if (localEndMs > lastWordEndInSegmentMs) lastWordEndInSegmentMs = localEndMs;
    }

    public synchronized void onSegmentDone() {
        completedMs += currentSegmentMs();
        currentSegmentBytes = 0;
        lastWordEndInSegmentMs = 0;
    }

    public synchronized long currentSegmentMs() {
        return Math.max(bytesToMs(currentSegmentBytes), lastWordEndInSegmentMs);
    }

    public synchronized long completedMs() {
        return completedMs;
    }

    public synchronized long estimatedTotalMs() {
        return completedMs + currentSegmentMs();
    }

    public synchronized void reset() {
        completedMs = 0;
        currentSegmentBytes = 0;
        lastWordEndInSegmentMs = 0;
    }
}
