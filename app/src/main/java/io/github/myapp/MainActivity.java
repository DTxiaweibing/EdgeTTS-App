package io.github.myapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextWatcher;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.MediaStore;

/**
 * Edge TTS 朗读客户端 —— 完整版。
 *
 * 功能清单：
 *   ✓ 15 个常用 Edge 音色（硬编码下拉选择）
 *   ✓ 语速调节（±50%）
 *   ✓ 导入 txt 文件到输入框
 *   ✓ 试听当前音色一句
 *   ✓ 长文本自动分段合成（500 字/段）
 *   ✓ 顺序自动播放
 *   ✓ 停止合成/停止播放
 *   ✓ 重新播放上次结果
 *   ✓ 保存全部片段为单个完整 mp3（SAF 文件选择器）
 *   ✓ 运行日志（可复制/分享）
 *
 * 线程模型：
 *   - 网络 / 文件 IO → 子线程
 *   - UI 更新 → runOnUiThread
 */
public class MainActivity extends Activity {

    // ======================= 硬编码音色（24 个常用） =======================
    private static final String[] VOICE_SHORTNAMES = {
		"zh-CN-XiaoxiaoNeural",
		"zh-CN-XiaoyiNeural",
		"zh-CN-liaoning-XiaobeiNeural",
		"zh-CN-shaanxi-XiaoniNeural",
		"zh-CN-YunxiNeural",
		"zh-CN-YunjianNeural",
		"zh-CN-YunxiaNeural",
		"zh-CN-YunyangNeural",
		"zh-TW-HsiaoChenNeural",
		"zh-TW-HsiaoYuNeural",
		"zh-TW-YunJheNeural",
		"zh-HK-HiuMaanNeural",
		"zh-HK-HiuGaaiNeural",
		"zh-HK-WanLungNeural",
		"en-US-AriaNeural",
		"en-US-AvaMultilingualNeural",
		"en-US-JennyNeural",
		"en-US-GuyNeural",
		"en-GB-SoniaNeural",
		"en-AU-NatashaNeural",
		"en-CA-ClaraNeural",
		"ja-JP-NanamiNeural",
		"ko-KR-SunHiNeural",
		"ko-KR-InJoonNeural",
		"fr-FR-DeniseNeural",
		"de-DE-KatjaNeural",
		"es-ES-ElviraNeural",
		"es-US-PalomaNeural",
		"ru-RU-SvetlanaNeural",
    };;;
    private static final String[] VOICE_LABELS = {
		"晓晓 · 大陆女声 ★（温柔）",
		"晓伊 · 大陆女声（甜美）",
		"晓北 · 东北女声（幽默）",
		"晓妮 · 陕西女声（明亮）",
		"云希 · 大陆男声 ★（清朗）",
		"云健 · 大陆男声（稳重）",
		"云夏 · 大陆男声（热情）",
		"云扬 · 大陆男声（阳光）",
		"晓辰 · 台湾女声（友好）",
		"晓雨 · 台湾女声（友好）",
		"云哲 · 台湾男声（友好）",
		"曉曼 · 粤语女声（友好）",
		"曉佳 · 粤语女声（友好）",
		"雲龍 · 粤语男声（友好）",
		"Aria · 英语女声",
		"Ava · 英语女声（多语言）",
		"Jenny · 英语女声",
		"Guy · 英语男声",
		"Sonia · 英音女声",
		"Natasha · 澳音女声",
		"Clara · 加音女声",
		"七海 · 日语女声",
		"善熙 · 韩语女声",
		"仁俊 · 韩语男声",
		"Denise · 法语女声",
		"Katja · 德语女声",
		"Elvira · 西语女声",
		"Paloma · 西语女声(美)",
		"Svetlana · 俄语女声",
    };;;

    private static final int REQUEST_OPEN_DOCUMENT  = 1002;
    private static final int REQUEST_STORAGE_PERM  = 2001;

    private static final int MAX_CHUNK_SIZE = 500;

    // ======================= 数据 =======================
    static class Chunk {
        File audioFile;
        String text;
        int startOffset;  // 在 etInput 完整文本里的起始字符位置
        /** WordBoundary 列表：每个 [startMs, endMs]，毫秒单位，段内绝对时间 */
        List<long[]> wordBoundaries = new ArrayList<long[]>();
        /** 与 wordBoundaries 一一对应的词文本 */
        List<String> wordTexts = new ArrayList<String>();
        Chunk(File a, String t, int offset) { audioFile = a; text = t; startOffset = offset; }
    }

    /** 当前"停止"的原因 —— 用来区分停止合成/停止朗读/停止试听 */
    enum StopReason { NONE, SYNTHESIZING, PLAYING, PREVIEW }

    private final List<Chunk> chunks = new ArrayList<Chunk>();
    /** 合成失败的段号（1-based），完成后提示用户。 */
    private final List<Integer> failedSegments = new ArrayList<Integer>();
    private int currentPlayIndex = 0;
    private MediaPlayer mediaPlayer;
    /** 合并后的完整 mp3（合成完立刻生成，供播放/下载共用）。 */
    private File mergedAudioFile;
    /** 合并播放模式下的全局 WordBoundary：[startMs, endMs, charOffsetInFullText]，ms 是合并后绝对时间。 */
    private final List<long[]> mergedWordBoundaries = new ArrayList<long[]>();
    /** 合并后完整音频的总时长（毫秒），合成完时根据各段 MP3 长度估算。 */
    private int mergedTotalDurationMs = 0;
    private boolean userStopped = false;
    private volatile Thread workerThread;

    // ======================= 朗读光标跟随 =======================
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    /** true = 试听模式：只更新进度条，不碰 chunks / 不动光标。 */
    private volatile boolean previewMode = false;
    private final Runnable cursorUpdateRunnable = new Runnable() {
        @Override public void run() {
            if (mediaPlayer == null) return;
            int dur, pos;
            try {
                if (!mediaPlayer.isPlaying()) return;
                dur = mediaPlayer.getDuration();
                if (dur <= 0) { uiHandler.postDelayed(this, 120); return; }
                pos = mediaPlayer.getCurrentPosition();
            } catch (Throwable t) {
                return;  // MediaPlayer 已 release，安全退出
            }

            // 试听模式：只更新进度条，不访问 chunks
            if (previewMode) {
                updateProgressForCurrent();
                uiHandler.postDelayed(this, 120);
                return;
            }

            // 合并播放模式：用 WordBoundary 精确定位 → 滚动 + 高亮
            if (mergedAudioFile != null && mergedAudioFile.exists()) {
                try {
                    // 1. 用当前播放时间找对应的词，拿到精确字符位置
                    int charPos = findCharPosByTime(pos);
                    // 兜底：找不到就用时间比例
                    if (charPos < 0 && dur > 0) {
                        charPos = (int) (etInput.getText().length() * ((float) pos / dur));
                    }
                    android.text.Layout layout = etInput.getLayout();
                    if (layout != null && charPos >= 0) {
                        // 2. 滚动：把当前词所在行滚到视口约 1/3 处
                        int line = layout.getLineForOffset(charPos);
                        int lineTop = layout.getLineTop(line);
                        int viewHeight = etInput.getHeight();
                        int targetScrollY = Math.max(0, lineTop - viewHeight / 3);
                        etInput.scrollTo(0, targetScrollY);
                        // 3. 高亮当前句
                        highlightSentenceAt(charPos);
                    }
                } catch (Throwable ignored) {}
                updateProgressForCurrent();
                uiHandler.postDelayed(this, 120);
                return;
            }

            // fallback：逐段播放模式（老逻辑）
            if (chunks.isEmpty() || currentPlayIndex < 0 || currentPlayIndex >= chunks.size()) {
                updateProgressForCurrent();
                uiHandler.postDelayed(this, 120);
                return;
            }

            Chunk c = chunks.get(currentPlayIndex);
            int absPos;
            if (c.wordBoundaries != null && !c.wordBoundaries.isEmpty()) {
                // 精确模式：用 WordBoundary 时间戳找当前词
                int wbIdx = 0;
                for (int i = 0; i < c.wordBoundaries.size(); i++) {
                    if (pos >= c.wordBoundaries.get(i)[0] && pos <= c.wordBoundaries.get(i)[1]) {
                        wbIdx = i;
                        break;
                    }
                    if (pos < c.wordBoundaries.get(i)[0]) {
                        wbIdx = i > 0 ? i - 1 : 0;
                        break;
                    }
                    wbIdx = i;
                }
                // 把词序号映射到字符位置：按 WordBoundary 均分 text
                float ratio = (float) wbIdx / c.wordBoundaries.size();
                absPos = c.startOffset + (int) (c.text.length() * ratio);
            } else {
                // fallback：百分比估算
                float ratio = Math.min(1f, (float) pos / dur);
                absPos = c.startOffset + (int) (c.text.length() * ratio);
            }
            try {
                etInput.setSelection(Math.min(absPos, etInput.getText().length()));
            } catch (Throwable ignored) {}
            updateProgressForCurrent();
            uiHandler.postDelayed(this, 120);
        }
    };

    /** 上次高亮的句子起止位置，避免每帧重复设置 span。 */
    private int lastHighlightStart = -1;
    private int lastHighlightEnd = -1;

