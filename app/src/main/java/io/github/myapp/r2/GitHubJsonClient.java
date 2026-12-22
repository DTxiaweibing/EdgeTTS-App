package io.github.myapp.r2;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class GitHubJsonClient {

    private static final String API = "https://api.github.com";
    private final HttpTransport transport;
    private final String ownerRepo;

    public GitHubJsonClient(HttpTransport transport, String ownerRepo) {
        this.transport = transport;
        this.ownerRepo = ownerRepo == null ? "" : ownerRepo;
    }

    public RemoteConfigState load(String path, String branch, String token, long nowSec) throws Exception {
        String url = API + "/repos/" + ownerRepo + "/contents/" + encodePath(path) + "?ref=" + encodeQuery(branch);
        HttpTransport.Response resp = transport.request("GET", url, headers(token), null);
        if (resp.getCode() == 404) return new RemoteConfigState(0, nowSec, null, new ArrayList<PlaylistItem>());
        if (resp.getCode() < 200 || resp.getCode() >= 300) {
            throw new IllegalStateException("GitHub load failed: HTTP " + resp.getCode());
        }
        return parseState(resp.getBody(), nowSec);
    }

    public String save(String path, String branch, String token, String json, String expectedSha) throws Exception {
        HttpTransport.Response resp = put(path, branch, token, json, expectedSha);
        if (resp.getCode() == 409) {
            RemoteConfigState fresh = load(path, branch, token, 0L);
            resp = put(path, branch, token, json, fresh.getSha());
        }
        if (resp.getCode() < 200 || resp.getCode() >= 300) {
            throw new IllegalStateException("GitHub save failed: HTTP " + resp.getCode());
        }
        return parseSha(resp.getBody());
    }

    private HttpTransport.Response put(String path, String branch, String token, String json, String sha) throws Exception {
        String url = API + "/repos/" + ownerRepo + "/contents/" + encodePath(path);
        JSONObject body = new JSONObject(true);
        body.put("message", "chore: update list.json via EdgeTTS-App generator");
        body.put("content", Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)));
        body.put("branch", branch);
        if (sha != null && !sha.isEmpty()) body.put("sha", sha);
        return transport.request("PUT", url, headers(token), body.toJSONString().getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> headers(String token) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/vnd.github+json");
        h.put("User-Agent", "EdgeTTS-App");
        if (token != null && !token.trim().isEmpty()) h.put("Authorization", "Bearer " + token.trim());
        return h;
    }

    private static RemoteConfigState parseState(String body, long nowSec) {
        JSONObject root = JSON.parseObject(body);
        String sha = root == null ? null : root.getString("sha");
        String content = root == null ? "" : root.getString("content");
        String json = decodeContent(content);
        JSONObject cfg = JSON.parseObject(json);
        if (cfg == null) return new RemoteConfigState(0, nowSec, sha, new ArrayList<PlaylistItem>());
        return new RemoteConfigState(cfg.getIntValue("version"), carouselStart(cfg, nowSec), sha, parsePlaylist(cfg));
    }

    private static long carouselStart(JSONObject cfg, long nowSec) {
        JSONObject carousel = cfg.getJSONObject("carousel");
        if (carousel == null || !carousel.containsKey("start_timestamp")) return nowSec;
        return carousel.getLongValue("start_timestamp");
    }

    private static List<PlaylistItem> parsePlaylist(JSONObject cfg) {
        List<PlaylistItem> items = new ArrayList<>();
        JSONObject carousel = cfg.getJSONObject("carousel");
        JSONArray arr = carousel == null ? null : carousel.getJSONArray("playlist");
        if (arr == null) return items;
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o == null) continue;
            String file = o.getString("file");
            if (file == null || file.isEmpty()) continue;
            items.add(new PlaylistItem(file, o.getIntValue("track"), o.getIntValue("duration")));
        }
        return items;
    }

    private static String decodeContent(String content) {
        if (content == null) return "";
        String cleaned = content.replace("\n", "").replace("\r", "").trim();
        if (cleaned.isEmpty()) return "";
        return new String(Base64.getDecoder().decode(cleaned), StandardCharsets.UTF_8);
    }

    private static String parseSha(String body) {
        JSONObject root = JSON.parseObject(body);
        if (root == null) return null;
        JSONObject content = root.getJSONObject("content");
        if (content != null && content.getString("sha") != null) return content.getString("sha");
        return root.getString("sha");
    }

    private static String encodePath(String path) {
        if (path == null) return "";
        String[] parts = path.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(encodeQuery(parts[i]));
        }
        return sb.toString();
    }

    private static String encodeQuery(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8")
                    .replace("+", "%20").replace("%2F", "/");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }
}
