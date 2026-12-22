package io.github.myapp.r2;

public final class PlaylistItem {
    private final String key;
    private final int track;
    private final int durationSec;

    public PlaylistItem(String key, int track, int durationSec) {
        this.key = key == null ? "" : key;
        this.track = track;
        this.durationSec = durationSec;
    }

    public String getKey() {
        return key;
    }

    public int getTrack() {
        return track;
    }

    public int getDurationSec() {
        return durationSec;
    }
}
