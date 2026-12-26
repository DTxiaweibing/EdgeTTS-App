package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class PrefetchingMediaSourceTest {

    private static final class CountingMedia implements MediaSource {
        private final Map<String, AtomicInteger> mp3Reads = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> mp4Reads = new ConcurrentHashMap<>();

        @Override
        public MediaMeta readMp3(String key, long sizeBytes) {
            count(mp3Reads, key);
            return new MediaMeta(1, 60000L, null);
        }

        @Override
        public MediaMeta readMp4(String key, long sizeBytes) {
            count(mp4Reads, key);
            return new MediaMeta(0, 120000L, null);
        }

        int mp3Count(String key) {
            return countOf(mp3Reads, key);
        }

        int mp4Count(String key) {
            return countOf(mp4Reads, key);
        }

        private static void count(Map<String, AtomicInteger> map, String key) {
            map.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        }

        private static int countOf(Map<String, AtomicInteger> map, String key) {
            AtomicInteger value = map.get(key);
            return value == null ? 0 : value.get();
        }
    }

    private static R2Item file(String key, long size) {
        return new R2Item(key, key, R2Item.Kind.FILE, size, "2026-12-23T00:00:00Z");
    }

    @Test
    public void readMp3_cachesByKeyAndSize() {
        CountingMedia delegate = new CountingMedia();
        PrefetchingMediaSource cached = new PrefetchingMediaSource(delegate);

        MediaMeta first = cached.readMp3("a.mp3", 100L);
        MediaMeta second = cached.readMp3("a.mp3", 100L);
        cached.readMp3("a.mp3", 200L);

        assertEquals(first, second);
        assertEquals(2, delegate.mp3Count("a.mp3"));
    }

    @Test
    public void prefetch_skipsMissingSelectedKeysAndCachesExistingOnes() throws Exception {
        CountingMedia delegate = new CountingMedia();
        PrefetchingMediaSource cached = new PrefetchingMediaSource(delegate);
        Map<String, R2Item> mp3 = new LinkedHashMap<>();
        mp3.put("a.mp3", file("a.mp3", 100L));
        mp3.put("b.mp3", file("b.mp3", 200L));
        Set<String> selected = new LinkedHashSet<>(Arrays.asList("a.mp3", "missing.mp3", "b.mp3"));

        cached.prefetch(selected, mp3, null, Collections.<String, R2Item>emptyMap());

        RadioPlaylistSnapshot.Result snapshot = RadioPlaylistSnapshot.build(selected, mp3, cached);
        assertEquals(2, snapshot.getPlaylist().size());
        assertEquals(Collections.singletonList("missing.mp3"), snapshot.getMissingSelectedKeys());
        assertEquals(1, delegate.mp3Count("a.mp3"));
        assertEquals(1, delegate.mp3Count("b.mp3"));
        assertEquals(0, delegate.mp3Count("missing.mp3"));
    }

    @Test
    public void prefetch_skipsKeysAlreadyPrefetched() throws Exception {
        CountingMedia delegate = new CountingMedia();
        PrefetchingMediaSource cached = new PrefetchingMediaSource(delegate);
        Map<String, R2Item> mp3 = new LinkedHashMap<>();
        mp3.put("a.mp3", file("a.mp3", 100L));

        cached.prefetch(Collections.singletonList("a.mp3"), mp3, null,
                Collections.<String, R2Item>emptyMap());
        cached.prefetch(Collections.singletonList("a.mp3"), mp3, null,
                Collections.<String, R2Item>emptyMap());

        assertEquals(1, delegate.mp3Count("a.mp3"));
    }

    @Test
    public void prefetch_readsMp4OnceWhenPresent() throws Exception {
        CountingMedia delegate = new CountingMedia();
        PrefetchingMediaSource cached = new PrefetchingMediaSource(delegate);
        Map<String, R2Item> mp4 = new LinkedHashMap<>();
        mp4.put("m.mp4", file("m.mp4", 500L));

        cached.prefetch(Collections.<String>emptyList(),
                Collections.<String, R2Item>emptyMap(), "m.mp4", mp4);
        MediaMeta meta = cached.readMp4("m.mp4", 500L);

        assertEquals(120000L, meta.getDurationMs());
        assertEquals(1, delegate.mp4Count("m.mp4"));
    }

    @Test
    public void prefetch_skipsAbsentMp4() throws Exception {
        CountingMedia delegate = new CountingMedia();
        PrefetchingMediaSource cached = new PrefetchingMediaSource(delegate);

        cached.prefetch(Collections.<String>emptyList(),
                Collections.<String, R2Item>emptyMap(), "gone.mp4",
                Collections.<String, R2Item>emptyMap());

        assertEquals(0, delegate.mp4Count("gone.mp4"));
    }
}
