package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RadioPlaylistSnapshot {

    public static final class Result {
        private final List<PlaylistItem> playlist;
        private final List<String> missingSelectedKeys;
        private final List<String> anomalies;

        public Result(List<PlaylistItem> playlist, List<String> missingSelectedKeys,
                List<String> anomalies) {
            this.playlist = Collections.unmodifiableList(new ArrayList<>(playlist));
            this.missingSelectedKeys =
                    Collections.unmodifiableList(new ArrayList<>(missingSelectedKeys));
            this.anomalies = Collections.unmodifiableList(new ArrayList<>(anomalies));
        }

        public List<PlaylistItem> getPlaylist() { return playlist; }
        public List<String> getMissingSelectedKeys() { return missingSelectedKeys; }
        public List<String> getAnomalies() { return anomalies; }
    }

    private RadioPlaylistSnapshot() {
    }

    public static List<PlaylistItem> normalize(Collection<PlaylistItem> items) {
        Map<String, PlaylistItem> byKey = new LinkedHashMap<>();
        if (items != null) {
            for (PlaylistItem item : items) {
                if (item == null || item.getKey() == null) continue;
                if (!byKey.containsKey(item.getKey())) byKey.put(item.getKey(), item);
            }
        }
        List<PlaylistItem> out = new ArrayList<>(byKey.values());
        Collections.sort(out, new Comparator<PlaylistItem>() {
            @Override
            public int compare(PlaylistItem a, PlaylistItem b) {
                if (a.getTrack() != b.getTrack()) return Integer.compare(a.getTrack(), b.getTrack());
                return a.getKey().compareTo(b.getKey());
            }
        });
        return out;
    }

    public static Result build(Set<String> selectedKeys, Map<String, R2Item> completeBucketMp3,
            MediaSource media) {
        Map<String, R2Item> bucket = completeBucketMp3 == null
                ? Collections.<String, R2Item>emptyMap() : completeBucketMp3;
        List<PlaylistItem> generated = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        if (selectedKeys != null) {
            for (String key : selectedKeys) {
                R2Item item = key == null ? null : bucket.get(key);
                if (item == null) {
                    if (key != null) missing.add(key);
                    continue;
                }
                MediaMeta meta = media.readMp3(key, item.getSizeBytes());
                int track = meta.getTrack();
                int durationSec = (int) Math.max(0L, meta.getDurationMs() / 1000L);
                generated.add(new PlaylistItem(key, track, durationSec));
            }
        }
        List<PlaylistItem> playlist = normalize(generated);
        List<String> anomalies = new ArrayList<>();
        for (PlaylistItem item : playlist) {
            if (item.getDurationSec() <= 0) anomalies.add("duration<=0: " + item.getKey());
        }
        return new Result(playlist, missing, anomalies);
    }

    public static List<String> invalidPublishedKeys(List<PlaylistItem> published,
            Map<String, R2Item> completeBucketMp3) {
        Map<String, R2Item> bucket = completeBucketMp3 == null
                ? Collections.<String, R2Item>emptyMap() : completeBucketMp3;
        List<String> invalid = new ArrayList<>();
        if (published == null) return invalid;
        for (PlaylistItem item : published) {
            if (item == null || item.getKey() == null) continue;
            if (!bucket.containsKey(item.getKey())) invalid.add(item.getKey());
        }
        return invalid;
    }
}