    /**
     * 用播放时间在全局 WordBoundary 里二分查找，返回当前词在全文的精确字符位置。
     * 返回 -1 表示没找到（例如还没有 WordBoundary）。
     */
    private int findCharPosByTime(int posMs) {
        int n = mergedWordBoundaries.size();
        if (n == 0) return -1;
        // 二分找最后一个 startMs <= posMs 的词
        int lo = 0, hi = n - 1, ans = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (mergedWordBoundaries.get(mid)[0] <= posMs) { ans = mid; lo = mid + 1; }
            else hi = mid - 1;
        }
        return (int) mergedWordBoundaries.get(ans)[2];
    }

    /**
     * 高亮 charPos 所在的那一句（按句末标点/换行切分）。
     * 纯 BackgroundColorSpan 绘制，不调 setSelection，不会触发 EditText 自动滚动。
     */
    private void highlightSentenceAt(int charPos) {
        try {
            CharSequence text = etInput.getText();
            int len = text.length();
            if (len == 0 || charPos < 0) return;
            int cur = Math.min(len - 1, charPos);

            // 向前找句子开头
            int start = cur;
            while (start > 0) {
                char c = text.charAt(start - 1);
                if (isSentenceEnd(c)) break;
                start--;
            }
            // 向后找句子结尾
            int end = cur;
            while (end < len) {
                char c = text.charAt(end);
                end++;
                if (isSentenceEnd(c)) break;
            }
            if (end - start > 150) return; // 超长句不高亮
            if (start == lastHighlightStart && end == lastHighlightEnd) return;

            lastHighlightStart = start;
            lastHighlightEnd = end;

            android.text.Spannable sp = (android.text.Spannable) etInput.getText();
            android.text.style.BackgroundColorSpan[] old = sp.getSpans(0, sp.length(),
                android.text.style.BackgroundColorSpan.class);
            for (android.text.style.BackgroundColorSpan s : old) sp.removeSpan(s);
            sp.setSpan(new android.text.style.BackgroundColorSpan(0x33FFB300),
                start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } catch (Throwable ignored) {}
    }

    /** 判断是否句末字符。 */
    private boolean isSentenceEnd(char c) {
        return c == '。' || c == '！' || c == '？' || c == '\n'
            || c == '；' || c == '.' || c == '!' || c == '?'
            || c == ';' || c == '…' || c == '”' || c == '」';
    }

    private void startCursorFollow() { uiHandler.removeCallbacks(cursorUpdateRunnable); uiHandler.post(cursorUpdateRunnable); }
    private void stopCursorFollow() {
        uiHandler.removeCallbacks(cursorUpdateRunnable);
        clearHighlight();
    }

    /** 清掉文本里的高亮 span。 */
    private void clearHighlight() {
        try {
            if (!(etInput.getText() instanceof android.text.Spannable)) return;
            android.text.Spannable sp = (android.text.Spannable) etInput.getText();
            android.text.style.BackgroundColorSpan[] old = sp.getSpans(0, sp.length(),
                android.text.style.BackgroundColorSpan.class);
            for (android.text.style.BackgroundColorSpan s : old) sp.removeSpan(s);
            lastHighlightStart = -1;
            lastHighlightEnd = -1;
        } catch (Throwable ignored) {}
    }

    // ======================= 进度条 + 计时 =======================
    /** 当前总音频时长（所有 chunk 之和），毫秒。 */
    private int totalPlayDurationMs = 0;
    /** 当前 chunk 之前的累计时长，毫秒。 */
    private int prevChunksDurationMs = 0;
    /** 已播完的累计时长，毫秒（跨 chunk 累加）。 */
    private int prevPlayedMs = 0;

    private void startProgress(int durationMs, int prevMs) {
        prevChunksDurationMs = prevMs;
        totalPlayDurationMs = prevMs + durationMs;
        runOnUiThread(new Runnable() {
				@Override public void run() {
					progressBar.setVisibility(View.VISIBLE);
					tvTime.setVisibility(View.VISIBLE);
					progressBar.setProgress(0);
					tvTime.setText("0:00 / " + formatTime(Math.max(0, totalPlayDurationMs)));
				}
			});
    }

    private void hideProgress() {
        runOnUiThread(new Runnable() {
				@Override public void run() {
					progressBar.setVisibility(View.GONE);
					tvTime.setVisibility(View.GONE);
					progressBar.setProgress(0);
				}
			});
    }

    /** 从 cursorUpdateRunnable 里调，按当前 chunk 偏移算总进度。 */
    private void updateProgressForCurrent() {
        if (mediaPlayer == null) return;
        try {
            int dur = mediaPlayer.getDuration();
            int pos = mediaPlayer.getCurrentPosition();
            if (dur <= 0) return;
            final int doneMs = prevChunksDurationMs + pos;
            final int totalMs = Math.max(1, totalPlayDurationMs);
            uiHandler.post(new Runnable() {
					@Override public void run() {
						int p = (int) (1000L * doneMs / totalMs);
						if (p < 0) p = 0; if (p > 1000) p = 1000;
						progressBar.setProgress(p);
						tvTime.setText(formatTime(doneMs) + " / " + formatTime(totalMs));
					}
				});
        } catch (Throwable ignored) {}
    }

    /** 把失败段号拼成 "3,7,12" 这样的字符串，最多列 10 个。 */
    private String buildFailedList() {
        StringBuilder sb = new StringBuilder();
        int n = Math.min(failedSegments.size(), 10);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(",");
            sb.append(failedSegments.get(i));
        }
        if (failedSegments.size() > 10) sb.append("…");
        return sb.toString();
    }

    private static String formatTime(int ms) {
        if (ms < 0) ms = 0;
        int s = ms / 1000;
        return (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60);
    }

    private int selectedVoiceIdx = 0;
    private int ratePercent = 0;

    // ======================= UI 控件 =======================
    private EditText etInput;
    private TextView tvCount;
    private Spinner spinnerVoice;
    private TextView tvVoiceInfo;
    private SeekBar seekRate;
    private TextView tvRate;
    private Button btnStart;      // 开始转换
    private Button btnStop;       // 停止
    private Button btnPlay;       // 重新播放
    private Button btnSave;       // 下载产物
    private Button btnImportTxt;  // 导入 txt
    private Button btnPreview;    // 试听
    private Button btnLog;        // 运行日志
    private TextView tvStatus;
    private ProgressBar progressBar;
    private TextView tvTime;


    /** 导入的 txt 文件名（去掉 .txt 后缀），用于生成输出文件名。未导入时为 null。 */
    private String importedFileName;
    // ======================= 日志 =======================
    private final StringBuilder logBuffer = new StringBuilder();
    private final SimpleDateFormat logTimeFmt =
	new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    private void log(String level, String msg) {
        String time = logTimeFmt.format(new Date());
        logBuffer.append("[").append(time).append("] [").append(level).append("] ")
			.append(msg).append("\n");
        android.util.Log.d("EdgeTTSLog", level + ": " + msg);
    }

    private void logError(String msg, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        log("ERROR", msg + "\n" + sw.toString());
    }

    // ======================= 生命周期 =======================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main);

        log("INFO", "App 启动, cacheDir=" + getExternalCacheDir().getAbsolutePath());

        bindViews();
        setupTextWatcher();
        setupVoiceSpinner();   // 内部已启动后台刷新线程
        setupRateSeekbar();
        setupButtons();

        etInput.setText("在下方输入文字，或点「导入 txt」打开本地文件。\n\n"
						+ "Edge TTS 会自动按标点和字数分段，每段最多 "
						+ MAX_CHUNK_SIZE + " 字，逐段合成并顺序播放。");

        tvCount.setText(etInput.getText().length() + " 字");
        tvStatus.setText("就绪 —— 选音色、输文本，然后点「生成语音」");
        updateUiState(false);
    }

    @Override
    protected void onDestroy() {
        stopAll();
        File[] files = getExternalCacheDir().listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith("tts_")) {
                    try { f.delete(); } catch (Exception ignored) {}
                }
            }
        }
        super.onDestroy();
    }

    // ======================= 绑定 UI =======================

    private void bindViews() {
        etInput       = (EditText) findViewById(R.id.etInput);
        tvCount       = (TextView) findViewById(R.id.tvCount);
        spinnerVoice  = (Spinner)  findViewById(R.id.spinnerVoice);
        tvVoiceInfo   = (TextView) findViewById(R.id.tvVoiceInfo);
        seekRate      = (SeekBar)  findViewById(R.id.seekRate);
        tvRate        = (TextView) findViewById(R.id.tvRate);
        btnStart      = (Button)   findViewById(R.id.btnStart);
        btnStop       = (Button)   findViewById(R.id.btnStop);
        btnPlay       = (Button)   findViewById(R.id.btnPlay);
        btnSave       = (Button)   findViewById(R.id.btnSave);
        btnImportTxt  = (Button)   findViewById(R.id.btnImportTxt);
        btnPreview    = (Button)   findViewById(R.id.btnPreview);
        btnLog        = (Button)   findViewById(R.id.btnLog);
        tvStatus      = (TextView) findViewById(R.id.tvStatus);
        progressBar   = (ProgressBar) findViewById(R.id.progressBar);
        tvTime        = (TextView) findViewById(R.id.tvTime);
    }

    private void setupTextWatcher() {
        etInput.addTextChangedListener(new TextWatcher() {
				@Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
				@Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
				@Override public void afterTextChanged(android.text.Editable s) {
					tvCount.setText((s == null ? 0 : s.length()) + " 字");
				}
			});
    }

    // ======================= 动态音色缓存 =======================
    private static final String PREFS_VOICES = "edge_tts_voices_cache";
    private static final String KEY_VOICES_JSON = "voices_json";
    private static final String KEY_VOICES_TIME  = "voices_time";
    private static final long CACHE_TTL_MS = 6L * 60 * 60 * 1000;
    private static final List<String> dynamicShortNames = new ArrayList<String>();
    private static final List<String> dynamicLabels    = new ArrayList<String>();

    private void setupVoiceSpinner() {
        // 1. 先装内置兜底
        dynamicShortNames.clear();
        dynamicLabels.clear();
        for (int i = 0; i < VOICE_SHORTNAMES.length; i++) {
            dynamicShortNames.add(VOICE_SHORTNAMES[i]);
            dynamicLabels.add(VOICE_LABELS[i]);
        }
        // 2. 读缓存
        SharedPreferences sp = getSharedPreferences(PREFS_VOICES, MODE_PRIVATE);
        long cachedTime = sp.getLong(KEY_VOICES_TIME, 0);
        String cachedJson = sp.getString(KEY_VOICES_JSON, null);
        if (cachedJson != null && cachedTime > 0 &&
			System.currentTimeMillis() - cachedTime < CACHE_TTL_MS) {
            try { parseVoicesJson(cachedJson); } catch (Throwable t) {
                log("INFO", "缓存解析失败: " + t.getMessage());
            }
        }
        // 3. 刷新 Spinner
        spinnerVoice.setAdapter(new ArrayAdapter<String>(this,
														 android.R.layout.simple_spinner_dropdown_item, dynamicLabels));
        spinnerVoice.setSelection(selectedVoiceIdx < dynamicShortNames.size() ? selectedVoiceIdx : 0);
        spinnerVoice.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
				@Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
					selectedVoiceIdx = pos;
					if (pos >= 0 && pos < dynamicShortNames.size()) {
						tvVoiceInfo.setText("完整名：" + dynamicShortNames.get(pos));
					}
				}
				@Override public void onNothingSelected(AdapterView<?> parent) {}
			});
        if (!dynamicShortNames.isEmpty()) {
            tvVoiceInfo.setText("完整名：" + dynamicShortNames.get(
									Math.min(selectedVoiceIdx, dynamicShortNames.size() - 1)));
        }
        // 4. 后台刷新
        new Thread(new Runnable() {
				@Override public void run() { refreshVoiceList(); }
			}, "EdgeTTS-fetchVoices").start();
    }

    /** 解析 Edge 返回的 JSON 到 dynamic 列表。 */
    private void parseVoicesJsonInto(String json, List<String> names, List<String> labels) throws Exception {
        com.alibaba.fastjson.JSONArray arr = com.alibaba.fastjson.JSON.parseArray(json);
        if (arr == null || arr.isEmpty()) throw new RuntimeException("empty");

        // 1. 先分桶：中文 / 其他
        List<com.alibaba.fastjson.JSONObject> zhBucket = new ArrayList<com.alibaba.fastjson.JSONObject>();
        List<com.alibaba.fastjson.JSONObject> otherBucket = new ArrayList<com.alibaba.fastjson.JSONObject>();
        for (int i = 0; i < arr.size(); i++) {
            com.alibaba.fastjson.JSONObject v = arr.getJSONObject(i);
            String sn = v.getString("ShortName");
            if (sn == null) continue;
            if (sn.startsWith("zh-")) zhBucket.add(v);
            else otherBucket.add(v);
        }
        // 中文内部按 Locale 分组：大陆→方言→台湾→粤语
        zhBucket.sort((a, b) -> {
            String la = a.getString("Locale"); String lb = b.getString("Locale");
            int ra = 0, rb = 0;
            if (la.startsWith("zh-CN-")) ra = 1;
            else if (la.startsWith("zh-TW")) ra = 2;
            else if (la.startsWith("zh-HK")) ra = 3;
            if (lb.startsWith("zh-CN-")) rb = 1;
            else if (lb.startsWith("zh-TW")) rb = 2;
            else if (lb.startsWith("zh-HK")) rb = 3;
            if (ra != rb) return ra - rb;
            return snCompare(a.getString("ShortName"), b.getString("ShortName"));
        });
        // 外语桶按语言+国家分组排序（同语言聚在一起）
        otherBucket.sort((a, b) -> {
            String la = a.getString("Locale"); String lb = b.getString("Locale");
            if (la == null) la = ""; if (lb == null) lb = "";
            int c = la.compareTo(lb);
            if (c != 0) return c;
            return snCompare(a.getString("ShortName"), b.getString("ShortName"));
        });

        // 2. 构造标签
        for (com.alibaba.fastjson.JSONObject v : zhBucket) {
            addVoice(v, names, labels);
        }
        for (com.alibaba.fastjson.JSONObject v : otherBucket) {
            addVoice(v, names, labels);
        }
        if (names.isEmpty()) throw new RuntimeException("no valid");
    }

    /** 缓存路径用：解析后直接写回 dynamic 列表。 */
    private void parseVoicesJson(String json) throws Exception {
        List<String> n = new ArrayList<String>();
        List<String> l = new ArrayList<String>();
        parseVoicesJsonInto(json, n, l);
        dynamicShortNames.clear(); dynamicShortNames.addAll(n);
        dynamicLabels.clear();    dynamicLabels.addAll(l);
        prependPinned(dynamicShortNames, dynamicLabels);
    }

    private int snCompare(String a, String b) {
        // 同 Locale 内按拼音排序
        String ga = extractShortName(a); String gb = extractShortName(b);
        return ga.compareToIgnoreCase(gb);
    }

    /** 从 ShortName 提取拼音名：zh-CN-XiaoxiaoNeural → Xiaoxiao */
    private String extractShortName(String sn) {
        if (sn == null) return "";
        int lastDash = sn.lastIndexOf('-');
        if (lastDash < 0) return sn;
        return sn.substring(lastDash + 1, sn.length() - "Neural".length());
    }

    /** 内置拼音→中文名映射（覆盖 Edge 全部 14 中文）。 */
    private static final Map<String, String> PINYIN_TO_CN = new java.util.HashMap<String, String>();
    static {
        PINYIN_TO_CN.put("xiaoxiao", "晓晓");
        PINYIN_TO_CN.put("xiaoyi", "晓伊");
        PINYIN_TO_CN.put("xiaobei", "晓北");
        PINYIN_TO_CN.put("xiaoni", "晓妮");
        PINYIN_TO_CN.put("xiaochen", "晓辰");
        PINYIN_TO_CN.put("xiaoyu", "晓雨");
        PINYIN_TO_CN.put("hsiache", "晓辰"); // 台湾拼法
        PINYIN_TO_CN.put("hsiayu", "晓雨"); // 台湾拼法
        PINYIN_TO_CN.put("yunxi", "云希");
        PINYIN_TO_CN.put("yunjian", "云健");
        PINYIN_TO_CN.put("yunxia", "云夏");
        PINYIN_TO_CN.put("yunyang", "云扬");
        PINYIN_TO_CN.put("yunjhe", "云哲"); // 台湾拼法
        PINYIN_TO_CN.put("hiumaan", "曉曼"); // 粤语拼法
        PINYIN_TO_CN.put("hiugaai", "曉佳");
        PINYIN_TO_CN.put("wanlung", "雲龍");
        // 日语
        PINYIN_TO_CN.put("nanami", "七海");
        PINYIN_TO_CN.put("keita", "启太");
        // 韩语
        PINYIN_TO_CN.put("sunhi", "善熙");
        PINYIN_TO_CN.put("injoon", "仁俊");
        PINYIN_TO_CN.put("hyunsu", "贤秀");
        // 英语常见
        PINYIN_TO_CN.put("aria", "艾瑞亚");
        PINYIN_TO_CN.put("jenny", "珍妮");
        PINYIN_TO_CN.put("guy", "盖伊");
        PINYIN_TO_CN.put("sonia", "索尼娅");
        PINYIN_TO_CN.put("natasha", "娜塔莎");
        PINYIN_TO_CN.put("clara", "克拉拉");
        // 法语
        PINYIN_TO_CN.put("denise", "德妮丝");
        PINYIN_TO_CN.put("eloise", "艾洛伊斯");
        PINYIN_TO_CN.put("henri", "亨利");
        // 德语
        PINYIN_TO_CN.put("katja", "卡佳");
        PINYIN_TO_CN.put("tanja", "坦亚");
        PINYIN_TO_CN.put("christoph", "克里斯托夫");
        // 西语
        PINYIN_TO_CN.put("elvira", "埃尔维拉");
        PINYIN_TO_CN.put("paloma", "帕洛玛");
        PINYIN_TO_CN.put("ximena", "希梅娜");
        // 俄语
        PINYIN_TO_CN.put("svetlana", "斯维特拉娜");
        PINYIN_TO_CN.put("dmitry", "德米特里");

        PINYIN_TO_CN.put("avamultilingual", "Ava多语言");
    }

    /** Locale → 简短中文地区名。 */
    private static final Map<String, String> LOCALE_TO_CN = new java.util.HashMap<String, String>();
    static {
        LOCALE_TO_CN.put("zh-CN", "大陆");
        LOCALE_TO_CN.put("zh-CN-liaoning", "东北");
        LOCALE_TO_CN.put("zh-CN-shaanxi", "陕西");
        LOCALE_TO_CN.put("zh-TW", "台湾");
        LOCALE_TO_CN.put("zh-HK", "粤语");
    }

    /** 语言代码 → 中文语言名（Locale 前 2 字符）。 */
    private static final Map<String, String> LANG_TO_CN = new java.util.HashMap<String, String>();
    static {
        LANG_TO_CN.put("en", "英语");
        LANG_TO_CN.put("ja", "日语");
        LANG_TO_CN.put("ko", "韩语");
        LANG_TO_CN.put("fr", "法语");
        LANG_TO_CN.put("de", "德语");
        LANG_TO_CN.put("es", "西语");
        LANG_TO_CN.put("ru", "俄语");
        LANG_TO_CN.put("pt", "葡语");
        LANG_TO_CN.put("it", "意语");
        LANG_TO_CN.put("nl", "荷语");
        LANG_TO_CN.put("ar", "阿拉伯语");
        LANG_TO_CN.put("hi", "印地语");
        LANG_TO_CN.put("th", "泰语");
        LANG_TO_CN.put("vi", "越南语");
        LANG_TO_CN.put("id", "印尼语");
        LANG_TO_CN.put("tr", "土耳其语");
        LANG_TO_CN.put("pl", "波兰语");
        LANG_TO_CN.put("sv", "瑞典语");
        LANG_TO_CN.put("no", "挪威语");
        LANG_TO_CN.put("da", "丹麦语");
        LANG_TO_CN.put("fi", "芬兰语");
        LANG_TO_CN.put("cs", "捷克语");
        LANG_TO_CN.put("hu", "匈牙利语");
        LANG_TO_CN.put("el", "希腊语");
        LANG_TO_CN.put("he", "希伯来语");
        LANG_TO_CN.put("fa", "波斯语");
        LANG_TO_CN.put("uk", "乌克兰语");
        LANG_TO_CN.put("ca", "加泰罗尼亚语");
        LANG_TO_CN.put("af", "南非语");
        LANG_TO_CN.put("sq", "阿尔巴尼亚语");
        LANG_TO_CN.put("am", "阿姆哈拉语");
    }

    /** 国家代码 → 中文地区名（Locale 后 2 字符）。 */
    private static final Map<String, String> COUNTRY_TO_CN = new java.util.HashMap<String, String>();
    static {
        COUNTRY_TO_CN.put("US", "美");
        COUNTRY_TO_CN.put("GB", "英");
        COUNTRY_TO_CN.put("AU", "澳");
        COUNTRY_TO_CN.put("CA", "加");
        COUNTRY_TO_CN.put("NZ", "新");
        COUNTRY_TO_CN.put("IE", "爱");
        COUNTRY_TO_CN.put("FR", "法");
        COUNTRY_TO_CN.put("DE", "德");
        COUNTRY_TO_CN.put("IT", "意");
        COUNTRY_TO_CN.put("ES", "西");
        COUNTRY_TO_CN.put("PT", "葡");
        COUNTRY_TO_CN.put("NL", "荷");
        COUNTRY_TO_CN.put("BE", "比");
        COUNTRY_TO_CN.put("CH", "瑞");
        COUNTRY_TO_CN.put("AT", "奥");
        COUNTRY_TO_CN.put("JP", "日本");
        COUNTRY_TO_CN.put("KR", "韩国");
        COUNTRY_TO_CN.put("RU", "俄");
        COUNTRY_TO_CN.put("MX", "墨");
        COUNTRY_TO_CN.put("BR", "巴西");
        COUNTRY_TO_CN.put("AR", "阿根廷");
        COUNTRY_TO_CN.put("CO", "哥伦比亚");
        COUNTRY_TO_CN.put("CL", "智利");
        COUNTRY_TO_CN.put("PE", "秘鲁");
        COUNTRY_TO_CN.put("VE", "委内瑞拉");
        COUNTRY_TO_CN.put("PL", "波兰");
        COUNTRY_TO_CN.put("SV", "瑞典");
        COUNTRY_TO_CN.put("NO", "挪威");
        COUNTRY_TO_CN.put("DK", "丹麦");
        COUNTRY_TO_CN.put("FI", "芬兰");
        COUNTRY_TO_CN.put("UA", "乌克兰");
        COUNTRY_TO_CN.put("TR", "土");
        COUNTRY_TO_CN.put("SA", "沙特");
        COUNTRY_TO_CN.put("AE", "阿联酋");
        COUNTRY_TO_CN.put("IN", "印度");
        COUNTRY_TO_CN.put("TH", "泰");
        COUNTRY_TO_CN.put("VN", "越");
        COUNTRY_TO_CN.put("ID", "印尼");
        COUNTRY_TO_CN.put("MY", "马");
        COUNTRY_TO_CN.put("SG", "新");
        COUNTRY_TO_CN.put("PH", "菲");
        COUNTRY_TO_CN.put("EG", "埃及");
        COUNTRY_TO_CN.put("ZA", "南非");
    }

    private void addVoice(com.alibaba.fastjson.JSONObject v, List<String> names, List<String> labels) {
        String sn = v.getString("ShortName");
        String loc = v.getString("Locale");
        String gen = v.getString("Gender");
        String pinYin = extractShortName(sn);
        String cnName = PINYIN_TO_CN.get(pinYin.toLowerCase());
        String locCn = LOCALE_TO_CN.get(loc);
        String label;

        if (locCn != null) {
            // 中文音色（有地区映射）
            label = (cnName != null ? cnName : pinYin) + " · " + locCn
				+ (gen != null ? (gen.equals("Male") ? "男声" : "女声") : "");
        } else {
            // 外语音色——翻译语言 + 国家
            String langCode = loc != null && loc.length() >= 2 ? loc.substring(0, 2).toLowerCase() : "";
            String countryCode = loc != null && loc.length() >= 5 ? loc.substring(3, 5) : "";
            String langCn = LANG_TO_CN.get(langCode);
            String countryCn = COUNTRY_TO_CN.get(countryCode);
            String locLabel;
            if (langCn != null) {
                locLabel = langCn;
                if (countryCn != null) locLabel += "(" + countryCn + ")";
            } else {
                locLabel = loc != null ? loc : ""; // fallback
            }
            String displayName = cnName != null ? cnName : pinYin;
            label = displayName + " · " + locLabel
				+ (gen != null ? (gen.equals("Male") ? "男声" : "女声") : "");
        }

        // 只给中文音色追加性格标签（Edge 返回的就是中文，如"温柔"、"甜美"）
        if (sn != null && sn.startsWith("zh-")) {
            String personality = extractPersonality(v);
            if (personality != null) {
                label += "（" + personality + "）";
            }
        }
        names.add(sn);
        labels.add(label);
    }

    /** 后台拉网络列表 + 缓存 + 刷新 Spinner。 */

    /** 从 Edge 返回的 JSON 里提取性格标签（VoiceTag → Personalities）。 */

    /** Edge 返回的英文性格词 → 中文。 */
    private static final Map<String, String> PERSONALITY_EN2CN = new java.util.HashMap<String, String>();
    static {
        PERSONALITY_EN2CN.put("Warm", "温暖");
        PERSONALITY_EN2CN.put("Lively", "活泼");
        PERSONALITY_EN2CN.put("Lively,Sunshine", "活泼·阳光");
        PERSONALITY_EN2CN.put("Passion", "热情");
        PERSONALITY_EN2CN.put("Passionate", "热情");
        PERSONALITY_EN2CN.put("Cute", "可爱");
        PERSONALITY_EN2CN.put("Professional", "专业");
        PERSONALITY_EN2CN.put("Professional,Reliable", "专业·可靠");
        PERSONALITY_EN2CN.put("Humorous", "幽默");
        PERSONALITY_EN2CN.put("Bright", "明亮");
        PERSONALITY_EN2CN.put("Friendly", "友好");
        PERSONALITY_EN2CN.put("Friendly,Positive", "友好·积极");
        PERSONALITY_EN2CN.put("Positive", "积极");
        PERSONALITY_EN2CN.put("Reliable", "可靠");
        PERSONALITY_EN2CN.put("Cheerful", "开朗");
        PERSONALITY_EN2CN.put("Gentle", "温柔");
        PERSONALITY_EN2CN.put("Soft", "柔和");
        PERSONALITY_EN2CN.put("Deep", "深沉");
        PERSONALITY_EN2CN.put("Clear", "清亮");
        PERSONALITY_EN2CN.put("Young", "年轻");
        PERSONALITY_EN2CN.put("Young,Friendly", "年轻·友好");
        PERSONALITY_EN2CN.put("Mature", "成熟");
        PERSONALITY_EN2CN.put("Warm,Friendly", "温暖·友好");
        PERSONALITY_EN2CN.put("Warm,Gentle", "温暖·温柔");
        PERSONALITY_EN2CN.put("Calm", "沉稳");
        PERSONALITY_EN2CN.put("News,Professional", "新闻·专业");
        PERSONALITY_EN2CN.put("Story", "故事");
    }

    /** 把硬编码的常用音色插到列表最前（防止 Edge 刷新后丢失）。 */
    private static final int PINNED_COUNT = 25; // VOICE_SHORTNAMES 总数
    private void prependPinned(List<String> names, List<String> labels) {
        // 1. 先去掉已存在的硬编码项（避免重复）
        for (int i = 0; i < VOICE_SHORTNAMES.length; i++) {
            int idx = names.indexOf(VOICE_SHORTNAMES[i]);
            if (idx >= 0) { names.remove(idx); labels.remove(idx); }
        }
        // 2. 再把硬编码按顺序插到最前
        for (int i = VOICE_SHORTNAMES.length - 1; i >= 0; i--) {
            names.add(0, VOICE_SHORTNAMES[i]);
            labels.add(0, VOICE_LABELS[i]);
        }
    }
    private String extractPersonality(com.alibaba.fastjson.JSONObject v) {
        try {
            com.alibaba.fastjson.JSONObject tag = v.getJSONObject("VoiceTag");
            if (tag == null) return null;
            com.alibaba.fastjson.JSONArray arr = tag.getJSONArray("VoicePersonalities");
            if (arr == null || arr.isEmpty()) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.size(); i++) {
                if (i > 0) sb.append("·");
                String raw = arr.getString(i); String cn = PERSONALITY_EN2CN.get(raw); sb.append(cn != null ? cn : raw);
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
    private void refreshVoiceList() {
        SharedPreferences sp = getSharedPreferences(PREFS_VOICES, MODE_PRIVATE);
        long cachedTime = sp.getLong(KEY_VOICES_TIME, 0);
        if (System.currentTimeMillis() - cachedTime < CACHE_TTL_MS) return;
        try {
            final String json = DirectEdgeTTS.fetchVoices();
            if (json != null && json.length() > 50) {
                sp.edit().putString(KEY_VOICES_JSON, json)
					.putLong(KEY_VOICES_TIME, System.currentTimeMillis()).apply();

                // 解析放在后台线程，避免阻塞 UI（300+ 音色排序很慢）
                final List<String> newNames = new ArrayList<String>();
                final List<String> newLabels = new ArrayList<String>();
                parseVoicesJsonInto(json, newNames, newLabels);

                runOnUiThread(new Runnable() {
						@Override public void run() {
							try {
								int keepPos = spinnerVoice.getSelectedItemPosition();
								dynamicShortNames.clear(); dynamicShortNames.addAll(newNames);
								dynamicLabels.clear();    dynamicLabels.addAll(newLabels);
								prependPinned(dynamicShortNames, dynamicLabels);
								spinnerVoice.setAdapter(new ArrayAdapter<String>(MainActivity.this,
																				 android.R.layout.simple_spinner_dropdown_item, dynamicLabels));
								if (keepPos >= 0 && keepPos < dynamicLabels.size()) {
									spinnerVoice.setSelection(keepPos);
								}
								log("INFO", "音色列表已刷新: " + dynamicShortNames.size() + " 个");
							} catch (Throwable t) {
								log("INFO", "刷新后应用失败: " + t.getMessage());
							}
						}
					});
            }
        } catch (Throwable t) {
            log("INFO", "刷新音色失败（网络？）: " + t.getMessage());
        }
    }

    /** 拿当前 Spinner 选中的 ShortName —— 优先动态列表。 */
    private String getCurrentVoiceName() {
        int pos = spinnerVoice.getSelectedItemPosition();
        if (pos >= 0 && pos < dynamicLabels.size()) {
            String l = dynamicLabels.get(pos);
            int dot = l.indexOf(" · ");
            if (dot >= 0) return l.substring(0, dot);
            return l;
        }
        return "语音";
    }

    private String getSelectedShortName() {
        int pos = spinnerVoice.getSelectedItemPosition();
        if (pos >= 0 && pos < dynamicShortNames.size()) return dynamicShortNames.get(pos);
        return VOICE_SHORTNAMES[Math.max(0, Math.min(pos, VOICE_SHORTNAMES.length - 1))];
    }

    private void setupRateSeekbar() {
        seekRate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
				@Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
					ratePercent = progress * 2 - 60;  // 0..60 → -60..+60
					if (ratePercent > 50) ratePercent = 50;
					if (ratePercent < -50) ratePercent = -50;
					tvRate.setText((ratePercent >= 0 ? "+" : "") + ratePercent + "%");
				}
				@Override public void onStartTrackingTouch(SeekBar seekBar) {}
				@Override public void onStopTrackingTouch(SeekBar seekBar) {}
			});
        seekRate.setProgress(30);
        tvRate.setText("+0%");
    }

    private void setupButtons() {
        btnImportTxt.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { pickTxtFile(); }
			});
        btnPreview.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { previewVoice(); }
			});
        btnStart.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { startSynthesizeAndPlay(); }
			});
        btnStop.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { stopAll(); }
			});
        btnPlay.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { replay(); }
			});
        btnSave.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { startSaveFlow(); }
			});
        btnLog.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { showLogDialog(); }
			});
    }

    private void updateUiState(boolean busy) {
        // 只要没在干活，开始按钮就能点（重新合成会覆盖旧 chunks）
        btnStart.setEnabled(!busy);
        btnStop.setEnabled(busy);
        btnPlay.setEnabled(!busy && !chunks.isEmpty());
        btnSave.setEnabled(!busy && !chunks.isEmpty());
        btnPreview.setEnabled(!busy);
        btnImportTxt.setEnabled(!busy);
        spinnerVoice.setEnabled(!busy);
        seekRate.setEnabled(!busy);
        btnLog.setEnabled(!busy);
    }

    // ======================= 导入 TXT =======================

    private void pickTxtFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        startActivityForResult(intent, REQUEST_OPEN_DOCUMENT);
    }

    // ======================= 试听 =======================

    /**
     * 判断 mp3 里有没有实际声音：解码首个音频轨道，取 PCM 峰值。
     * Edge 遇到读不了的文字时，常返回空音频或整段静音，靠文件大小判断不可靠。
     * 解码失败时退化为“文件大小”粗判。
     */
    private static boolean audioHasSound(File f) {
        if (f == null || !f.exists() || f.length() < 1024) return false;
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(f.getAbsolutePath());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat mf = ex.getTrackFormat(i);
                String mime = mf.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = mf;
                    break;
                }
            }
            if (track < 0 || fmt == null) return f.length() > 2048;
            ex.selectTrack(track);

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            long deadline = System.currentTimeMillis() + 4000;
            int maxAmp = 0;

            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(ib, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
												   MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        ByteBuffer ob = codec.getOutputBuffer(outIdx);
                        if (ob != null) {
                            ob.position(info.offset);
                            ob.limit(info.offset + info.size);
                            ShortBuffer sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer();
                            while (sb.hasRemaining()) {
                                int a = Math.abs((int) sb.get());
                                if (a > maxAmp) maxAmp = a;
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if (maxAmp > 300) return true; // 已经听到声音，无需解完全部
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                }
            }
            return maxAmp > 300; // 约 -40dBFS，低于此视为静音
        } catch (Throwable t) {
            return f.length() > 2048;
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) {}
                try { codec.release(); } catch (Exception ignored) {}
            }
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    /** 语种代码 → 中文名，用于静音原因提示。 */
    private static String localeName(String loc) {
        if (loc == null) return "未知语言";
        if (loc.startsWith("zh")) return "中文";
        if (loc.startsWith("ja")) return "日语";
        if (loc.startsWith("ko")) return "韩语";
        if (loc.startsWith("ru")) return "俄语";
        if (loc.startsWith("ar")) return "阿拉伯语";
        if (loc.startsWith("en")) return "英语";
        if (loc.startsWith("fr")) return "法语";
        if (loc.startsWith("de")) return "德语";
        if (loc.startsWith("es")) return "西班牙语";
        if (loc.startsWith("it")) return "意大利语";
        if (loc.startsWith("pt")) return "葡萄牙语";
        return "其它语言";
    }

    /**
     * 静音时给出简短原因：比对文本的主要文字类型与音色语种。
     */
    private static String explainNoSound(String text, String voiceLocale) {
        if (text == null) text = "";
        int han = 0, kana = 0, hangul = 0, cyr = 0, arab = 0, latin = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 0x4E00 && cp <= 0x9FFF) han++;
            else if (cp >= 0x3040 && cp <= 0x30FF) kana++;
            else if (cp >= 0xAC00 && cp <= 0xD7AF) hangul++;
            else if (cp >= 0x0400 && cp <= 0x04FF) cyr++;
            else if (cp >= 0x0600 && cp <= 0x06FF) arab++;
            else if (Character.isLetter(cp)) latin++;
        }
        String loc = voiceLocale == null ? "" : voiceLocale.toLowerCase(java.util.Locale.US);
        String cur = localeName(loc) + "（" + voiceLocale + "）";

        if (han + kana + hangul + cyr + arab + latin == 0) {
            return "这段文字没有可朗读的内容（只有标点、数字或表情）。";
        }
        if (kana > 0) {
            return loc.startsWith("ja")
				? "该音色没有发出声音，可能是文本含特殊字符或音色暂不可用，请换一个日语音色。"
				: "该音色不支持当前文本语言（文本：日语，音色：" + cur + "），请换一个日语音色。";
        }
        if (han > 0) {
            return loc.startsWith("zh")
				? "该音色没有发出声音，可能是文本含特殊字符或音色暂不可用，请换一个中文音色。"
				: "该音色不支持当前文本语言（文本：中文，音色：" + cur + "），请换一个中文音色。";
        }
        if (hangul > 0) {
            return loc.startsWith("ko")
				? "该音色没有发出声音，可能是文本含特殊字符或音色暂不可用，请换一个韩语音色。"
				: "该音色不支持当前文本语言（文本：韩语，音色：" + cur + "），请换一个韩语音色。";
        }
        if (cyr > 0) {
            return loc.startsWith("ru")
				? "该音色没有发出声音，可能是文本含特殊字符或音色暂不可用，请换一个俄语音色。"
				: "该音色不支持当前文本语言（文本：俄语，音色：" + cur + "），请换一个俄语音色。";
        }
        if (arab > 0) {
            return loc.startsWith("ar")
				? "该音色没有发出声音，可能是文本含特殊字符或音色暂不可用，请换一个阿拉伯语音色。"
				: "该音色不支持当前文本语言（文本：阿拉伯语，音色：" + cur + "），请换一个阿拉伯语音色。";
        }
        // 拉丁字母为主：英语/法语/德语等相互之间很难仅凭字母区分
        if (loc.startsWith("en") || loc.startsWith("fr") || loc.startsWith("de")
			|| loc.startsWith("es") || loc.startsWith("it") || loc.startsWith("pt")) {
            return "该音色没有发出声音，可能是文本含特殊字符或音色暂不可用，请换一个音色。";
        }
        return "该音色不支持当前文本语言（文本：拉丁字母，音色：" + cur + "），请换一个音色。";
    }

    private void previewVoice() {
        currentAction = StopReason.PREVIEW;
        final String shortName = getSelectedShortName();
        String text = etInput.getText().toString().trim();
        if (text.length() < 6) {
            String sampleName = "这个音色";
            Object sel = spinnerVoice.getSelectedItem();
            if (sel != null) {
                String label = sel.toString();
                int dot = label.indexOf('·');
                sampleName = (dot > 0 ? label.substring(0, dot) : label).trim();
            }
            text = "你好，我是" + sampleName + "。这是一段试听。";
        }
        if (text.length() > 80) text = text.substring(0, 80);
        final String finalText = text;

        workerThread = new Thread(new Runnable() {
				@Override public void run() {
					runOnUiThread(new Runnable() {
							@Override public void run() { updateUiState(true); tvStatus.setText("请稍等……"); }
						});
					final List<String> edgeLog = new ArrayList<String>();
					try {
						File out = new File(getExternalCacheDir(), "tts_preview.mp3");
						out.delete();
						io.github.whitemagic2014.tts.bean.Voice v = findVoiceByName(shortName);
						DirectEdgeTTS.synthesize(v, finalText, out, 20000, edgeLog, ratePercent);
						for (String s : edgeLog) log("EDGE", s);
						log("INFO", "试听合成完成, size=" + out.length());

						if (!audioHasSound(out)) {
							final String reason = explainNoSound(finalText, v.getLocale());
							log("WARN", "试听无声音: " + reason);
							out.delete();
							runOnUiThread(new Runnable() {
									@Override public void run() {
										updateUiState(false);
										tvStatus.setText("没有声音：" + reason);
										Toast.makeText(MainActivity.this,
													   "试听没有声音，原因见下方状态栏", Toast.LENGTH_LONG).show();
									}
								});
							return;
						}


						runOnUiThread(new Runnable() {
								@Override public void run() {
									updateUiState(false);
									tvStatus.setText("试听合成完成 — 正在播放");
									playOne(out);
								}
							});
					} catch (final Throwable t) {
						for (String s : edgeLog) log("EDGE", s);
						if (userStopped) {
							runOnUiThread(new Runnable() { @Override public void run() { updateUiState(false); } });
							return;
						}
						// 识别音色不存在
						final String msg = t.getMessage();
						if (msg != null && (msg.contains("1007") || msg.contains("语音不存在"))) {
							runOnUiThread(new Runnable() {
									@Override public void run() {
										updateUiState(false);
										String sn = getSelectedShortName();
										tvStatus.setText("该音色已下架，请换一个");
										Toast.makeText(MainActivity.this,
													   "音色不可用：" + sn + "\n请从列表里选另一个",
													   Toast.LENGTH_LONG).show();
									}
								});
							return;
						}
						logError("试听失败", t);
						runOnUiThread(new Runnable() {
								@Override public void run() {
									updateUiState(false);
									tvStatus.setText("试听失败：" + t.getMessage());
									Toast.makeText(MainActivity.this, "试听失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
								}
							});
					}
				}
			}, "EdgeTTS-preview");
        workerThread.start();
    }

    // ======================= 主流程 =======================

    private void startSynthesizeAndPlay() {
        final String text = etInput.getText().toString();
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "请先输入或导入文本", Toast.LENGTH_SHORT).show();
            return;
        }
        currentAction = StopReason.SYNTHESIZING;
        final String shortName = getSelectedShortName();
        final int finalRate = ratePercent;

        workerThread = new Thread(new Runnable() {
				@Override public void run() {
					runOnUiThread(new Runnable() {
							@Override public void run() {
								updateUiState(true);
								tvStatus.setText("正在转换...  加载音色信息");
							}
						});

					// 清旧 chunk
					for (Chunk c : chunks) { try { c.audioFile.delete(); } catch (Exception ignored) {} }
					chunks.clear();
					failedSegments.clear();
					currentPlayIndex = 0;
					prevPlayedMs = 0;
					userStopped = false;

					final List<String> edgeLog = new ArrayList<String>();
					int edgeLogged = 0;

					try {
						io.github.whitemagic2014.tts.bean.Voice voice = findVoiceByName(shortName);
						log("INFO", "音色：" + voice.getShortName() + " / " + voice.getLocale());

						List<String> pieces = splitText(text);
						final int total = pieces.size();
						// 预计算每个 piece 在原文里的起始 offset
						List<Integer> offsets = new ArrayList<Integer>(total);
						int cursor = 0;
						for (String piece : pieces) {
							int idx = text.indexOf(piece, cursor);
							if (idx < 0) idx = cursor; // 兜底
							offsets.add(idx);
							cursor = idx + piece.length();
						}
						runOnUiThread(new Runnable() {
								@Override public void run() {
									tvStatus.setText("已分成 ... 段，正在生成......");
								}
							});

						for (int i = 0; i < total; i++) {
							if (userStopped) break;
							final int now = i + 1;
							final File out = new File(getExternalCacheDir(), "tts_chunk_" + i + ".mp3");
							out.delete();

							runOnUiThread(new Runnable() {
									@Override public void run() { tvStatus.setText("正在转换...  " + now + "/" + total); }
								});

							// 单段合成：失败不中断整体，最多试 2 轮（每轮内部自带 3 次重试），仍失败则跳过该段
							boolean segOk = false;
							String segErr = null;
							for (int round = 1; round <= 2 && !segOk; round++) {
								if (userStopped) break;
								try {
									DirectEdgeTTS.synthesize(voice, pieces.get(i), out, 20000, edgeLog, finalRate);
									segOk = true;
								} catch (Throwable segEx) {
									segErr = segEx.getMessage();
									log("WARN", "段 " + now + "/" + total + " 第 " + round + " 轮失败：" + segErr);
									if (round < 2) {
										// 换个连接再试：清对时缓存，稍等
										io.github.whitemagic2014.tts.EdgeTtsClock.resetSync();
										try { Thread.sleep(1500); } catch (InterruptedException ie) {
											Thread.currentThread().interrupt();
											break;
										}
									}
								}
							}
							for (; edgeLogged < edgeLog.size(); edgeLogged++) log("EDGE", edgeLog.get(edgeLogged));

							if (!segOk) {
								// 该段彻底失败 → 跳过，继续后面的段（不白费前面已完成的）
								failedSegments.add(now);
								log("WARN", "段 " + now + "/" + total + " 放弃（" + segErr + "），继续后面的段");
								try { out.delete(); } catch (Exception ignored) {}
								runOnUiThread(new Runnable() {
										@Override public void run() {
											tvStatus.setText("生成 " + (now) + "/" + total
												+ "  第 " + now + " 段失败，已跳过");
										}
									});
								continue;
							}

							// 第一段就是静音/空音频 → 该音色读不了这段文字，立即停止，不白转后面所有段
							if (i == 0 && !audioHasSound(out)) {
								final String reason = explainNoSound(pieces.get(0), voice.getLocale());
								log("WARN", "首段无声音，已停止。原因: " + reason);
								out.delete();
								chunks.clear();
								if (!userStopped) {
									runOnUiThread(new Runnable() {
											@Override public void run() {
												updateUiState(false);
												tvStatus.setText("没有声音，已停止：" + reason);
												Toast.makeText(MainActivity.this,
															   "第一段没有声音，已停止转换，原因见下方状态栏",
															   Toast.LENGTH_LONG).show();
											}
										});
								}
								return;
							}

							Chunk c = new Chunk(out, pieces.get(i), offsets.get(i));
							c.wordBoundaries.addAll(DirectEdgeTTS.lastWordBoundaries);  // 拷 WordBoundary
							c.wordTexts.addAll(DirectEdgeTTS.lastWordTexts);           // 拷词文本
							if (now == 1) {
								// 首段打样：看看词文本到底抓到了没
								StringBuilder sb = new StringBuilder();
								for (int k = 0; k < Math.min(5, c.wordTexts.size()); k++) {
									if (k > 0) sb.append(" | ");
									sb.append("'").append(c.wordTexts.get(k)).append("'");
								}
								log("INFO", "词文本样例(" + c.wordTexts.size() + "个): " + sb);
							}
							chunks.add(c);
							log("INFO", "段 " + now + "/" + total + " 完成, size=" + out.length()
                                + ", WordBoundaries=" + c.wordBoundaries.size());
						}

						if (!userStopped && !chunks.isEmpty()) {
							// 合成完立刻合并成一个临时 mp3，供播放/下载共用
							try {
								mergedAudioFile = new File(getCacheDir(), "edge_merged_" + System.currentTimeMillis() + ".mp3");
								FileOutputStream fos = new FileOutputStream(mergedAudioFile);
								fos.write(collectChunkBytes());
								fos.close();
								log("INFO", "已合并为临时文件: " + mergedAudioFile.getName() + " (" + mergedAudioFile.length() + " 字节)");

								// 重算全局 WordBoundary（时间累加 + 精确字符位置）
								mergedWordBoundaries.clear();
								int cumulativeMs = 0;
								// 全文游标：记录当前搜到全文的哪个位置，保证词按顺序对位
								int textCursor = 0;
								String fullTextForMap = etInput.getText().toString();

								for (Chunk c : chunks) {
									// 用 MediaPlayer 读每段 mp3 的真实时长
									int chunkMs = 0;
									try {
										android.media.MediaPlayer tmp = android.media.MediaPlayer.create(MainActivity.this, android.net.Uri.fromFile(c.audioFile));
										if (tmp != null) {
											chunkMs = tmp.getDuration();
											tmp.release();
										}
									} catch (Throwable ignored) {}
									if (chunkMs <= 0) {
										if (c.wordBoundaries != null && !c.wordBoundaries.isEmpty()) {
											chunkMs = (int) c.wordBoundaries.get(c.wordBoundaries.size() - 1)[1];
										} else {
											chunkMs = (int) (c.audioFile.length() * 8 / 16);
										}
									}

									if (c.wordBoundaries != null && !c.wordBoundaries.isEmpty()) {
										for (int wi = 0; wi < c.wordBoundaries.size(); wi++) {
											long[] wb = c.wordBoundaries.get(wi);
											// 用词文本在全文里顺序查找，拿到精确字符位置
											int charPos = textCursor;
											if (c.wordTexts != null && wi < c.wordTexts.size()) {
												String w = c.wordTexts.get(wi);
												if (w != null && w.length() > 0) {
													int found = fullTextForMap.indexOf(w, textCursor);
													if (found >= 0) {
														charPos = found;
														textCursor = found + w.length();
													} else {
														charPos = textCursor;
													}
												}
											}
											mergedWordBoundaries.add(new long[]{
												wb[0] + cumulativeMs,
												wb[1] + cumulativeMs,
												charPos
											});
										}
									}
									cumulativeMs += chunkMs;
								}
								mergedTotalDurationMs = cumulativeMs;

								// 兜底：如果词文本没对上（字符位置全是 0 或大量重复），改用时间比例均匀分配
								int fullLen = fullTextForMap.length();
								boolean aligned = false;
								if (!mergedWordBoundaries.isEmpty() && fullLen > 0) {
									// 检查最后一个词的字符位置是否合理（接近全文末尾）
									long lastChar = mergedWordBoundaries.get(mergedWordBoundaries.size() - 1)[2];
									aligned = lastChar > fullLen * 0.5;
								}
								if (!aligned && !mergedWordBoundaries.isEmpty() && fullLen > 0) {
									// 用时间比例均分全文
									int n = mergedWordBoundaries.size();
									for (int i = 0; i < n; i++) {
										mergedWordBoundaries.get(i)[2] = (long) fullLen * i / n;
									}
									log("WARN", "词文本对位失败，改用时间比例均分的字符位置");
								}

								log("INFO", "全局 WordBoundary=" + mergedWordBoundaries.size()
									+ "（含字符定位" + (aligned ? "精确" : "比例") + "）真实总时长="
									+ mergedTotalDurationMs + "ms 全文=" + fullLen + "字");
							} catch (Throwable mergeErr) {
								log("WARN", "合并失败: " + mergeErr.getMessage());
								mergedAudioFile = null;
								mergedWordBoundaries.clear();
								mergedTotalDurationMs = 0;
							}
							final File merged = mergedAudioFile;
							final int failedCount = failedSegments.size();
							final String failedList = buildFailedList();
							runOnUiThread(new Runnable() {
									@Override public void run() {
										currentAction = StopReason.NONE;
										if (failedCount > 0) {
											tvStatus.setText("生成完成 ✓  " + chunks.size() + " 段（"
												+ failedCount + " 段失败已跳过）");
											Toast.makeText(MainActivity.this,
												"有 " + failedCount + " 段生成失败，已跳过：第 " + failedList + " 段",
												Toast.LENGTH_LONG).show();
										} else {
											tvStatus.setText("生成完成 ✓  共 " + chunks.size() + " 段  —  点「朗读」或「下载」");
										}
										updateUiState(false);
									}
								});
						} else {
							runOnUiThread(new Runnable() {
									@Override public void run() {
										updateUiState(false);
										tvStatus.setText(userStopped ? "已停止" : "无音频生成");
									}
								});
						}
					} catch (final Throwable t) {
						// 失败时也把 EDGE 协议日志打进运行日志，方便定位连接/握手问题
						for (; edgeLogged < edgeLog.size(); edgeLogged++) log("EDGE", edgeLog.get(edgeLogged));
						// 如果是用户主动停止导致的 interrupt/异常，不再弹错误覆盖 stopAll 的状态条
						if (userStopped) {
							log("INFO", "用户主动停止合成，忽略异常: " + t.getClass().getSimpleName());
							runOnUiThread(new Runnable() { @Override public void run() { updateUiState(false); } });
							return;
						}
						// 识别音色不存在
						final String msg = t.getMessage();
						if (msg != null && (msg.contains("1007") || msg.contains("语音不存在"))) {
							runOnUiThread(new Runnable() {
									@Override public void run() {
										updateUiState(false);
										String sn = getSelectedShortName();
										tvStatus.setText("该音色已下架，请换一个");
										Toast.makeText(MainActivity.this,
													   "该音色已下架，请从下拉列表里选另一个，或点「刷新」拉最新列表",
													   Toast.LENGTH_LONG).show();
									}
								});
							return;
						}
						logError("转换失败", t);
						runOnUiThread(new Runnable() {
								@Override public void run() {
									updateUiState(false);
									tvStatus.setText("转换失败：" + t.getMessage());
									Toast.makeText(MainActivity.this, "失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
								}
							});
					}
				}
			}, "EdgeTTS-worker");
        workerThread.start();
    }

    // ======================= 工具方法 =======================

    private io.github.whitemagic2014.tts.bean.Voice findVoiceByName(String shortName) {
        try {
            List<io.github.whitemagic2014.tts.bean.Voice> all =
				io.github.whitemagic2014.tts.TTSVoice.provides();
            for (io.github.whitemagic2014.tts.bean.Voice v : all) {
                if (v != null && shortName.equals(v.getShortName())) return v;
            }
        } catch (Throwable t) {
            logError("加载音色列表失败", t);
        }
        // 新音色不在 jar 旧列表里——手动构造 Voice 对象
        io.github.whitemagic2014.tts.bean.Voice v = new io.github.whitemagic2014.tts.bean.Voice();
        v.setName(shortName);
        v.setShortName(shortName);
        // locale 从 shortName 解析：前 5 字符如 "zh-CN"、"en-US"
        v.setLocale(shortName.substring(0, 5));
        v.setGender("Unknown");
        return v;
    }

    private List<String> splitText(String text) {
        List<String> bySentence = new ArrayList<String>();
        Matcher m = Pattern.compile("([^。！？!?\\.;；]+[。！？!?\\.;；]?)").matcher(text);
        while (m.find()) bySentence.add(m.group(1));

        List<String> pieces = new ArrayList<String>();
        StringBuilder buf = new StringBuilder();
        for (String s : bySentence) {
            if (buf.length() + s.length() <= MAX_CHUNK_SIZE) {
                buf.append(s);
            } else {
                if (buf.length() > 0) pieces.add(buf.toString());
                buf = new StringBuilder(s);
            }
        }
        if (buf.length() > 0) pieces.add(buf.toString());

        List<String> finalPieces = new ArrayList<String>();
        for (String p : pieces) {
            if (p.length() <= MAX_CHUNK_SIZE) {
                finalPieces.add(p);
            } else {
                for (int i = 0; i < p.length(); i += MAX_CHUNK_SIZE) {
                    finalPieces.add(p.substring(i, Math.min(p.length(), i + MAX_CHUNK_SIZE)));
                }
            }
        }
        return finalPieces;
    }

    // ======================= 播放 =======================

    private void playOne(final File file) {
        previewMode = true;
        updateUiState(true);  // 试听播放期间停止按钮可点
        try {
            if (mediaPlayer != null) { try { mediaPlayer.release(); } catch (Exception ignored) {} mediaPlayer = null; }
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());
            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
					@Override public void onPrepared(MediaPlayer mp) {
						mp.start();
						startProgress((int) mp.getDuration(), 0);
						startCursorFollow();
						tvStatus.setText("试听播放中");
					}
				});
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
					@Override public void onCompletion(MediaPlayer mp) {
						stopCursorFollow();
						runOnUiThread(new Runnable() {
								@Override public void run() {
									currentAction = StopReason.NONE;
									tvStatus.setText("试听结束");
									hideProgress();
									updateUiState(false);
								}
							});
					}
				});
            mediaPlayer.prepareAsync();
        } catch (Throwable t) {
            logError("playOne", t);
            tvStatus.setText("播放初始化失败：" + t.getMessage());
        }
    }

    /** 高亮当前朗读的段落，把它滚到输入框可见区域中间。 */
    private void highlightAndScrollChunk(Chunk chunk) {
        final int start = chunk.startOffset;
        final int end = start + chunk.text.length();
        runOnUiThread(new Runnable() {
				@Override public void run() {
					try {
						// 1. 选中文本（整段高亮 + 光标到末尾）
						etInput.setSelection(start, end);
						// 2. 滚到段首贴近顶部：scrollY = lineTop - 8dp
						//    注意：lineTop 是 Layout 里绝对行顶坐标，EditText scrollTo 直接用这个值即可
						etInput.post(new Runnable() {
								@Override public void run() {
									android.text.Layout layout = etInput.getLayout();
									if (layout == null) return;
									int line = layout.getLineForOffset(start);
									int lineTop = layout.getLineTop(line);
									int padTop = (int) (8 * getResources().getDisplayMetrics().density + 0.5f);
									etInput.scrollTo(0, Math.max(0, lineTop - padTop));
								}
							});
					} catch (Throwable t) {
						log("WARN", "highlightAndScrollChunk: " + t.getMessage());
					}
				}
			});
    }

    private void sequentialPlay() {
        previewMode = false;
        currentAction = StopReason.PLAYING;
        updateUiState(true);  // 播放期间标记忙 → 停止按钮可点
        if (currentPlayIndex >= chunks.size()) {
            runOnUiThread(new Runnable() {
					@Override public void run() {
						currentAction = StopReason.NONE;
						tvStatus.setText("全部朗读完成 ✓  —  共 " + chunks.size() + " 段");
						hideProgress();
						updateUiState(false);
					}
				});
            return;
        }
        final int idx = currentPlayIndex;
        final File file = chunks.get(idx).audioFile;
        final Chunk chunkNow = chunks.get(idx);

        try {
            if (mediaPlayer != null) { try { mediaPlayer.release(); } catch (Exception ignored) {} mediaPlayer = null; }
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());
            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
					@Override public void onPrepared(MediaPlayer mp) {
						if (userStopped) return;
						try {
							if (mp == null || !mp.isPlaying()) {
								mp.start();
								highlightAndScrollChunk(chunkNow);
								startProgress((int) mp.getDuration(), prevPlayedMs);
								prevPlayedMs += (int) mp.getDuration();
								startCursorFollow();
								tvStatus.setText("朗读 " + (idx + 1) + "/" + chunks.size());
							}
						} catch (Throwable t) {
							log("WARN", "start 异常: " + t.getMessage());
						}
					}
				});
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
					@Override public void onCompletion(MediaPlayer mp) {
						stopCursorFollow();
						if (userStopped) return;
						if (mp == null) return;
						currentPlayIndex++;
						sequentialPlay();
					}
				});
            mediaPlayer.setOnErrorListener(new MediaPlayer.OnErrorListener() {
					@Override public boolean onError(MediaPlayer mp, int what, int extra) {
						stopCursorFollow();
						userStopped = true;
						runOnUiThread(new Runnable() {
								@Override public void run() {
									tvStatus.setText("播放错误，已停止");
									hideProgress();
									updateUiState(false);
								}
							});
						return true;
					}
				});
            mediaPlayer.prepareAsync();
        } catch (Throwable t) {
            logError("sequentialPlay", t);
            runOnUiThread(new Runnable() {
					@Override public void run() {
						tvStatus.setText("播放初始化失败：" + t.getMessage());
						hideProgress();
						updateUiState(false);
					}
				});
        }
    }

    private void replay() {
        if (chunks.isEmpty()) { Toast.makeText(this, "没有可播放的音频", Toast.LENGTH_SHORT).show(); return; }
        userStopped = false;
        if (mergedAudioFile != null && mergedAudioFile.exists()) {
            // 有合并好的完整文件 → 直接播，无间隔
            playMerged(mergedAudioFile);
        } else {
            // fallback：逐段播
            currentPlayIndex = 0;
            prevPlayedMs = 0;
            sequentialPlay();
        }
    }

    /** 播放合并好的完整 mp3（单文件，无间隔）。 */
    private void playMerged(File file) {
        currentAction = StopReason.PLAYING;
        updateUiState(true);
        try {
            if (mediaPlayer != null) { try { mediaPlayer.release(); } catch (Exception ignored) {} mediaPlayer = null; }
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());
            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                    @Override public void onPrepared(MediaPlayer mp) {
                        if (userStopped) return;
                        mp.start();
                        tvStatus.setText("朗读中");
                        startProgress((int) mp.getDuration(), 0);
                        startCursorFollow();
                    }
                });
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                    @Override public void onCompletion(MediaPlayer mp) {
                        stopCursorFollow();
                        if (userStopped) return;
                        currentAction = StopReason.NONE;
                        runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    tvStatus.setText("全部朗读完成 ✓");
                                    hideProgress();
                                    updateUiState(false);
                                }
                            });
                    }
                });
            mediaPlayer.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                    @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                        stopCursorFollow();
                        userStopped = true;
                        currentAction = StopReason.NONE;
                        runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    tvStatus.setText("播放错误，已停止");
                                    hideProgress();
                                    updateUiState(false);
                                }
                            });
                        return true;
                    }
                });
            mediaPlayer.prepareAsync();
        } catch (Throwable t) {
            logError("playMerged", t);
            tvStatus.setText("播放失败：" + t.getMessage());
            updateUiState(false);
        }
    }

    /** 当前正在进行的动作 —— 用来在 stopAll 里决定状态提示 */
    private volatile StopReason currentAction = StopReason.NONE;

    private void stopAll() {
        stopCursorFollow();
        hideProgress();
        DirectEdgeTTS.cancelSynthesize();  // 立刻关 WebSocket
        userStopped = true;
        // 先清 listener 再 stop + release，避免 stop() 触发 onCompletion 串进来
        try {
            if (mediaPlayer != null) {
                mediaPlayer.setOnCompletionListener(null);
                mediaPlayer.setOnErrorListener(null);
                mediaPlayer.setOnPreparedListener(null);
                try { mediaPlayer.stop(); } catch (Exception ignored) {}
                mediaPlayer.release();
                mediaPlayer = null;
            }
        } catch (Exception ignored) {}
        if (workerThread != null) { workerThread.interrupt(); workerThread = null; }

        // 根据当前动作，显示对应的停止提示
        StopReason reason = currentAction;
        currentAction = StopReason.NONE;
        switch (reason) {
            case SYNTHESIZING:
                tvStatus.setText("生成停止");
                break;
            case PLAYING:
                tvStatus.setText("朗读停止");
                break;
            case PREVIEW:
                tvStatus.setText("试听停止");
                break;
            default:
                tvStatus.setText("已停止");
        }
        updateUiState(false);
    }

    // ======================= 保存 / 下载 =======================

    /**
     * 直接保存到公共 Download/EdgeTTS/ 目录。
     * 策略（Android 10+ 分区存储兼容）：
     *   1. 先尝试 FileOutputStream + Environment.getExternalStoragePublicDirectory("Download")，
     *      成功 → MediaScannerConnection.scanFile 让文件管理器立刻看到；
     *   2. 如果因分区存储抛异常（FileNotFound 或权限），fallback 到 MediaStore API：
     *      ContentResolver.insert MediaStore.Downloads + openOutputStream 写进去。
     *
     * 输出：一个完整 mp3（所有 chunk 顺序拼接），以及每段的独立 mp3。
     */
    private void startSaveFlow() {
        // Android 10+ (API 30+) 走 MediaStore 自动免权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            doSave();
            return;
        }
        // Android 6–9 (API 23–29) 需要 WRITE_EXTERNAL_STORAGE 运行时申请
        if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
			== android.content.pm.PackageManager.PERMISSION_GRANTED) {
            doSave();
        } else {
            Toast.makeText(this, "请允许存储权限后重试", Toast.LENGTH_SHORT).show();
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
							   REQUEST_STORAGE_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE_PERM) {
            if (grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                doSave();
            } else {
                Toast.makeText(this, "未获得存储权限，无法保存", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void doSave() {
        if (chunks.isEmpty()) { Toast.makeText(this, "没有可保存的结果", Toast.LENGTH_SHORT).show(); return; }

        final String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        final String baseName = (importedFileName != null && !importedFileName.isEmpty())
            ? importedFileName
            : ts;

        workerThread = new Thread(new Runnable() {
				@Override public void run() {
					runOnUiThread(new Runnable() {
							@Override public void run() { tvStatus.setText("正在保存…"); updateUiState(true); }
						});
					try {
						// 合并所有段，存一个完整 mp3，文件名 = 导入的 txt 名（或时间戳）
						String fileRel = "EdgeTTS/" + baseName + ".mp3";
						byte[] data;
						if (mergedAudioFile != null && mergedAudioFile.exists()) {
							// 合成时已经合并过了，直接读临时文件
							FileInputStream fis = new FileInputStream(mergedAudioFile);
							ByteArrayOutputStream baos = new ByteArrayOutputStream();
							byte[] buf = new byte[65536];
							int n;
							while ((n = fis.read(buf)) > 0) baos.write(buf, 0, n);
							fis.close();
							data = baos.toByteArray();
						} else {
							// fallback：重新合并
							data = collectChunkBytes();
						}
						String fileAbs = saveBytesToDownload(fileRel, data, "audio/mpeg");
						log("INFO", "已保存：" + fileAbs + " （" + chunks.size() + " 段合并）");

						runOnUiThread(new Runnable() {
								@Override public void run() {
									tvStatus.setText("已保存 ✓  " + baseName + ".mp3  （" + chunks.size() + " 段合并）");
									Toast.makeText(MainActivity.this,
										"已保存到 Download/EdgeTTS/" + baseName + ".mp3",
										Toast.LENGTH_LONG).show();
									updateUiState(false);
								}
							});
					} catch (final Throwable t) {
						logError("保存失败", t);
						runOnUiThread(new Runnable() {
								@Override public void run() {
									tvStatus.setText("保存失败：" + t.getMessage());
									Toast.makeText(MainActivity.this, "保存失败：" + t.getMessage(),
												   Toast.LENGTH_LONG).show();
									updateUiState(false);
								}
							});
					}
				}
			}, "EdgeTTS-save");
        workerThread.start();
    }

    /** 把所有 chunk 的音频拼成一个 byte[] 返回。 */
    private byte[] collectChunkBytes() throws IOException {
        // 先算总长
        long total = 0;
        for (Chunk c : chunks) if (c.audioFile.exists()) total += c.audioFile.length();
        // 分块读，避免大文件内存爆
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (Chunk c : chunks) {
            if (!c.audioFile.exists()) continue;
            FileInputStream fis = new FileInputStream(c.audioFile);
            int n;
            while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
            fis.close();
        }
        return out.toByteArray();
    }

    /** 把文件内容写入 Download/子目录，返回绝对路径。 */
    private String saveFileToDownload(String relativePath, File src, String mimeType) throws IOException {
        FileInputStream fis = new FileInputStream(src);
        byte[] buf = new byte[(int) src.length()];
        // 分块读
        java.io.ByteArrayOutputStream tmp = new java.io.ByteArrayOutputStream();
        byte[] tb = new byte[65536];
        int n;
        while ((n = fis.read(tb)) > 0) tmp.write(tb, 0, n);
        fis.close();
        return saveBytesToDownload(relativePath, tmp.toByteArray(), mimeType);
    }

    /**
     * 核心写文件：先试 Environment 路径，失败 fallback MediaStore。
     * 返回用户可见的路径字符串。
     */
    private String saveBytesToDownload(String relativePath, byte[] data, String mimeType) throws IOException {
        // === 路径方式（Android 9 及以下直接成功；Android 10+ 多数机型也能写）===
        try {
            File base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File target = new File(base, relativePath);
            target.getParentFile().mkdirs();
            FileOutputStream fos = new FileOutputStream(target);
            fos.write(data);
            fos.close();
            // 让系统相册/文件管理器立刻扫描到
            scanFile(target.getAbsolutePath());
            return target.getAbsolutePath();
        } catch (Throwable t) {
            log("WARN", "Environment 路径写失败：" + t.getClass().getSimpleName()
				+ " " + t.getMessage() + "  —  fallback MediaStore");
        }

        // === MediaStore fallback（Android 10+ 分区存储必须走这个）===
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME,
					   relativePath.substring(relativePath.lastIndexOf('/') + 1));
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
            // RELATIVE_PATH 从 Android 10 (API 29) 起可用
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
						   Environment.DIRECTORY_DOWNLOADS + "/EdgeTTS");
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            }

            Uri uri = getContentResolver().insert(
				MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL), values);
            if (uri == null) throw new IOException("MediaStore insert 返回 null");

            OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new IOException("openOutputStream 返回 null");
            out.write(data);
            out.close();

            if (Build.VERSION.SDK_INT >= 29) {
                values.clear();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
            }

            // 显示给用户的可读路径（通过 ContentResolver 查询 _DATA）
            String path = queryFilePath(uri);
            return (path != null) ? path : ("MediaStore-uri:" + uri.toString());
        } catch (Throwable t2) {
            throw new IOException("两种方式都失败：" + t2.getMessage());
        }
    }

    /** MediaStore insert 后，查询真实文件路径（Android 13 开始 _DATA 已废弃，但多数厂商还支持）。 */
    private String queryFilePath(Uri uri) {
        if (Build.VERSION.SDK_INT >= 29) {
            try (android.database.Cursor c = getContentResolver().query(uri,
																		new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    // MediaStore 路径我们无法直接拿到物理路径，返回 Download/文件名
                    return "/Download/EdgeTTS/" + name;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    /** 通知 MediaScanner 扫描新文件（让文件管理器立刻能看到）。 */
    private void scanFile(final String path) {
        workerThread = new Thread(new Runnable() {
				@Override public void run() {
					android.content.Intent intent = new android.content.Intent(
                        android.content.Intent.ACTION_MEDIA_SCANNER_SCAN_FILE);
					intent.setData(Uri.fromFile(new File(path)));
					sendBroadcast(intent);
				}
			}, "EdgeTTS-scan");
        workerThread.start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_OPEN_DOCUMENT) {
            if (resultCode != RESULT_OK || data == null) return;
            final Uri uri = data.getData();
            workerThread = new Thread(new Runnable() {
					@Override public void run() {
						runOnUiThread(new Runnable() {
								@Override public void run() { tvStatus.setText("导入中…"); }
							});
						try {
							InputStream is = getContentResolver().openInputStream(uri);
							StringBuilder sb = new StringBuilder();
							BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
							String line;
							while ((line = br.readLine()) != null) sb.append(line).append('\n');
							br.close(); is.close();
							// 取导入的文件名，去掉 .txt 后缀
							String rawName = null;
							try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
								if (c != null && c.moveToFirst()) rawName = c.getString(0);
							} catch (Throwable ignored) {}
							if (rawName == null) rawName = uri.getLastPathSegment();
							if (rawName != null && rawName.toLowerCase().endsWith(".txt")) rawName = rawName.substring(0, rawName.length() - 4);
							if (rawName != null && rawName.isEmpty()) rawName = null;
							final String importedName = rawName;

							final String text = sb.toString().trim();
							log("INFO", "导入 txt 成功, " + text.length() + " 字 from " + uri);
							runOnUiThread(new Runnable() {
									@Override public void run() {
										importedFileName = importedName;
										etInput.setText(text);
										tvStatus.setText("已导入  " + text.length() + " 字" + (importedName != null ? "  源文件：" + importedName + ".txt" : ""));
									}
								});
						} catch (final Throwable t) {
							logError("导入失败", t);
							runOnUiThread(new Runnable() {
									@Override public void run() {
										tvStatus.setText("导入失败：" + t.getMessage());
										Toast.makeText(MainActivity.this, "导入失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
									}
								});
						}
					}
				}, "EdgeTTS-import");
            workerThread.start();
            return;
        }

    }

    // ======================= 日志弹窗 =======================

    private void showLogDialog() {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        TextView tv = new TextView(this);
        final String text = logBuffer.length() == 0 ? "(无日志)" : logBuffer.toString();
        tv.setText(text);
        int pad = (int) (16 * getResources().getDisplayMetrics().density + 0.5f);
        tv.setPadding(pad, pad, pad, pad);
        scroll.addView(tv);
        scroll.setFillViewport(true);

        new android.app.AlertDialog.Builder(this)
			.setTitle("运行日志")
			.setView(scroll)
			.setPositiveButton("复制全部", new DialogInterface.OnClickListener() {
				@Override public void onClick(DialogInterface dialog, int which) {
					ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
					cm.setPrimaryClip(ClipData.newPlainText("EdgeTTS日志", text));
					Toast.makeText(MainActivity.this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
				}
			})
			.setNegativeButton("关闭", null)
			.show();
    }
}
