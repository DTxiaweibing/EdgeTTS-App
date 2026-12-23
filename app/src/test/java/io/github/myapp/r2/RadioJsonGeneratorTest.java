package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

public class RadioJsonGeneratorTest {

    @Test
    public void build_outputsExactSchemaKeysAndFreshSnapshotEntries() {
        List<PlaylistItem> playlist = list(
                item("水产必学班/通过体色判断虾病.mp3", 3, 582),
                item("水产必学班/坏歌.mp3", 9, 0),
                item("水产必学班/对虾放苗前养殖池水质的处理.mp3", 1, 115));
        RemoteConfigState prev = new RemoteConfigState(32, 1797879056L, "old-sha", playlist);
        RadioConfig cfg = configWith(1797879772L, 1797879472L, 1800, 1, 1, playlist,
                "水产必学班/暖场视频_迎新.mp4", "直播视频.mp4", "直播视频.mp4");

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1798000000L);
        JSONObject root = parse(r);

        assertEquals(new HashSet<>(Arrays.asList(
                "version", "updated_at", "marquee", "carousel", "sessions")), root.keySet());
        assertEquals(33, r.getNextVersion());
        assertEquals(33, root.getIntValue("version"));
        assertEquals(1798000000L, root.getLongValue("updated_at"));
        assertEquals(1797879056L, r.getStartTimestamp());
        assertActualShape(root, r);
    }

    private void assertActualShape(JSONObject root, RadioJsonGenerator.Result r) {
        JSONObject marquee = root.getJSONObject("marquee");
        assertEquals(new HashSet<>(Arrays.asList("text", "lead_seconds", "interval_min", "interval_max")),
                marquee.keySet());
        assertEquals(300, marquee.getIntValue("lead_seconds"));
        assertEquals(1, marquee.getIntValue("interval_min"));
        assertEquals(1, marquee.getIntValue("interval_max"));

        JSONObject carousel = root.getJSONObject("carousel");
        assertEquals(new HashSet<>(Arrays.asList("start_timestamp", "playlist")), carousel.keySet());
        assertEquals(1797879056L, carousel.getLongValue("start_timestamp"));
        assertPlaylist(carousel.getJSONArray("playlist"));
        assertSession(root.getJSONArray("sessions").getJSONObject(0));
        assertTrue(r.getAnomalies().contains("duration<=0: 水产必学班/坏歌.mp3"));
    }

    private void assertPlaylist(JSONArray out) {
        assertEquals(3, out.size());
        JSONObject first = out.getJSONObject(0);
        assertEquals(new HashSet<>(Arrays.asList("track", "file", "duration")), first.keySet());
        assertEquals("水产必学班/对虾放苗前养殖池水质的处理.mp3", first.getString("file"));
        assertEquals(1, first.getIntValue("track"));
        assertEquals(115, first.getIntValue("duration"));
        assertEquals("水产必学班/通过体色判断虾病.mp3", out.getJSONObject(1).getString("file"));
        assertEquals(3, out.getJSONObject(1).getIntValue("track"));
        assertEquals("水产必学班/坏歌.mp3", out.getJSONObject(2).getString("file"));
    }

    private void assertSession(JSONObject session) {
        assertEquals(new HashSet<>(Arrays.asList(
                "id", "title", "warmup_start", "main_start", "main_end",
                "warmup_video", "main_video", "cooldown_video")), session.keySet());
        assertEquals(1797877972L, session.getLongValue("warmup_start"));
        assertEquals(1797879772L, session.getLongValue("main_start"));
        assertEquals(1797883354L, session.getLongValue("main_end"));
        assertEquals("水产必学班/暖场视频_迎新.mp4", session.getString("warmup_video"));
        assertEquals("直播视频.mp4", session.getString("main_video"));
        assertEquals("直播视频.mp4", session.getString("cooldown_video"));
    }

    @Test
    public void build_removesUnselectedAndMissingOldItems() {
        RemoteConfigState prev = new RemoteConfigState(4, 1000L, "sha", list(
                item("old.mp3", 1, 100), item("missing.mp3", 2, 100), item("keep.mp3", 5, 120)));
        RadioConfig cfg = config(list(item("keep.mp3", 3, 100)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1240L);
        JSONObject root = parse(r);

        assertEquals(1200L, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        JSONArray out = root.getJSONObject("carousel").getJSONArray("playlist");
        assertEquals(1, out.size());
        assertPlaylistEntry(out, 0, "keep.mp3", 3, 100);
        assertEquals(1, r.getPlaylist().size());
        assertEquals("keep.mp3", r.getPlaylist().get(0).getKey());
        assertFalse(r.getJson().contains("old.mp3"));
        assertFalse(r.getJson().contains("missing.mp3"));
        assertFalse(r.requiresForceConfirm());
    }

    @Test
    public void build_selectedOnlyNewFilesHasNoOldItems() {
        RemoteConfigState prev = new RemoteConfigState(1, 1000L, "sha", list(
                item("old.mp3", 1, 100)));
        RadioConfig cfg = config(list(item("new.mp3", 1, 60)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1040L, "old.mp3");
        JSONObject root = parse(r);
        JSONArray out = root.getJSONObject("carousel").getJSONArray("playlist");

        assertEquals(1, out.size());
        assertEquals("new.mp3", out.getJSONObject(0).getString("file"));
        assertEquals(1040L, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        assertTrue(r.isForceApplied());
        assertFalse(r.getJson().contains("old.mp3"));
    }

    @Test
    public void build_sortsByTrackThenFileAndDeduplicates() {
        RadioConfig cfg = config(list(
                item("b.mp3", 2, 100),
                item("a2.mp3", 1, 50),
                item("a1.mp3", 1, 40),
                item("b.mp3", 2, 999),
                item("c.mp3", 3, 70)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, null, 1798000000L);
        JSONArray out = parse(r).getJSONObject("carousel").getJSONArray("playlist");

        assertEquals(4, out.size());
        assertPlaylistEntry(out, 0, "a1.mp3", 1, 40);
        assertPlaylistEntry(out, 1, "a2.mp3", 1, 50);
        assertPlaylistEntry(out, 2, "b.mp3", 2, 100);
        assertPlaylistEntry(out, 3, "c.mp3", 3, 70);
        assertEquals(4, r.getPlaylist().size());
        assertEquals("b.mp3", r.getPlaylist().get(2).getKey());
        assertEquals(100, r.getPlaylist().get(2).getDurationSec());
    }

    @Test
    public void build_firstGeneration_usesUploadTimeForUpdatedAtAndStart() {
        long nowSec = 1798000000L;
        RadioConfig cfg = config(list(item("a.mp3", 1, 100)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, null, nowSec);
        JSONObject root = parse(r);

        assertEquals(nowSec, root.getLongValue("updated_at"));
        assertEquals(nowSec, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        assertEquals(nowSec, r.getStartTimestamp());
        assertEquals(1, root.getIntValue("version"));
        assertEquals(1, r.getNextVersion());
    }

    @Test
    public void build_playlistUnchangedOnlyMarqueeChanges_keepsOldStart() {
        long oldStart = 1797879056L;
        List<PlaylistItem> prevList = list(
                item("b.mp3", 2, 200), item("a.mp3", 1, 100), item("a.mp3", 1, 100));
        RemoteConfigState prev = new RemoteConfigState(5, oldStart, "sha", prevList);
        RadioConfig cfg = new RadioConfig("https://pub.example.com", "新的跑马灯文案",
                1797879472L, 2, 4, "welcome-flow-33", "新的标题",
                1797879772L, 1797883354L, 1800,
                list(item("a.mp3", 1, 100), item("b.mp3", 2, 200)),
                "w.mp4", "m.mp4", "c.mp4");

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1798000000L);
        JSONObject root = parse(r);

        assertEquals(oldStart, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        assertEquals(oldStart, r.getStartTimestamp());
        assertEquals(1798000000L, root.getLongValue("updated_at"));
        assertEquals(2, r.getPlaylist().size());
        assertEquals("a.mp3", r.getPlaylist().get(0).getKey());
    }

    @Test
    public void build_currentTrackRetained_reanchorsAtUploadTime() {
        List<PlaylistItem> oldList = list(item("A", 2, 100), item("B", 3, 200));
        RemoteConfigState prev = new RemoteConfigState(3, 1000L, "sha", oldList);
        RadioConfig cfg = config(list(item("X", 1, 50), item("A", 2, 100), item("B", 3, 200)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1040L);
        JSONObject root = parse(r);

        assertEquals(950L, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        assertEquals(950L, r.getStartTimestamp());
        RadioTimeline.Result located = RadioTimeline.locate(r.getPlaylist(), 950L, 1040L);
        assertEquals("A", located.getItem().getKey());
        assertEquals(40, located.getPositionSec());
        assertEquals("A", r.getCurrentItem().getKey());
        assertEquals(40, r.getCurrentPositionSec());
        assertFalse(r.requiresForceConfirm());
        assertFalse(r.isForceApplied());
    }

    @Test
    public void build_currentTrackRemoved_returnsNullJsonAndForceInfo() {
        RemoteConfigState prev = new RemoteConfigState(3, 1000L, "sha",
                list(item("A", 1, 100), item("B", 2, 200)));
        RadioConfig cfg = config(list(item("B", 2, 200)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1080L);
        assertNull(r.getJson());
        assertTrue(r.requiresForceConfirm());
        assertEquals("A", r.getForceConfirmFile());
        assertEquals("A", r.getCurrentItem().getKey());
        assertEquals(80, r.getCurrentPositionSec());
        assertEquals(20, r.getCurrentRemainingSec());
        assertEquals("B", r.getNextItem().getKey());
        assertEquals(0L, r.getStartTimestamp());
        assertFalse(r.isForceApplied());
        assertEquals(1, r.getPlaylist().size());
        assertEquals("B", r.getPlaylist().get(0).getKey());
        assertEquals(4, r.getNextVersion());

        RadioJsonGenerator.Result explicitNull = RadioJsonGenerator.build(cfg, prev, 1080L, null);
        assertNull(explicitNull.getJson());
        assertTrue(explicitNull.requiresForceConfirm());
    }

    @Test
    public void build_forcedSwitchConfirmedByFileName_emitsNextFromZero() {
        RemoteConfigState prev = new RemoteConfigState(3, 1000L, "sha",
                list(item("A", 1, 100), item("B", 2, 200)));
        RadioConfig cfg = config(list(item("B", 2, 200)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1080L, "A");
        JSONObject root = parse(r);

        assertEquals(1080L, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        assertEquals(1080L, r.getStartTimestamp());
        RadioTimeline.Result located = RadioTimeline.locate(r.getPlaylist(), 1080L, 1080L);
        assertEquals("B", located.getItem().getKey());
        assertEquals(0, located.getPositionSec());
        assertTrue(r.isForceApplied());
        assertFalse(r.requiresForceConfirm());
        assertNull(r.getForceConfirmFile());
        assertEquals("B", r.getNextItem().getKey());
        JSONArray out = root.getJSONObject("carousel").getJSONArray("playlist");
        assertEquals(1, out.size());
        assertEquals("B", out.getJSONObject(0).getString("file"));
    }

    @Test
    public void build_forcedFileMismatch_returnsNullJsonAndNewForceFile() {
        RemoteConfigState prev = new RemoteConfigState(3, 1000L, "sha",
                list(item("A", 1, 100), item("B", 2, 200)));
        RadioConfig cfg = config(list(item("A", 1, 100)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1120L, "A");
        assertNull(r.getJson());
        assertTrue(r.requiresForceConfirm());
        assertEquals("B", r.getForceConfirmFile());
        assertEquals("B", r.getCurrentItem().getKey());
        assertEquals(20, r.getCurrentPositionSec());
        assertEquals(180, r.getCurrentRemainingSec());
        assertEquals("A", r.getNextItem().getKey());
        assertFalse(r.isForceApplied());
    }

    @Test
    public void build_shortenedCurrentRequiresForce() {
        RemoteConfigState prev = new RemoteConfigState(3, 1000L, "sha",
                list(item("A", 1, 100), item("B", 2, 200)));
        RadioConfig cfg = config(list(item("A", 1, 80), item("B", 2, 200)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1080L);
        assertNull(r.getJson());
        assertTrue(r.requiresForceConfirm());
        assertEquals("A", r.getForceConfirmFile());
        assertEquals("A", r.getCurrentItem().getKey());
        assertEquals(80, r.getCurrentPositionSec());
        assertEquals(20, r.getCurrentRemainingSec());
        assertEquals("B", r.getNextItem().getKey());

        RadioJsonGenerator.Result confirmed = RadioJsonGenerator.build(cfg, prev, 1080L, "A");
        JSONObject root = parse(confirmed);
        assertTrue(confirmed.isForceApplied());
        assertEquals(1000L, confirmed.getStartTimestamp());
        assertEquals(1000L, root.getJSONObject("carousel").getLongValue("start_timestamp"));
        RadioTimeline.Result located = RadioTimeline.locate(confirmed.getPlaylist(), 1000L, 1080L);
        assertEquals("B", located.getItem().getKey());
        assertEquals(0, located.getPositionSec());
    }

    @Test
    public void build_allDurationsZeroOrEmptyRejected() {
        RemoteConfigState prev = new RemoteConfigState(1, 100L, "sha", list(item("a.mp3", 1, 100)));
        assertIllegal(config(list()), prev);
        assertIllegal(config(list(item("bad.mp3", 1, 0))), prev);
        assertIllegal(config(list(item("bad.mp3", 1, 0), item("bad2.mp3", 2, -5))), prev);
    }

    @Test
    public void build_keepsBadDurationItemAndReportsAnomaly() {
        RadioConfig cfg = config(list(item("good", 1, 100), item("bad", 2, 0)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, null, 500L);
        JSONArray out = parse(r).getJSONObject("carousel").getJSONArray("playlist");

        assertEquals(2, out.size());
        assertEquals("good", out.getJSONObject(0).getString("file"));
        assertEquals(100, out.getJSONObject(0).getIntValue("duration"));
        assertEquals("bad", out.getJSONObject(1).getString("file"));
        assertEquals(0, out.getJSONObject(1).getIntValue("duration"));
        assertTrue(r.getAnomalies().contains("duration<=0: bad"));
        assertEquals(1, r.getAnomalies().size());
    }

    @Test
    public void build_toRemoteStateCarriesUploadedFields() {
        RemoteConfigState prev = new RemoteConfigState(7, 1000L, "old-sha",
                list(item("A", 2, 100)));
        RadioConfig cfg = config(list(item("X", 1, 50), item("A", 2, 100)));

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1050L);
        RemoteConfigState next = r.toRemoteState("new-sha");

        assertEquals(8, next.getVersion());
        assertEquals(r.getNextVersion(), next.getVersion());
        assertEquals(r.getStartTimestamp(), next.getStartTimestamp());
        assertEquals(950L, next.getStartTimestamp());
        assertEquals("new-sha", next.getSha());
        assertEquals(2, next.getPlaylist().size());
        assertEquals("X", next.getPlaylist().get(0).getKey());
        assertEquals("A", next.getPlaylist().get(1).getKey());
        assertEquals(r.getPlaylist().size(), next.getPlaylist().size());
    }

    @Test
    public void rejectsMarqueeAfterMainStart() {
        RemoteConfigState prev = new RemoteConfigState(1, 100L, "sha", Arrays.<PlaylistItem>asList());
        RadioConfig cfg = configWith(200L, 201L, 1800, 1, 1,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4");
        assertIllegal(cfg, prev);
    }

    @Test
    public void rejectsInvalidInterval() {
        RemoteConfigState prev = new RemoteConfigState(1, 100L, "sha", Arrays.<PlaylistItem>asList());
        RadioConfig cfg = configWith(200L, 100L, 1800, 5, 3,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4");
        assertIllegal(cfg, prev);
    }

    @Test
    public void rejectsEmptySessionIdOrTitle() {
        RemoteConfigState prev = new RemoteConfigState(1, 100L, "sha", Arrays.<PlaylistItem>asList());
        assertIllegal(new RadioConfig("d", "t", 100L, 1, 1, "", "标题", 200L, 300L, 1800,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4"), prev);
        assertIllegal(new RadioConfig("d", "t", 100L, 1, 1, "id", "  ", 200L, 300L, 1800,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4"), prev);
    }

    @Test
    public void rejectsEmptyVideosOrPlaylistOrBadMainEnd() {
        RemoteConfigState prev = new RemoteConfigState(1, 100L, "sha", Arrays.<PlaylistItem>asList());
        assertIllegal(new RadioConfig("d", "t", 100L, 1, 1, "id", "标题", 200L, 300L, 1800,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "", "m.mp4", "c.mp4"), prev);
        assertIllegal(new RadioConfig("d", "t", 100L, 1, 1, "id", "标题", 200L, 300L, 1800,
                Arrays.<PlaylistItem>asList(), "w.mp4", "m.mp4", "c.mp4"), prev);
        assertIllegal(new RadioConfig("d", "t", 100L, 1, 1, "id", "标题", 200L, 200L, 1800,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4"), prev);
    }

    @Test
    public void rejectsMissingMarqueeStartOrNegativeWarmupLead() {
        RemoteConfigState prev = new RemoteConfigState(1, 100L, "sha", Arrays.<PlaylistItem>asList());
        assertIllegal(new RadioConfig("d", "t", 0L, 1, 1, "id", "标题", 200L, 300L, 1800,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4"), prev);
        assertIllegal(new RadioConfig("d", "t", 100L, 1, 1, "id", "标题", 200L, 300L, -1,
                Arrays.asList(new PlaylistItem("a.mp3", 1, 1)), "w.mp4", "m.mp4", "c.mp4"), prev);
    }

    private void assertIllegal(RadioConfig cfg, RemoteConfigState prev) {
        try {
            RadioJsonGenerator.build(cfg, prev, 999L);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().length() > 0);
        }
    }

    private static PlaylistItem item(String key, int track, int durationSec) {
        return new PlaylistItem(key, track, durationSec);
    }

    private static List<PlaylistItem> list(PlaylistItem... items) {
        return Arrays.asList(items);
    }

    private static RadioConfig config(List<PlaylistItem> playlist) {
        return configWith(200L, 100L, 1800, 1, 1, playlist, "w.mp4", "m.mp4", "c.mp4");
    }

    private static JSONObject parse(RadioJsonGenerator.Result r) {
        assertNotNull(r.getJson());
        return JSON.parseObject(r.getJson());
    }

    private static void assertPlaylistEntry(JSONArray out, int index, String file,
            int track, int duration) {
        JSONObject o = out.getJSONObject(index);
        assertEquals(new HashSet<>(Arrays.asList("track", "file", "duration")), o.keySet());
        assertEquals(file, o.getString("file"));
        assertEquals(track, o.getIntValue("track"));
        assertEquals(duration, o.getIntValue("duration"));
    }

    private static RadioConfig configWith(long mainStart, long marqueeStart, int warmupLead,
            int intervalMin, int intervalMax, List<PlaylistItem> playlist,
            String warmupVideo, String mainVideo, String cooldownVideo) {
        return new RadioConfig("https://pub.example.com", "欢迎来到水产必学班直播间测试",
                marqueeStart, intervalMin, intervalMax, "welcome-flow-33", "欢迎来到直播间测试",
                mainStart, mainStart + 3582L, warmupLead, playlist,
                warmupVideo, mainVideo, cooldownVideo);
    }
}
