package io.github.myapp.r2;

public final class MediaMeta {
    private final int track;
    private final long durationMs;
    private final String anomaly;

    public MediaMeta(int track, long durationMs, String anomaly) {
        this.track = track;
        this.durationMs = durationMs;
        this.anomaly = anomaly;
    }

    public int getTrack() {
        return track;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public String getAnomaly() {
        return anomaly;
    }
}
