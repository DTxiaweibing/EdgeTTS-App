package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

public class RadioUploadPreparerTest {

    private static final class FakeRemote implements RadioUploadPreparer.RemoteSource {
        private final RemoteConfigState state;
        private int loadCount;

        FakeRemote(RemoteConfigState state) {
            this.state = state;
        }

        @Override
        public RemoteConfigState loadLatest() {
            loadCount++;
            return state;
        }
    }

    private static final class FakeBucket implements RadioUploadPreparer.BucketSource {
        private final List<R2Item> items;

        FakeBucket(R2Item... items) {
            this.items = Arrays.asList(items);
        }

        @Override
        public List<R2Item> listAll() {
            return items;
        }
    }

    private static final class FakeMedia implements MediaSource {
        private final Map<String, MediaMeta> mp3 = new HashMap<>();
        private final Map<String, MediaMeta> mp4 = new HashMap<>();
        private final List<String> mp3Reads = Collections.synchronizedList(new ArrayList<String>());
        private final List<String> mp4Reads = Collections.synchronizedList(new ArrayList<String>());
        private final List<Long> mp4Sizes = Collections.synchronizedList(new ArrayList<Long>());

        FakeMedia putMp3(String key, int track, long durationMs) {
            mp3.put(key, new MediaMeta(track, durationMs, null));
            return this;
        }

        FakeMedia putMp4(String key, long durationMs) {
            mp4.put(key, new MediaMeta(0, durationMs, null));
            return this;
        }

        @Override
        public MediaMeta readMp3(String key, long sizeBytes) {
            mp3Reads.add(key);
            MediaMeta meta = mp3.get(key);
            if (meta == null) throw new AssertionError("unexpected readMp3: " + key);
            return meta;
        }

        @Override
        public MediaMeta readMp4(String key, long sizeBytes) {
            mp4Reads.add(key);
            mp4Sizes.add(sizeBytes);
            MediaMeta meta = mp4.get(key);
            if (meta == null) throw new AssertionError("unexpected readMp4: " + key);
            return meta;
        }
    }

