package io.github.myapp.r2;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import io.github.myapp.R;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

public final class RadioConfigActivity extends Activity {

    private static final String OWNER_REPO = "DTxiaweibing/shrimp-music";
    private static final String LIST_PATH = "list.json";
    private static final String BRANCH = "main";

    private RadioStateStore store;
    private R2Credentials credentials;
    private RemoteConfigState remoteState;
    private String lastSha;
    private String scannedBucket = "";
    private String autoSessionId = "";
    private String savedBucket = "";
    private String savedWarmupVideo = "";
    private String savedMainVideo = "";
    private String savedCooldownVideo = "";
    private final List<R2Item> mp3Items = new ArrayList<>();
    private final List<R2Item> mp4Items = new ArrayList<>();
    private RadioAudioList audioList;
    private Handler tickerHandler;
    private boolean selectionInitialized;
    private int stateSeq;
    private String pendingForceFile;

    private final Runnable tickerTask = new Runnable() {
        @Override
        public void run() {
            tickPlayback();
            if (tickerHandler != null) tickerHandler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_radio_config);
        tickerHandler = new Handler(Looper.getMainLooper());
        audioList = new RadioAudioList(this, findViewById(R.id.llAudioList), this::onSelectionChanged);
        store = new RadioStateStore(this);
        bindUi();
        loadSaved();
        ensureCredentials();
    }

    @Override
    protected void onResume() {
        super.onResume();
        audioList.setFilterPrefix(text(R.id.etPrefix));
        startTicker();
        refreshRemoteOnForeground();
    }

    @Override
    protected void onPause() {
        stopTicker();
        super.onPause();
        saveLocalInputs();
    }

    @Override
    protected void onDestroy() {
        stopTicker();
        tickerHandler = null;
        super.onDestroy();
    }

