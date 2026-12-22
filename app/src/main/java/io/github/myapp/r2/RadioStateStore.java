package io.github.myapp.r2;

import android.content.Context;
import android.content.SharedPreferences;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class RadioStateStore {

    private static final String PREFS = "radio_generator";
    private static final String KEY_TOKEN = "github_token";
    private static final String KEY_DOMAIN = "public_domain";
    private static final String KEY_STATE = "remote_state";
    private static final String KEY_FORM_PREFIX = "form.";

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

    /** 一次写入配置页的所有草稿字段（key 不带前缀）。 */
    public void saveForm(Map<String, String> values) {
        SharedPreferences.Editor editor = prefs.edit();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            editor.putString(KEY_FORM_PREFIX + entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
        }
        editor.apply();
    }

    /** 读取草稿字段；没有保存过时返回 defaultValue（可为 null 用于区分“未保存”）。 */
    public String loadFormValue(String key, String defaultValue) {
        return prefs.getString(KEY_FORM_PREFIX + key, defaultValue);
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
