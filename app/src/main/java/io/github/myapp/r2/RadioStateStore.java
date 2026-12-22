package io.github.myapp.r2;

import android.content.Context;
import android.content.SharedPreferences;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class RadioStateStore {

    private static final String PREFS = "radio_generator";
    private static final String KEY_TOKEN = "github_token";
    private static final String KEY_DOMAIN = "public_domain";
    private static final String KEY_STATE = "remote_state";

    private final SharedPreferences prefs;

    public RadioStateStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String loadToken() {
        return prefs.getString(KEY_TOKEN, "");
    }

    public void saveToken(String token) {
        prefs.edit().putString(KEY_TOKEN, token == null ? "" : token).apply();
    }

    public String loadPublicDomain() {
        return prefs.getString(KEY_DOMAIN, "");
    }

    public void savePublicDomain(String domain) {
        prefs.edit().putString(KEY_DOMAIN, domain == null ? "" : domain).apply();
    }

    public RemoteConfigState loadState() {
        String raw = prefs.getString(KEY_STATE, "");
        if (raw == null || raw.isEmpty()) return null;
        JSONObject o = JSON.parseObject(raw);
        if (o == null) return null;
        return new RemoteConfigState(o.getIntValue("version"), o.getLongValue("start_timestamp"),
                o.getString("sha"), parsePlaylist(o.getJSONArray("playlist")));
    }

    public void saveState(RemoteConfigState state) {
        if (state == null) return;
        JSONObject o = new JSONObject(true);
        o.put("version", Integer.valueOf(state.getVersion()));
        o.put("start_timestamp", Long.valueOf(state.getStartTimestamp()));
        o.put("sha", state.getSha());
        o.put("playlist", toArray(state.getPlaylist()));
        prefs.edit().putString(KEY_STATE, o.toJSONString()).apply();
    }

    private static List<PlaylistItem> parsePlaylist(JSONArray arr) {
        List<PlaylistItem> items = new ArrayList<>();
        if (arr == null) return items;
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o == null) continue;
            items.add(new PlaylistItem(o.getString("key"), o.getIntValue("track"), o.getIntValue("duration")));
        }
        return items;
    }

    private static JSONArray toArray(List<PlaylistItem> items) {
        JSONArray arr = new JSONArray();
        if (items == null) return arr;
        for (PlaylistItem item : items) {
            JSONObject o = new JSONObject(true);
            o.put("key", item.getKey());
            o.put("track", Integer.valueOf(item.getTrack()));
            o.put("duration", Integer.valueOf(item.getDurationSec()));
            arr.add(o);
        }
        return arr;
    }
}
