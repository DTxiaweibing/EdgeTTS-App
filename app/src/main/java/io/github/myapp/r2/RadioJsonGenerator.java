package io.github.myapp.r2;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RadioJsonGenerator {

    public static final class Result {
        private final String json;
        private final List<String> anomalies;
        private final int nextVersion;

        public Result(String json, List<String> anomalies, int nextVersion) {
            this.json = json;
            this.anomalies = Collections.unmodifiableList(new ArrayList<>(anomalies));
            this.nextVersion = nextVersion;
        }

        public String getJson() { return json; }
        public List<String> getAnomalies() { return anomalies; }
        public int getNextVersion() { return nextVersion; }
    }

    private RadioJsonGenerator() {
    }

    public static Result build(RadioConfig config, RemoteConfigState previous, long nowSec) {
        validate(config);
        int nextVersion = (previous == null ? 0 : previous.getVersion()) + 1;
        long startTimestamp = previous == null ? nowSec : previous.getStartTimestamp();
        List<String> anomalies = new ArrayList<>();
        List<PlaylistItem> merged = mergePlaylist(previous, config.getPlaylist(), anomalies);
        String json = buildJson(config, nextVersion, nowSec, startTimestamp, merged);
        return new Result(json, anomalies, nextVersion);
    }

    private static void validate(RadioConfig config) {
        if (config == null) throw new IllegalArgumentException("config is null");
        if (config.getMarqueeStartSec() <= 0) {
            throw new IllegalArgumentException("跑马灯开始时间不能为空");
        }
        if (config.getMarqueeStartSec() > config.getMainStartSec()) {
            throw new IllegalArgumentException("跑马灯开始时间不能晚于正片开始时间");
        }
        if (config.getWarmupLeadSeconds() < 0) {
            throw new IllegalArgumentException("暖场提前秒数不能小于 0");
        }
        if (config.getIntervalMin() < 1) {
            throw new IllegalArgumentException("interval_min must be >= 1");
        }
        if (config.getIntervalMin() > config.getIntervalMax()) {
            throw new IllegalArgumentException("interval_min must be <= interval_max");
        }
        requireText(config.getSessionId(), "节目编号 id 不能为空");
        requireText(config.getSessionTitle(), "节目标题不能为空");
        requireText(config.getMainVideoKey(), "主视频不能为空");
        requireText(config.getWarmupVideoKey(), "暖场视频不能为空");
        requireText(config.getCooldownVideoKey(), "散场视频不能为空");
        if (config.getMainStartSec() <= 0) {
            throw new IllegalArgumentException("正片开始时间不能为空");
        }
        if (config.getMainEndSec() <= config.getMainStartSec()) {
            throw new IllegalArgumentException("正片结束时间必须大于开始时间");
        }
        if (config.getPlaylist().isEmpty()) {
            throw new IllegalArgumentException("轮播音频至少勾选一个");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static List<PlaylistItem> mergePlaylist(RemoteConfigState previous,
            List<PlaylistItem> selected, List<String> anomalies) {
        Map<String, PlaylistItem> byKey = new LinkedHashMap<>();
        if (previous != null) {
            for (PlaylistItem item : previous.getPlaylist()) putIfMissing(byKey, item);
        }
        for (PlaylistItem item : selected) putIfMissing(byKey, item);
        List<PlaylistItem> merged = new ArrayList<>(byKey.values());
        Collections.sort(merged, new Comparator<PlaylistItem>() {
            @Override
            public int compare(PlaylistItem a, PlaylistItem b) {
                if (a.getTrack() != b.getTrack()) return Integer.compare(a.getTrack(), b.getTrack());
                return a.getKey().compareTo(b.getKey());
            }
        });
        for (PlaylistItem item : merged) {
            if (item.getDurationSec() <= 0) anomalies.add("duration<=0: " + item.getKey());
        }
        return merged;
    }

    private static void putIfMissing(Map<String, PlaylistItem> byKey, PlaylistItem item) {
        if (item == null || item.getKey() == null) return;
        if (!byKey.containsKey(item.getKey())) byKey.put(item.getKey(), item);
    }

    private static String buildJson(RadioConfig config, int nextVersion, long nowSec,
            long startTimestamp, List<PlaylistItem> merged) {
        JSONObject root = new JSONObject(true);
        root.put("version", Integer.valueOf(nextVersion));
        root.put("updated_at", Long.valueOf(nowSec));
        root.put("marquee", buildMarquee(config));
        root.put("carousel", buildCarousel(startTimestamp, merged));
        root.put("sessions", buildSessions(config));
        return root.toJSONString();
    }

    private static JSONObject buildMarquee(RadioConfig config) {
        JSONObject marquee = new JSONObject(true);
        marquee.put("text", config.getMarqueeText());
        long lead = config.getMainStartSec() - config.getMarqueeStartSec();
        marquee.put("lead_seconds", Long.valueOf(lead));
        marquee.put("interval_min", Integer.valueOf(config.getIntervalMin()));
        marquee.put("interval_max", Integer.valueOf(config.getIntervalMax()));
        return marquee;
    }

    private static JSONObject buildCarousel(long startTimestamp, List<PlaylistItem> merged) {
        JSONObject carousel = new JSONObject(true);
        carousel.put("start_timestamp", Long.valueOf(startTimestamp));
        JSONArray playlist = new JSONArray();
        for (PlaylistItem item : merged) {
            JSONObject o = new JSONObject(true);
            o.put("track", Integer.valueOf(item.getTrack()));
            o.put("file", item.getKey());
            o.put("duration", Integer.valueOf(item.getDurationSec()));
            playlist.add(o);
        }
        carousel.put("playlist", playlist);
        return carousel;
    }

    private static JSONArray buildSessions(RadioConfig config) {
        JSONObject session = new JSONObject(true);
        session.put("id", config.getSessionId());
        session.put("title", config.getSessionTitle());
        session.put("warmup_start", Long.valueOf(config.getMainStartSec() - config.getWarmupLeadSeconds()));
        session.put("main_start", Long.valueOf(config.getMainStartSec()));
        session.put("main_end", Long.valueOf(config.getMainEndSec()));
        session.put("warmup_video", config.getWarmupVideoKey());
        session.put("main_video", config.getMainVideoKey());
        session.put("cooldown_video", config.getCooldownVideoKey());
        JSONArray sessions = new JSONArray();
        sessions.add(session);
        return sessions;
    }
}
