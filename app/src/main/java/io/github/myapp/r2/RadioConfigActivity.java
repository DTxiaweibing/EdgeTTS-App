package io.github.myapp.r2;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import io.github.myapp.R;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class RadioConfigActivity extends Activity {

    private RadioStateStore store;
    private R2Credentials credentials;
    private RemoteConfigState remoteState;
    private String lastJson;
    private String lastSha;
    private String scannedBucket = "";
    private String mainEndNote = "";
    private String autoSessionId = "";
    private String savedBucket = "";
    private String savedWarmupVideo = "";
    private String savedMainVideo = "";
    private String savedCooldownVideo = "";
    private long resolvedMainEnd = 0L;
    private final List<R2Item> mp3Items = new ArrayList<>();
    private final List<R2Item> mp4Items = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_radio_config);
        store = new RadioStateStore(this);
        bindUi();
        loadSaved();
        ensureCredentials();
    }

    private void bindUi() {
        findViewById(R.id.btnScan).setOnClickListener(v -> scanR2());
        findViewById(R.id.btnPreview).setOnClickListener(v -> generatePreview());
        findViewById(R.id.btnUpload).setOnClickListener(v -> upload());
        findViewById(R.id.btnPickMarquee).setOnClickListener(v -> pickTime((EditText) findViewById(R.id.etMarqueeStart)));
        findViewById(R.id.btnPickMainStart).setOnClickListener(v -> pickTime((EditText) findViewById(R.id.etMainStart)));
        findViewById(R.id.btnPickMainEnd).setOnClickListener(v -> pickTime((EditText) findViewById(R.id.etMainEnd)));
    }

    private void loadSaved() {
        setText(R.id.etGhToken, store.loadToken());
        setText(R.id.etPublicDomain, store.loadPublicDomain());
        RadioForm.restore(this, store);
        savedBucket = RadioForm.savedValue(store, "bucket");
        savedWarmupVideo = RadioForm.savedValue(store, "warmup_video");
        savedMainVideo = RadioForm.savedValue(store, "main_video");
        savedCooldownVideo = RadioForm.savedValue(store, "cooldown_video");
        autoSessionId = RadioForm.savedValue(store, "auto_session_id");
        remoteState = store.loadState();
        if (remoteState != null) {
            lastSha = remoteState.getSha();
            setStatus("已载入本地状态 version=" + remoteState.getVersion());
        } else {
            loadRemoteState();
        }
        autoFillSession();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveLocalInputs();
    }

    private void ensureCredentials() {
        credentials = new R2CredentialStore(this).load();
        if (credentials == null) {
            R2CredentialDialog.show(this, null, creds -> {
                credentials = creds;
                new R2CredentialStore(RadioConfigActivity.this).save(creds);
                setStatus("R2 已连接");
            });
        }
    }

    private void scanR2() {
        if (!requireCredentials()) return;
        final String prefix = text(R.id.etPrefix);
        final String bucket = selectedBucket();
        setStatus("正在扫描 R2...");
        BackgroundExecutor.run(() -> doScan(bucket, prefix), result -> applyScan(result), e -> showError(e));
    }

    private ScanResult doScan(String selected, String prefix) {
        R2Client client = new R2Client(credentials);
        List<String> names = listBucketNames(client);
        String bucket = (selected == null || selected.isEmpty()) ? first(names) : selected;
        List<R2Item> all = new ArrayList<>();
        if (bucket != null && !bucket.isEmpty()) collectBucket(client, bucket, prefix, all);
        return new ScanResult(names, bucket == null ? "" : bucket, all);
    }

    private List<String> listBucketNames(R2Client client) {
        List<String> names = new ArrayList<>();
        for (R2Item bucket : client.listBuckets()) {
            if (bucket.isDisk()) names.add(bucket.getName());
        }
        return names;
    }

    private static String first(List<String> names) { return names.isEmpty() ? "" : names.get(0); }

    private void collectBucket(R2Client client, String bucket, String prefix, List<R2Item> all) {
        String token = "";
        do {
            R2Listing listing = client.listObjects(bucket, prefix, token, false);
            for (R2Item item : listing.getItems()) {
                if (item.isFolder()) continue;
                String key = item.getKey();
                if (key.endsWith(".mp3") || key.endsWith(".mp4")) all.add(item);
            }
            token = listing.hasMore() ? listing.getNextContinuationToken() : "";
        } while (token != null && !token.isEmpty());
    }

    private static final class ScanResult {
        final List<String> buckets;
        final String scannedBucket;
        final List<R2Item> items;
        ScanResult(List<String> buckets, String scannedBucket, List<R2Item> items) {
            this.buckets = buckets; this.scannedBucket = scannedBucket; this.items = items;
        }
    }

    private void applyScan(ScanResult result) {
        scannedBucket = result.scannedBucket;
        mp3Items.clear();
        mp4Items.clear();
        for (R2Item item : result.items) {
            if (item.getKey().endsWith(".mp3")) mp3Items.add(item);
            else if (item.getKey().endsWith(".mp4")) mp4Items.add(item);
        }
        setSpinner(R.id.spBucket, result.buckets);
        String wantedBucket = result.buckets.contains(savedBucket) ? savedBucket : scannedBucket;
        selectSpinnerValue(R.id.spBucket, wantedBucket);
        buildAudioList();
        fillVideoSpinners();
        setStatus("扫描完成 bucket=" + scannedBucket + "，mp3=" + mp3Items.size() + " mp4=" + mp4Items.size());
    }

    private void buildAudioList() {
        LinearLayout list = findViewById(R.id.llAudioList);
        list.removeAllViews();
        Set<String> existing = existingKeys();
        for (R2Item item : mp3Items) {
            CheckBox cb = new CheckBox(this);
            cb.setText(item.getKey() + " (" + item.getSizeBytes() + "B)");
            cb.setTag(item);
            cb.setChecked(existing.contains(item.getKey()));
            cb.setTextSize(14f);
            cb.setTextColor(0xFF222222);
            cb.setButtonTintList(ColorStateList.valueOf(0xFF2563EB));
            cb.setPadding(0, dp(6), 0, dp(6));
            list.addView(cb);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private Set<String> existingKeys() {
        Set<String> keys = new HashSet<>();
        if (remoteState == null) return keys;
        for (PlaylistItem item : remoteState.getPlaylist()) keys.add(item.getKey());
        return keys;
    }

    private void fillVideoSpinners() {
        List<String> names = new ArrayList<>();
        names.add("");
        for (R2Item item : mp4Items) names.add(item.getKey());
        setSpinner(R.id.spWarmupVideo, names);
        setSpinner(R.id.spMainVideo, names);
        setSpinner(R.id.spCooldownVideo, names);
        selectSpinnerValue(R.id.spWarmupVideo, savedWarmupVideo);
        selectSpinnerValue(R.id.spMainVideo, savedMainVideo);
        selectSpinnerValue(R.id.spCooldownVideo, savedCooldownVideo);
    }

    private void setSpinner(int id, List<String> names) {
        Spinner sp = findViewById(id);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_radio_spinner, names);
        adapter.setDropDownViewResource(R.layout.item_radio_spinner_dropdown);
        sp.setAdapter(adapter);
    }

    private void selectSpinnerValue(int id, String value) {
        Spinner sp = findViewById(id);
        ArrayAdapter adapter = (ArrayAdapter) sp.getAdapter();
        if (adapter == null || value == null) return;
        int pos = adapter.getPosition(value);
        if (pos >= 0) sp.setSelection(pos);
    }

    private void autoFillSession() {
        int nextVersion = (remoteState == null ? 0 : remoteState.getVersion()) + 1;
        String autoId = "welcome-flow-" + nextVersion;
        String currentId = text(R.id.etSessionId);
        if (currentId.isEmpty() || currentId.equals(autoSessionId)) {
            setText(R.id.etSessionId, autoId);
            autoSessionId = autoId;
        }
        if (text(R.id.etSessionTitle).isEmpty()) {
            String marquee = text(R.id.etMarqueeText);
            setText(R.id.etSessionTitle, marquee.isEmpty() ? "欢迎来到直播间" : marquee);
        }
    }

    private String resolveSessionId() {
        String current = text(R.id.etSessionId);
        if (current.isEmpty() || current.equals(autoSessionId)) {
            return "welcome-flow-" + ((remoteState == null ? 0 : remoteState.getVersion()) + 1);
        }
        return current;
    }

    private void generatePreview() {
        if (!requireCredentials()) return;
        autoFillSession();
        saveLocalInputs();
        final String token = text(R.id.etGhToken);
        final String bucket = selectedBucket();
        setStatus("正在生成预览...");
        BackgroundExecutor.run(() -> doPreview(token, bucket), result -> showPreview(result), e -> showError(e));
    }

    private RadioJsonGenerator.Result doPreview(String token, String bucket) throws Exception {
        ensureRemoteLoaded(token);
        if (bucket == null || bucket.isEmpty()) throw new IllegalArgumentException("请先扫描并选择桶");
        R2RangeReader range = new R2RangeReader(credentials);
        R2MediaMetaReader reader = new R2MediaMetaReader((key, start, end) -> range.read(bucket, key, start, end));
        List<PlaylistItem> playlist = collectPlaylist(reader);
        long mainEnd = resolveMainEnd(reader);
        RadioConfig cfg = buildConfig(playlist, mainEnd);
        return RadioJsonGenerator.build(cfg, remoteState, System.currentTimeMillis() / 1000L);
    }

    private void ensureRemoteLoaded(String token) throws Exception {
        if (remoteState != null) return;
        remoteState = new GitHubJsonClient(new JdkHttpTransport(), "DTxiaweibing/shrimp-music")
                .load("list.json", "main", token, System.currentTimeMillis() / 1000L);
        lastSha = remoteState.getSha();
    }

    private List<PlaylistItem> collectPlaylist(R2MediaMetaReader reader) {
        List<PlaylistItem> list = new ArrayList<>();
        LinearLayout ll = findViewById(R.id.llAudioList);
        for (int i = 0; i < ll.getChildCount(); i++) {
            View v = ll.getChildAt(i);
            if (!(v instanceof CheckBox)) continue;
            CheckBox cb = (CheckBox) v;
            if (!cb.isChecked()) continue;
            R2Item item = (R2Item) cb.getTag();
            MediaMeta meta = reader.readMp3(item.getKey(), item.getSizeBytes());
            int durationSec = (int) Math.max(0L, meta.getDurationMs() / 1000L);
            list.add(new PlaylistItem(item.getKey(), meta.getTrack(), durationSec));
        }
        return list;
    }

    private long resolveMainEnd(R2MediaMetaReader reader) {
        long mainStart = TimeFields.get(this, R.id.etMainStart);
        CheckBox auto = findViewById(R.id.cbAutoMainEnd);
        if (!auto.isChecked()) {
            mainEndNote = "main_end 为手动填写";
            resolvedMainEnd = TimeFields.get(this, R.id.etMainEnd);
            return resolvedMainEnd;
        }
        String mainVideo = selected(R.id.spMainVideo);
        R2Item item = findMp4(mainVideo);
        if (item == null) throw new IllegalArgumentException("请选择主视频以自动获取时长");
        MediaMeta meta = reader.readMp4(item.getKey(), item.getSizeBytes());
        if (meta.getDurationMs() <= 0) throw new IllegalArgumentException("无法读取主视频时长: " + mainVideo);
        long seconds = meta.getDurationMs() / 1000L;
        mainEndNote = "主视频 " + mainVideo + " 时长 " + formatHms(seconds) + "（" + seconds + " 秒）";
        if (seconds > 6L * 3600L) {
            mainEndNote += "，⚠ 超过 6 小时，请核对是否选错视频或视频未做 faststart";
        }
        resolvedMainEnd = mainStart + seconds;
        return resolvedMainEnd;
    }

    private static String formatHms(long seconds) {
        return (seconds / 3600L) + " 小时 " + ((seconds % 3600L) / 60L) + " 分 " + (seconds % 60L) + " 秒";
    }

    private RadioConfig buildConfig(List<PlaylistItem> playlist, long mainEnd) {
        return new RadioConfig(text(R.id.etPublicDomain), text(R.id.etMarqueeText),
                TimeFields.get(this, R.id.etMarqueeStart), parseInt(text(R.id.etIntervalMin)),
                parseInt(text(R.id.etIntervalMax)), resolveSessionId(), text(R.id.etSessionTitle),
                TimeFields.get(this, R.id.etMainStart), mainEnd, parseInt(text(R.id.etWarmupLead)),
                playlist, selected(R.id.spWarmupVideo), selected(R.id.spMainVideo), selected(R.id.spCooldownVideo));
    }

    private void showPreview(RadioJsonGenerator.Result result) {
        autoFillSession();
        lastJson = result.getJson();
        if (resolvedMainEnd > 0 && ((CheckBox) findViewById(R.id.cbAutoMainEnd)).isChecked()) {
            TimeFields.set(this, R.id.etMainEnd, resolvedMainEnd);
        }
        saveLocalInputs();
        ((TextView) findViewById(R.id.tvPreview)).setText(result.getJson());
        StringBuilder sb = new StringBuilder();
        sb.append("预览已生成 version=").append(result.getNextVersion());
        if (!mainEndNote.isEmpty()) sb.append("\n").append(mainEndNote);
        if (!result.getAnomalies().isEmpty()) sb.append("\n异常: ").append(result.getAnomalies());
        setStatus(sb.toString());
    }

    private void upload() {
        if (lastJson == null || lastJson.isEmpty()) {
            Toast.makeText(this, "请先生成预览", Toast.LENGTH_SHORT).show();
            return;
        }
        saveLocalInputs();
        final String token = text(R.id.etGhToken);
        final String sha = lastSha;
        final String json = lastJson;
        setStatus("正在上传...");
        BackgroundExecutor.run(() -> doUpload(token, sha, json), newSha -> onUploaded(newSha), e -> showError(e));
    }

    private String doUpload(String token, String sha, String json) throws Exception {
        GitHubJsonClient client = new GitHubJsonClient(new JdkHttpTransport(), "DTxiaweibing/shrimp-music");
        return client.save("list.json", "main", token, json, sha);
    }

    private void onUploaded(String newSha) {
        RemoteConfigState saved = stateFromLastJson(newSha);
        remoteState = saved;
        lastSha = newSha;
        store.saveState(saved);
        showUploadSuccess(newSha);
        Toast.makeText(this, "上传成功", Toast.LENGTH_SHORT).show();
    }

    private void showUploadSuccess(String sha) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("上传成功\n");
        int start = sb.length();
        sb.append("sha ").append(sha);
        sb.setSpan(new ForegroundColorSpan(0xFF10B981), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new TypefaceSpan("monospace"), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView status = findViewById(R.id.tvStatus);
        status.setTextColor(0xFF374151);
        status.setTypeface(Typeface.DEFAULT);
        status.setText(sb);
    }

    private RemoteConfigState stateFromLastJson(String newSha) {
        try {
            com.alibaba.fastjson.JSONObject root = com.alibaba.fastjson.JSON.parseObject(lastJson);
            int version = root.getIntValue("version");
            long startTs = root.getJSONObject("carousel").getLongValue("start_timestamp");
            return new RemoteConfigState(version, startTs, newSha, extractPlaylistFromLastJson());
        } catch (Exception e) {
            RemoteConfigState cur = ensureRemoteState();
            return new RemoteConfigState(cur.getVersion(), cur.getStartTimestamp(), newSha, cur.getPlaylist());
        }
    }

    private List<PlaylistItem> extractPlaylistFromLastJson() {
        try {
            com.alibaba.fastjson.JSONObject root = com.alibaba.fastjson.JSON.parseObject(lastJson);
            com.alibaba.fastjson.JSONArray arr = root.getJSONObject("carousel").getJSONArray("playlist");
            List<PlaylistItem> items = new ArrayList<>();
            for (int i = 0; i < arr.size(); i++) {
                com.alibaba.fastjson.JSONObject o = arr.getJSONObject(i);
                items.add(new PlaylistItem(o.getString("file"), o.getIntValue("track"), o.getIntValue("duration")));
            }
            return items;
        } catch (Exception e) {
            return remoteState == null ? new ArrayList<PlaylistItem>() : remoteState.getPlaylist();
        }
    }

    private void loadRemoteState() {
        final String token = text(R.id.etGhToken);
        BackgroundExecutor.run(() -> new GitHubJsonClient(new JdkHttpTransport(), "DTxiaweibing/shrimp-music")
                        .load("list.json", "main", token, System.currentTimeMillis() / 1000L),
                state -> {
                    remoteState = state;
                    lastSha = state.getSha();
                    autoFillSession();
                    setStatus("远端已加载 version=" + state.getVersion());
                },
                e -> setStatus("未加载远端: " + safeMsg(e)));
    }

    private RemoteConfigState ensureRemoteState() {
        if (remoteState != null) return remoteState;
        return new RemoteConfigState(0, System.currentTimeMillis() / 1000L, null, new ArrayList<PlaylistItem>());
    }

    private void pickTime(EditText target) {
        final Calendar c = Calendar.getInstance();
        new DatePickerDialog(this, (DatePicker view, int y, int m, int d) -> {
            c.set(Calendar.YEAR, y); c.set(Calendar.MONTH, m); c.set(Calendar.DAY_OF_MONTH, d);
            new TimePickerDialog(this, (TimePicker tp, int h, int min) -> {
                c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, min); c.set(Calendar.SECOND, 0);
                TimeFields.set(this, target.getId(), c.getTimeInMillis() / 1000L);
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void saveLocalInputs() {
        store.saveToken(text(R.id.etGhToken));
        store.savePublicDomain(text(R.id.etPublicDomain));
        RadioForm.save(this, store, autoSessionId, selectedBucket());
    }

    private boolean requireCredentials() {
        if (credentials != null) return true;
        Toast.makeText(this, "请先配置 R2 凭证", Toast.LENGTH_SHORT).show();
        ensureCredentials();
        return false;
    }

    private R2Item findMp4(String key) {
        for (R2Item item : mp4Items) if (item.getKey().equals(key)) return item;
        return null;
    }

    private String selectedBucket() {
        Spinner sp = findViewById(R.id.spBucket);
        Object v = sp.getSelectedItem();
        String s = v == null ? "" : String.valueOf(v);
        if (!s.isEmpty()) return s;
        return savedBucket.isEmpty() ? scannedBucket : savedBucket;
    }

    private String selected(int spinnerId) {
        Spinner sp = findViewById(spinnerId);
        Object v = sp.getSelectedItem();
        return v == null ? "" : String.valueOf(v);
    }

    private String text(int id) {
        View v = findViewById(id);
        if (v instanceof EditText) return ((EditText) v).getText().toString().trim();
        return "";
    }

    private void setText(int id, String value) {
        View v = findViewById(id);
        if (v instanceof EditText) ((EditText) v).setText(value == null ? "" : value);
    }

    private void setStatus(String msg) {
        TextView tv = findViewById(R.id.tvStatus);
        tv.setTextColor(0xFF374151);
        tv.setTypeface(Typeface.DEFAULT);
        tv.setText(msg == null ? "" : msg);
    }
    private void showError(Exception e) { setStatus("失败: " + safeMsg(e)); }
    private static String safeMsg(Exception e) { return e == null || e.getMessage() == null ? "未知错误" : e.getMessage(); }
    private static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }
}
