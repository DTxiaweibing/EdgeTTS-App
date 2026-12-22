package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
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
    public void buildsActualSchemaAndPreservesRemoteState() {
        RemoteConfigState prev = new RemoteConfigState(32, 1797879056L, "old-sha",
                Arrays.asList(new PlaylistItem("水产必学班/对虾放苗前养殖池水质的处理.mp3", 1, 115)));
        RadioConfig cfg = configWith(1797879772L, 1797879472L, 1800, 1, 1,
                Arrays.asList(
                        new PlaylistItem("水产必学班/通过体色判断虾病.mp3", 3, 582),
                        new PlaylistItem("水产必学班/坏歌.mp3", 9, 0),
                        new PlaylistItem("水产必学班/对虾放苗前养殖池水质的处理.mp3", 99, 999)),
                "水产必学班/暖场视频_迎新.mp4", "直播视频.mp4", "直播视频.mp4");

        RadioJsonGenerator.Result r = RadioJsonGenerator.build(cfg, prev, 1798000000L);
        JSONObject root = JSON.parseObject(r.getJson());

        assertEquals(new HashSet<>(Arrays.asList(
                "version", "updated_at", "marquee", "carousel", "sessions")), root.keySet());
        assertEquals(33, r.getNextVersion());
        assertEquals(33, root.getIntValue("version"));
        assertEquals(1798000000L, root.getLongValue("updated_at"));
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

    private RadioConfig configWith(long mainStart, long marqueeStart, int warmupLead,
            int intervalMin, int intervalMax, List<PlaylistItem> playlist,
            String warmupVideo, String mainVideo, String cooldownVideo) {
        return new RadioConfig("https://pub.example.com", "欢迎来到水产必学班直播间测试",
                marqueeStart, intervalMin, intervalMax, "welcome-flow-33", "欢迎来到直播间测试",
                mainStart, mainStart + 3582L, warmupLead, playlist,
                warmupVideo, mainVideo, cooldownVideo);
    }
}
