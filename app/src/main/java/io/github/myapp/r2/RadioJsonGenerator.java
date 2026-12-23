package io.github.myapp.r2;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RadioJsonGenerator {

    public static final class Result {
        private final String json;
        private final List<String> anomalies;
        private final int nextVersion;
        private final long startTimestamp;
        private final List<PlaylistItem> playlist;
        private final RadioTimeline.Anchor anchor;

        public Result(String json, List<String> anomalies, int nextVersion, long startTimestamp,
                List<PlaylistItem> playlist, RadioTimeline.Anchor anchor) {
            this.json = json;
            this.anomalies = Collections.unmodifiableList(new ArrayList<>(anomalies));
            this.nextVersion = nextVersion;
            this.startTimestamp = startTimestamp;
            this.playlist = Collections.unmodifiableList(new ArrayList<>(playlist));
            this.anchor = anchor;
        }

        public String getJson() { return json; }
        public List<String> getAnomalies() { return anomalies; }
        public int getNextVersion() { return nextVersion; }
        public long getStartTimestamp() { return startTimestamp; }
        public List<PlaylistItem> getPlaylist() { return playlist; }
        public PlaylistItem getCurrentItem() { return anchor.getCurrentItem(); }
        public int getCurrentPositionSec() { return anchor.getCurrentPositionSec(); }
        public int getCurrentRemainingSec() { return anchor.getCurrentRemainingSec(); }
        public PlaylistItem getNextItem() { return anchor.getNextItem(); }
        public boolean requiresForceConfirm() { return anchor.requiresForceConfirm(); }
        public boolean isForceApplied() {
            return anchor.getMode() == RadioTimeline.Mode.FORCE_APPLIED;
        }

        public String getForceConfirmFile() {
            if (!requiresForceConfirm()) return null;
            PlaylistItem current = anchor.getCurrentItem();
            return current == null ? null : current.getKey();
        }

        public RemoteConfigState toRemoteState(String sha) {
            return new RemoteConfigState(nextVersion, startTimestamp, sha, playlist);
        }
    }

    private RadioJsonGenerator() {
    }

    public static Result build(RadioConfig config, RemoteConfigState previous, long nowSec) {
        return build(config, previous, nowSec, null);
    }

    public static Result build(RadioConfig config, RemoteConfigState previous, long nowSec,
            String forceConfirmedFile) {
        validate(config);
        List<PlaylistItem> normalized = normalizePlaylist(config);
        List<String> anomalies = collectAnomalies(normalized);
        int nextVersion = (previous == null ? 0 : previous.getVersion()) + 1;
        List<PlaylistItem> oldPlaylist = previous == null
                ? Collections.<PlaylistItem>emptyList() : previous.getPlaylist();
        long oldStart = previous == null ? 0L : previous.getStartTimestamp();
        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, oldStart, normalized, nowSec, forceConfirmedFile);
        if (anchor.getMode() == RadioTimeline.Mode.FORCE_REQUIRED) {
            return new Result(null, anomalies, nextVersion, 0L, normalized, anchor);
        }
        long startTimestamp = anchor.getStartTimestamp();
        String json = buildJson(config, nextVersion, nowSec, startTimestamp, normalized);
        return new Result(json, anomalies, nextVersion, startTimestamp, normalized, anchor);
    }

    private static List<PlaylistItem> normalizePlaylist(RadioConfig config) {
        List<PlaylistItem> normalized = RadioPlaylistSnapshot.normalize(config.getPlaylist());
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("轮播音频至少勾选一个");
        }
        boolean allNonPositive = true;
        for (PlaylistItem item : normalized) {
            if (item.getDurationSec() > 0) {
                allNonPositive = false;
                break;
            }
        }
        if (allNonPositive) {
            throw new IllegalArgumentException("轮播音频时长必须大于 0");
        }
        return normalized;
    }

    private static List<String> collectAnomalies(List<PlaylistItem> playlist) {
        List<String> anomalies = new ArrayList<>();
        for (PlaylistItem item : playlist) {
            if (item.getDurationSec() <= 0) anomalies.add("duration<=0: " + item.getKey());
        }
        return anomalies;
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

    private static String buildJson(RadioConfig config, int nextVersion, long nowSec,
            long startTimestamp, List<PlaylistItem> playlist) {
        JSONObject root = new JSONObject(true);
        root.put("version", Integer.valueOf(nextVersion));
        root.put("updated_at", Long.valueOf(nowSec));
        root.put("marquee", buildMarquee(config));
        root.put("carousel", buildCarousel(startTimestamp, playlist));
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

    private static JSONObject buildCarousel(long startTimestamp, List<PlaylistItem> playlist) {
        JSONObject carousel = new JSONObject(true);
        carousel.put("start_timestamp", Long.valueOf(startTimestamp));
        JSONArray out = new JSONArray();
        for (PlaylistItem item : playlist) {
            JSONObject o = new JSONObject(true);
            o.put("track", Integer.valueOf(item.getTrack()));
            o.put("file", item.getKey());
            o.put("duration", Integer.valueOf(item.getDurationSec()));
            out.add(o);
        }
        carousel.put("playlist", out);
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
