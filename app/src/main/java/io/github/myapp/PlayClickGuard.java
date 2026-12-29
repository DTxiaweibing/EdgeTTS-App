package io.github.myapp;

/** 「播放」按钮 400ms 防抖闸：首次或距上次成功获取 ≥ DEBOUNCE_MS 才放行。 */
public final class PlayClickGuard {

    public static final long DEBOUNCE_MS = 400;

    private long lastMs;
    private boolean hasLast = false;

    public synchronized boolean tryAcquire(long nowMs) {
        if (hasLast && nowMs >= lastMs && nowMs - lastMs < DEBOUNCE_MS) return false;
        lastMs = nowMs;
        hasLast = true;
        return true;
    }

    public synchronized void reset() {
        hasLast = false;
        lastMs = 0;
    }
}
