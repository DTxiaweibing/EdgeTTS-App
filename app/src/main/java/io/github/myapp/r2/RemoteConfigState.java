package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RemoteConfigState {
    private final int version;
    private final long startTimestamp;
    private final String sha;
    private final List<PlaylistItem> playlist;

    public RemoteConfigState(int version, long startTimestamp, String sha, List<PlaylistItem> playlist) {
        this.version = version;
        this.startTimestamp = startTimestamp;
        this.sha = sha;
        this.playlist = playlist == null
                ? Collections.<PlaylistItem>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(playlist));
    }

    public int getVersion() {
        return version;
    }

    public long getStartTimestamp() {
        return startTimestamp;
    }

    public String getSha() {
        return sha;
    }

    public List<PlaylistItem> getPlaylist() {
        return playlist;
    }
}
