package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class RadioPlaylistSnapshotTest {

    private static final class FakeMediaSource implements MediaSource {
        private final Map<String, MediaMeta> metas = new HashMap<>();
        private final Map<String, MediaMeta> defaults = new HashMap<>();

        FakeMediaSource put(String key, int track, long durationMs) {
            metas.put(key, new MediaMeta(track, durationMs, null));
            return this;
        }

        FakeMediaSource putDefault(int track, long durationMs) {
            defaults.put("default", new MediaMeta(track, durationMs, null));
            return this;
        }

        @Override
        public MediaMeta readMp3(String key, long sizeBytes) {
            MediaMeta meta = metas.get(key);
            if (meta != null) return meta;
            MediaMeta fallback = defaults.get("default");
            return fallback != null ? fallback : new MediaMeta(3, 582900L, null);
        }

        @Override
        public MediaMeta readMp4(String key, long sizeBytes) {
            return readMp3(key, sizeBytes);
        }
    }

    private static R2Item file(String key) {
        String name = key.contains("/") ? key.substring(key.lastIndexOf('/') + 1) : key;
        return new R2Item(name, key, R2Item.Kind.FILE, 1234L, "2026-12-23T00:00:00Z");
    }

    private static Map<String, R2Item> bucket(R2Item... items) {
        Map<String, R2Item> map = new LinkedHashMap<>();
        for (R2Item item : items) map.put(item.getKey(), item);
        return map;
    }

    private static Set<String> selected(String... keys) {
        return new HashSet<>(Arrays.asList(keys));
    }

    private static List<String> keys(List<PlaylistItem> items) {
        List<String> out = new ArrayList<>();
        for (PlaylistItem item : items) out.add(item.getKey());
        return out;
    }

    @Test
    public void normalize_dedupesByFileAndSortsTrackThenFile() {
        List<PlaylistItem> input = Arrays.asList(
                new PlaylistItem("b.mp3", 9, 10),
                new PlaylistItem("z.mp3", 3, 10),
                new PlaylistItem("a.mp3", 3, 10),
                new PlaylistItem("z.mp3", 3, 10));

        List<PlaylistItem> out = RadioPlaylistSnapshot.normalize(input);

        assertEquals(Arrays.asList("a.mp3", "z.mp3", "b.mp3"), keys(out));

        List<PlaylistItem> conflicting = Arrays.asList(
                new PlaylistItem("z.mp3", 5, 77),
                new PlaylistItem("z.mp3", 2, 11));
        List<PlaylistItem> kept = RadioPlaylistSnapshot.normalize(conflicting);
        assertEquals(1, kept.size());
        assertEquals(5, kept.get(0).getTrack());
        assertEquals(77, kept.get(0).getDurationSec());
    }

    @Test
    public void build_snapshotOnlyContainsSelectedExistingMp3() {
        Map<String, R2Item> bucket = bucket(file("a.mp3"), file("b.mp3"));
        RadioPlaylistSnapshot.Result result = RadioPlaylistSnapshot.build(
                selected("a.mp3", "missing.mp3"), bucket, new FakeMediaSource());

        assertEquals(Collections.singletonList("a.mp3"), keys(result.getPlaylist()));
        assertEquals(Collections.singletonList("missing.mp3"), result.getMissingSelectedKeys());
    }

    @Test
    public void build_usesFreshMetadataFromMediaSource() {
        FakeMediaSource media = new FakeMediaSource().put("a.mp3", 3, 582900L);
        RadioPlaylistSnapshot.Result result = RadioPlaylistSnapshot.build(
                selected("a.mp3"), bucket(file("a.mp3")), media);

        assertEquals(1, result.getPlaylist().size());
        PlaylistItem first = result.getPlaylist().get(0);
        assertEquals(3, first.getTrack());
        assertEquals("a.mp3", first.getKey());
        assertEquals(582, first.getDurationSec());
    }

    @Test
    public void build_keepsSelectedKeyOutsideUiFilter() {
        Map<String, R2Item> bucket = bucket(file("other/far.mp3"));
        RadioPlaylistSnapshot.Result result = RadioPlaylistSnapshot.build(
                selected("other/far.mp3"), bucket, new FakeMediaSource());

        assertEquals(Collections.singletonList("other/far.mp3"), keys(result.getPlaylist()));
        assertTrue(result.getMissingSelectedKeys().isEmpty());
    }

    @Test
    public void build_shortenedCurrentRequiresForce() {
        FakeMediaSource media = new FakeMediaSource().put("a.mp3", 3, 80000L);
        RadioPlaylistSnapshot.Result result = RadioPlaylistSnapshot.build(
                selected("a.mp3"), bucket(file("a.mp3")), media);

        assertEquals(1, result.getPlaylist().size());
        assertEquals(80, result.getPlaylist().get(0).getDurationSec());
    }

    @Test
    public void invalidPublishedKeys_listsPublishedButMissingFromBucket() {
        List<PlaylistItem> published = Arrays.asList(
                new PlaylistItem("a.mp3", 3, 582),
                new PlaylistItem("gone.mp3", 4, 100));
        Map<String, R2Item> bucket = bucket(file("a.mp3"));

        List<String> invalid = RadioPlaylistSnapshot.invalidPublishedKeys(published, bucket);

        assertEquals(Collections.singletonList("gone.mp3"), invalid);
    }

    @Test
    public void normalize_zeroAndNegativeDurationsArePreservedForAnomalyReporting() {
        List<PlaylistItem> input = Arrays.asList(
                new PlaylistItem("zero.mp3", 1, 0),
                new PlaylistItem("negative.mp3", 2, -5));
        List<PlaylistItem> normalized = RadioPlaylistSnapshot.normalize(input);

        assertEquals(Arrays.asList("zero.mp3", "negative.mp3"), keys(normalized));
        assertEquals(0, normalized.get(0).getDurationSec());
        assertEquals(-5, normalized.get(1).getDurationSec());

        FakeMediaSource media = new FakeMediaSource()
                .put("bad.mp3", 1, 0L)
                .put("good.mp3", 2, 60000L);
        RadioPlaylistSnapshot.Result result = RadioPlaylistSnapshot.build(
                selected("bad.mp3", "good.mp3"),
                bucket(file("bad.mp3"), file("good.mp3")), media);

        assertEquals(Arrays.asList("bad.mp3", "good.mp3"), keys(result.getPlaylist()));
        assertTrue(result.getAnomalies().contains("duration<=0: bad.mp3"));
        assertFalse(result.getAnomalies().contains("duration<=0: good.mp3"));
    }
}