    private void bindUi() {
        findViewById(R.id.btnScan).setOnClickListener(v -> scanR2());
        findViewById(R.id.btnPreview).setOnClickListener(v -> generatePreview());
        findViewById(R.id.btnUpload).setOnClickListener(v -> upload());
        findViewById(R.id.btnPickMarquee).setOnClickListener(v -> pickTime((EditText) findViewById(R.id.etMarqueeStart)));
        findViewById(R.id.btnPickMainStart).setOnClickListener(v -> pickTime((EditText) findViewById(R.id.etMainStart)));
        findViewById(R.id.btnPickMainEnd).setOnClickListener(v -> pickTime((EditText) findViewById(R.id.etMainEnd)));
        ((EditText) findViewById(R.id.etPrefix)).addTextChangedListener(audioList.prefixWatcher());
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
            audioList.setPublished(remoteState, true);
            selectionInitialized = true;
            setStatus("已载入本地状态 version=" + remoteState.getVersion());
        }
        autoFillSession();
        audioList.setFilterPrefix(text(R.id.etPrefix));
    }

    private void onSelectionChanged() {
        setStatus("已选 " + audioList.getSelectedKeys().size() + " 首");
    }

    private void startTicker() {
        if (tickerHandler == null) return;
        tickerHandler.removeCallbacks(tickerTask);
        tickerHandler.post(tickerTask);
    }

    private void stopTicker() {
        if (tickerHandler != null) tickerHandler.removeCallbacks(tickerTask);
    }

    private void tickPlayback() {
        if (audioList == null) return;
        if (remoteState == null) {
            audioList.setPlayback(null);
            return;
        }
        audioList.setPlayback(RadioTimeline.locate(
                remoteState.getPlaylist(), remoteState.getStartTimestamp(), nowSec()));
    }

    private void refreshRemoteOnForeground() {
        final String token = text(R.id.etGhToken);
        final int seq = ++stateSeq;
        BackgroundExecutor.run(
                () -> new GitHubJsonClient(new JdkHttpTransport(), OWNER_REPO)
                        .load(LIST_PATH, BRANCH, token, nowSec()),
                state -> onForegroundState(seq, state),
                e -> {
                    if (seq == stateSeq) setStatus("未加载远端: " + safeMsg(e));
                });
    }

    private void onForegroundState(int seq, RemoteConfigState state) {
        if (seq != stateSeq) return;
        remoteState = state;
        lastSha = state.getSha();
        audioList.setPublished(state, !selectionInitialized);
        selectionInitialized = true;
        autoFillSession();
        tickPlayback();
        setStatus("远端已加载 version=" + state.getVersion());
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
        final String bucket = selectedBucket();
        setStatus("正在扫描 R2...");
        BackgroundExecutor.run(
                () -> RadioBucketScanner.scan(new R2Client(credentials), bucket),
                this::applyScan, this::showError);
    }

    private void applyScan(RadioBucketScanner.ScanResult result) {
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
        audioList.setBucketItems(mp3Items);
        audioList.setFilterPrefix(text(R.id.etPrefix));
        fillVideoSpinners();
        tickPlayback();
        setStatus("扫描完成 bucket=" + scannedBucket + "，mp3=" + mp3Items.size() + " mp4=" + mp4Items.size());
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
        final RadioUploadPreparer.Request request = captureRequest();
        final String bucket = selectedBucket();
        if (bucket.isEmpty()) {
            showError(new IllegalArgumentException("请先扫描并选择桶"));
            return;
        }
        final String token = text(R.id.etGhToken);
        final R2Credentials creds = credentials;
        setStatus("正在生成预览...");
        BackgroundExecutor.run(() -> doPrepare(request, bucket, token, null, creds),
                this::showPreview, this::showError);
    }

    private RadioUploadPreparer.Request captureRequest() {
        autoFillSession();
        saveLocalInputs();
        long mainEnd = TimeFields.get(this, R.id.etMainEnd);
        RadioConfig base = buildConfig(Collections.emptyList(), mainEnd);
        boolean auto = ((CheckBox) findViewById(R.id.cbAutoMainEnd)).isChecked();
        return new RadioUploadPreparer.Request(base, auto, new HashSet<>(audioList.getSelectedKeys()));
    }

    private RadioUploadPreparer.Result doPrepare(RadioUploadPreparer.Request request, String bucket,
            String token, String forceFile, R2Credentials creds) throws Exception {
        RadioUploadPreparer.RemoteSource remote = () -> new GitHubJsonClient(new JdkHttpTransport(), OWNER_REPO)
                .load(LIST_PATH, BRANCH, token, nowSec());
        RadioUploadPreparer.BucketSource bucketSource = () -> RadioBucketScanner.listMedia(new R2Client(creds), bucket);
        R2RangeReader range = new R2RangeReader(creds);
        MediaSource media = new R2MediaMetaReader((key, start, end) -> range.read(bucket, key, start, end));
        long uploadTime = nowSec();
        return RadioUploadPreparer.prepare(remote, bucketSource, request, media, uploadTime, forceFile);
    }

    private void showPreview(RadioUploadPreparer.Result prepared) {
        RadioJsonGenerator.Result generated = prepared.getGenerated();
        if (((CheckBox) findViewById(R.id.cbAutoMainEnd)).isChecked()) {
            long resolved = prepared.getConfig().getMainEndSec();
            if (resolved > 0) TimeFields.set(this, R.id.etMainEnd, resolved);
        }
        saveLocalInputs();
        String json = generated.getJson();
        ((TextView) findViewById(R.id.tvPreview)).setText(json == null ? "" : json);
        setStatus(RadioUploadText.previewStatus(prepared));
    }

    private void upload() {
        if (!requireCredentials()) return;
        final RadioUploadPreparer.Request request = captureRequest();
        final String bucket = selectedBucket();
        if (bucket.isEmpty()) {
            showError(new IllegalArgumentException("请先扫描并选择桶"));
            return;
        }
        final String token = text(R.id.etGhToken);
        final R2Credentials creds = credentials;
        final String forceFile = pendingForceFile;
        setStatus("正在上传准备...");
        BackgroundExecutor.run(() -> doPrepare(request, bucket, token, forceFile, creds),
                prepared -> handlePreparedUpload(prepared, token), this::onUploadError);
    }

    private void handlePreparedUpload(RadioUploadPreparer.Result prepared, String token) {
        RadioJsonGenerator.Result generated = prepared.getGenerated();
        if (generated.requiresForceConfirm()) {
            showForceConfirmDialog(generated);
            return;
        }
        savePrepared(prepared, token);
    }

    private void showForceConfirmDialog(RadioJsonGenerator.Result generated) {
        new AlertDialog.Builder(this)
                .setTitle("强制切歌确认")
                .setMessage(RadioUploadText.forceConfirmMessage(generated))
                .setNegativeButton("取消", (d, which) -> {
                    pendingForceFile = null;
                    setStatus("已取消上传");
                })
                .setPositiveButton("确认强制切歌", (d, which) -> {
                    pendingForceFile = generated.getForceConfirmFile();
                    upload();
                })
                .setOnCancelListener(d -> pendingForceFile = null)
                .show();
    }

    private void savePrepared(RadioUploadPreparer.Result prepared, String token) {
        String json = prepared.getGenerated().getJson();
        if (json == null) {
            onUploadError(new IllegalStateException("无法生成可上传的 JSON"));
            return;
        }
        String sha = prepared.getRemote() == null ? null : prepared.getRemote().getSha();
        setStatus("正在上传...");
        BackgroundExecutor.run(
                () -> new GitHubJsonClient(new JdkHttpTransport(), OWNER_REPO)
                        .save(LIST_PATH, BRANCH, token, json, sha),
                newSha -> onUploaded(prepared, newSha), this::onUploadError);
    }

    private void onUploaded(RadioUploadPreparer.Result prepared, String newSha) {
        stateSeq++;
        RemoteConfigState saved = prepared.getGenerated().toRemoteState(newSha);
        remoteState = saved;
        lastSha = newSha;
        store.saveState(saved);
        if (((CheckBox) findViewById(R.id.cbAutoMainEnd)).isChecked()) {
            long resolved = prepared.getConfig().getMainEndSec();
            if (resolved > 0) TimeFields.set(this, R.id.etMainEnd, resolved);
        }
        saveLocalInputs();
        audioList.setPublished(saved, false);
        pendingForceFile = null;
        tickPlayback();
        showUploadSuccess(newSha);
        Toast.makeText(this, "上传成功", Toast.LENGTH_SHORT).show();
    }

    private void onUploadError(Exception e) {
        pendingForceFile = null;
        showError(e);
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

    private RadioConfig buildConfig(List<PlaylistItem> playlist, long mainEnd) {
        return new RadioConfig(text(R.id.etPublicDomain), text(R.id.etMarqueeText),
                TimeFields.get(this, R.id.etMarqueeStart), parseInt(text(R.id.etIntervalMin)),
                parseInt(text(R.id.etIntervalMax)), resolveSessionId(), text(R.id.etSessionTitle),
                TimeFields.get(this, R.id.etMainStart), mainEnd, parseInt(text(R.id.etWarmupLead)),
                playlist, selected(R.id.spWarmupVideo), selected(R.id.spMainVideo), selected(R.id.spCooldownVideo));
    }

    private void pickTime(EditText target) {
        final Calendar c = Calendar.getInstance();
        new DatePickerDialog(this, (DatePicker view, int y, int m, int d) -> {
            c.set(Calendar.YEAR, y);
            c.set(Calendar.MONTH, m);
            c.set(Calendar.DAY_OF_MONTH, d);
            new TimePickerDialog(this, (TimePicker tp, int h, int min) -> {
                c.set(Calendar.HOUR_OF_DAY, h);
                c.set(Calendar.MINUTE, min);
                c.set(Calendar.SECOND, 0);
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

    private void showError(Exception e) {
        setStatus("失败: " + safeMsg(e));
    }

    private static String safeMsg(Exception e) {
        return e == null || e.getMessage() == null ? "未知错误" : e.getMessage();
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static long nowSec() {
        return System.currentTimeMillis() / 1000L;
    }
}