    @Test
    public void prepare_loadsLatestRemoteAndUsesUploadTimeForUpdatedAt() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("a.mp3", 1, 100)));
        FakeRemote remote = new FakeRemote(latest);
        FakeBucket bucket = new FakeBucket(file("a.mp3", 123L));
        FakeMedia media = new FakeMedia().putMp3("a.mp3", 1, 100000L);
        Set<String> selected = new LinkedHashSet<>(Collections.singletonList("a.mp3"));
        RadioUploadPreparer.Request request =
                new RadioUploadPreparer.Request(baseConfig(), false, selected);

        selected.add("other.mp3");
        RadioUploadPreparer.Result result = RadioUploadPreparer.prepare(
                remote, bucket, request, media, 2000L, null);

        assertSame(latest, result.getRemote());
        assertEquals(1, remote.loadCount);
        assertEquals(Collections.singletonList("a.mp3"),
                new ArrayList<>(request.getSelectedKeys()));
        assertThrows(UnsupportedOperationException.class,
                () -> request.getSelectedKeys().add("x.mp3"));
        JSONObject root = JSON.parseObject(result.getGenerated().getJson());
        assertEquals(2000L, root.getLongValue("updated_at"));
        assertEquals(6, root.getIntValue("version"));
        assertEquals(6, result.getGenerated().getNextVersion());
        assertEquals(1, result.getSnapshot().getPlaylist().size());
        assertEquals("a.mp3", result.getConfig().getPlaylist().get(0).getKey());
    }

    @Test
    public void prepare_missingSelectedKeyAbortsBeforeBuild() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("a.mp3", 1, 100)));
        FakeBucket bucket = new FakeBucket(file("a.mp3", 123L));
        FakeMedia media = new FakeMedia().putMp3("a.mp3", 1, 100000L);
        Set<String> selected = new LinkedHashSet<>(Arrays.asList("a.mp3", "gone.mp3"));
        RadioUploadPreparer.Request request =
                new RadioUploadPreparer.Request(baseConfig(), false, selected);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> RadioUploadPreparer.prepare(
                        new FakeRemote(latest), bucket, request, media, 2000L, null));

        assertTrue(error.getMessage().contains("gone.mp3"));
        assertEquals(Collections.singletonList("a.mp3"), media.mp3Reads);
        assertFalse(media.mp3Reads.contains("gone.mp3"));
    }

    @Test
    public void prepare_confirmationBoundToChangedCurrentFileRequiresReask() throws Exception {
        FakeRemote remote = new FakeRemote(new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("A", 1, 100), item("B", 2, 200), item("C", 3, 300))));
        FakeBucket bucket = new FakeBucket(file("C", 300L));
        FakeMedia media = new FakeMedia().putMp3("C", 3, 300000L);
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), false, set("C"));

        RadioUploadPreparer.Result first = RadioUploadPreparer.prepare(
                remote, bucket, request, media, 1080L, null);
        assertNull(first.getGenerated().getJson());
        assertTrue(first.getGenerated().requiresForceConfirm());
        assertEquals("A", first.getGenerated().getForceConfirmFile());

        RadioUploadPreparer.Result second = RadioUploadPreparer.prepare(
                remote, bucket, request, media, 1120L,
                first.getGenerated().getForceConfirmFile());
        assertTrue(second.getGenerated().requiresForceConfirm());
        assertEquals("B", second.getGenerated().getForceConfirmFile());
        assertEquals("B", second.getGenerated().getCurrentItem().getKey());
        assertEquals(20, second.getGenerated().getCurrentPositionSec());
        assertNull(second.getGenerated().getJson());
        assertEquals(2, remote.loadCount);
    }

    @Test
    public void prepare_forceConfirmedSameFileAppliesForcedSwitch() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("A", 1, 100), item("B", 2, 200)));
        FakeBucket bucket = new FakeBucket(file("B", 200L));
        FakeMedia media = new FakeMedia().putMp3("B", 2, 200000L);
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), false, set("B"));

        RadioUploadPreparer.Result result = RadioUploadPreparer.prepare(
                new FakeRemote(latest), bucket, request, media, 1080L, "A");

        assertNotNull(result.getGenerated().getJson());
        JSONObject root = JSON.parseObject(result.getGenerated().getJson());
        assertEquals(1080L, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        assertEquals(1080L, result.getGenerated().getStartTimestamp());
        RadioTimeline.Result located = RadioTimeline.locate(
                result.getGenerated().getPlaylist(), 1080L, 1080L);
        assertEquals("B", located.getItem().getKey());
        assertEquals(0, located.getPositionSec());
        assertTrue(result.getGenerated().isForceApplied());
        assertFalse(result.getGenerated().requiresForceConfirm());
    }

    @Test
    public void prepare_naturalAdvanceToRetainedTrackDoesNotRequireForce() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("A", 1, 100), item("B", 2, 200)));
        FakeBucket bucket = new FakeBucket(file("A", 100L), file("B", 200L), file("C", 300L));
        FakeMedia media = new FakeMedia()
                .putMp3("A", 1, 100000L)
                .putMp3("B", 2, 200000L)
                .putMp3("C", 3, 300000L);
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), false, set("A", "B", "C"));

        RadioUploadPreparer.Result result = RadioUploadPreparer.prepare(
                new FakeRemote(latest), bucket, request, media, 1150L, "A");

        assertNotNull(result.getGenerated().getJson());
        assertFalse(result.getGenerated().requiresForceConfirm());
        assertFalse(result.getGenerated().isForceApplied());
        assertEquals("B", result.getGenerated().getCurrentItem().getKey());
        assertEquals(50, result.getGenerated().getCurrentPositionSec());
        assertEquals(1000L, result.getGenerated().getStartTimestamp());
        RadioTimeline.Result located = RadioTimeline.locate(
                result.getGenerated().getPlaylist(), 1000L, 1150L);
        assertEquals("B", located.getItem().getKey());
        assertEquals(50, located.getPositionSec());
    }

    @Test
    public void prepare_autoMainEndReadsMainVideoDuration() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("a.mp3", 1, 100)));
        FakeBucket bucket = new FakeBucket(file("a.mp3", 123L), file("m.mp4", 123L));
        FakeMedia media = new FakeMedia()
                .putMp3("a.mp3", 1, 100000L)
                .putMp4("m.mp4", 600000L);
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), true, set("a.mp3"));

        RadioUploadPreparer.Result result = RadioUploadPreparer.prepare(
                new FakeRemote(latest), bucket, request, media, 2000L, null);

        assertEquals(2600L, result.getConfig().getMainEndSec());
        assertEquals(2000L, result.getConfig().getMainStartSec());
        assertEquals(Collections.singletonList("m.mp4"), media.mp4Reads);
        assertEquals(Collections.singletonList(123L), media.mp4Sizes);
        assertEquals("a.mp3", result.getConfig().getPlaylist().get(0).getKey());
        assertEquals("https://pub.example.com", result.getConfig().getPublicDomain());
    }

    @Test
    public void prepare_missingMainVideoOrZeroDurationFails() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("a.mp3", 1, 100)));
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), true, set("a.mp3"));
        FakeMedia missingMedia = new FakeMedia().putMp3("a.mp3", 1, 100000L);

        assertThrows(IllegalArgumentException.class,
                () -> RadioUploadPreparer.prepare(new FakeRemote(latest),
                        new FakeBucket(file("a.mp3", 123L)), request, missingMedia, 2000L, null));
        assertTrue(missingMedia.mp4Reads.isEmpty());

        FakeMedia zeroMedia = new FakeMedia()
                .putMp3("a.mp3", 1, 100000L)
                .putMp4("m.mp4", 0L);
        assertThrows(IllegalArgumentException.class,
                () -> RadioUploadPreparer.prepare(new FakeRemote(latest),
                        new FakeBucket(file("a.mp3", 123L), file("m.mp4", 123L)),
                        request, zeroMedia, 2000L, null));
        assertEquals(Collections.singletonList("m.mp4"), zeroMedia.mp4Reads);
    }

    @Test
    public void prepare_reusesLongLivedMediaCacheAcrossPreviewUploadAndForceConfirm() throws Exception {
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("A", 1, 100), item("B", 2, 200), item("C", 3, 300)));
        FakeRemote remote = new FakeRemote(latest);
        FakeBucket bucket = new FakeBucket(file("A", 100L), file("B", 200L), file("C", 300L),
                file("m.mp4", 123L));
        FakeMedia media = new FakeMedia()
                .putMp3("B", 2, 200000L)
                .putMp3("C", 3, 300000L)
                .putMp4("m.mp4", 600000L);
        PrefetchingMediaSource sharedCache = new PrefetchingMediaSource(media);
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), true, set("B", "C"));

        RadioUploadPreparer.Result preview = RadioUploadPreparer.prepare(
                remote, bucket, request, sharedCache, 1080L, null);
        RadioUploadPreparer.Result upload = RadioUploadPreparer.prepare(
                remote, bucket, request, sharedCache, 1080L, null);
        RadioUploadPreparer.Result confirmed = RadioUploadPreparer.prepare(
                remote, bucket, request, sharedCache, 1120L,
                preview.getGenerated().getForceConfirmFile());

        assertTrue(preview.getGenerated().requiresForceConfirm());
        assertEquals("A", preview.getGenerated().getForceConfirmFile());
        assertTrue(upload.getGenerated().requiresForceConfirm());
        assertNotNull(confirmed.getGenerated().getJson());
        assertEquals(2, media.mp3Reads.size());
        assertTrue(media.mp3Reads.containsAll(Arrays.asList("B", "C")));
        assertEquals(Collections.singletonList("m.mp4"), media.mp4Reads);
        assertEquals(3, remote.loadCount);
        assertEquals(upload.getConfig().getMainEndSec(), confirmed.getConfig().getMainEndSec());
    }

    @Test
    public void prepare_loadsRemoteAndBucketConcurrently() throws Exception {
        final CyclicBarrier barrier = new CyclicBarrier(2);
        RemoteConfigState latest = new RemoteConfigState(5, 1000L, "latest-sha",
                list(item("a.mp3", 1, 100)));
        RadioUploadPreparer.RemoteSource remote = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return latest;
        };
        RadioUploadPreparer.BucketSource bucket = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return new FakeBucket(file("a.mp3", 123L)).listAll();
        };
        FakeMedia media = new FakeMedia().putMp3("a.mp3", 1, 100000L);
        RadioUploadPreparer.Request request = new RadioUploadPreparer.Request(
                baseConfig(), false, set("a.mp3"));

        RadioUploadPreparer.Result result = RadioUploadPreparer.prepare(
                remote, bucket, request, media, 2000L, null);

        assertEquals(1, result.getGenerated().getNextVersion() - latest.getVersion());
    }

    private static RadioConfig baseConfig() {
        return new RadioConfig("https://pub.example.com", "欢迎来到直播间", 100L, 1, 3,
                "welcome-flow-6", "欢迎来到直播间", 2000L, 3000L, 10,
                Collections.<PlaylistItem>emptyList(), "w.mp4", "m.mp4", "c.mp4");
    }

    private static R2Item file(String key, long sizeBytes) {
        return new R2Item(key, key, R2Item.Kind.FILE, sizeBytes, "2026-12-23T00:00:00Z");
    }

    private static PlaylistItem item(String key, int track, int durationSec) {
        return new PlaylistItem(key, track, durationSec);
    }

    private static List<PlaylistItem> list(PlaylistItem... items) {
        return Arrays.asList(items);
    }

    private static Set<String> set(String... keys) {
        return new LinkedHashSet<>(Arrays.asList(keys));
    }
}
