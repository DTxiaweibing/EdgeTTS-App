package io.github.myapp;

/**
 * 播放位置平滑时钟。
 *
 * <p>部分设备上 MediaPlayer.getCurrentPosition() 约每 100ms 才跳一次，
 * 直接拿它定位高亮会滞后一个更新周期。这里在两次样本之间用单调时钟插值，
 * 并限制单次外推上限，避免卡顿或缓冲时高亮跑得太远。
 * 纯计算、无 Android 依赖，方便单测。
 */
public final class PlaybackClock {

    /** 两次位置样本之间最多外推 200ms，超过视为卡顿，等真实样本追上。 */
    private static final long MAX_EXTRAPOLATION_MS = 200L;
    /** 原始位置回退超过 300ms 视为重播/seek，重新锚定。 */
    private static final long BACKWARD_RESET_MS = 300L;

    private boolean anchored;
    private long anchorPosMs;
    private long anchorTimeMs;
    private long lastRawPosMs;
    private long lastOutputMs;

    public void reset() {
        anchored = false;
        anchorPosMs = 0L;
        anchorTimeMs = 0L;
        lastRawPosMs = 0L;
        lastOutputMs = 0L;
    }

    /**
     * 根据最新 MediaPlayer 位置和当前单调时钟估算播放位置。
     *
     * @param rawPosMs    MediaPlayer.getCurrentPosition() 的原始毫秒值
     * @param nowMonoMs   SystemClock.uptimeMillis() 毫秒值
     * @return 平滑后的播放位置，单调不减；音频尚未真正开始时返回 0
     */
    public long estimate(long rawPosMs, long nowMonoMs) {
        long raw = Math.max(0L, rawPosMs);
        if (!anchored) {
            if (raw <= 0L) return 0L;
            anchored = true;
            anchorPosMs = raw;
            anchorTimeMs = nowMonoMs;
            lastRawPosMs = raw;
            lastOutputMs = raw;
            return raw;
        }
        if (raw + BACKWARD_RESET_MS < lastRawPosMs) {
            anchorPosMs = raw;
            anchorTimeMs = nowMonoMs;
            lastRawPosMs = raw;
            lastOutputMs = raw;
            return raw;
        }
        if (raw > lastRawPosMs) {
            anchorPosMs = Math.max(raw, lastOutputMs);
            anchorTimeMs = nowMonoMs;
            lastRawPosMs = raw;
        }
        long elapsed = Math.max(0L, nowMonoMs - anchorTimeMs);
        long predicted = anchorPosMs + Math.min(elapsed, MAX_EXTRAPOLATION_MS);
        if (predicted < lastOutputMs) predicted = lastOutputMs;
        lastOutputMs = predicted;
        return predicted;
    }
}
