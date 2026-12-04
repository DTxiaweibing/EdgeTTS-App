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
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
 *   ✓ 播放 / 暂停 / 续播 三态按钮（普通音乐播放器逻辑）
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
    private static final int REQUEST_ALL_FILES      = 2004;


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

    /**
     * 播放器按钮模式（普通音乐播放器那套）：
     *   IDLE    → 按钮「播放」，点击从头开始播放
     *   PLAYING → 按钮「暂停」，点击暂停
     *   PAUSED  → 按钮「续播」，点击从暂停位置继续
     */
    enum PlayerState { IDLE, PLAYING, PAUSED }

    private final List<Chunk> chunks = new ArrayList<Chunk>();
    /** 合成失败的段号（1-based），完成后提示用户。 */
    private final List<Integer> failedSegments = new ArrayList<Integer>();
    private int currentPlayIndex = 0;
    private MediaPlayer mediaPlayer;
    /** 播放器当前状态：决定 btnPlay 显示「播放 / 暂停 / 续播」。 */
    private volatile PlayerState playerState = PlayerState.IDLE;
    /** 当前 MediaPlayer 是否已完成 prepare —— 只有 prepared 后才能安全 pause()/start()。 */
    private volatile boolean playerPrepared = false;
    /** 最近一次 updateUiState 的忙标记（playerState 与按钮刷新时用）。 */
    private volatile boolean uiBusy = false;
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
                // 原文丢失时文本框里是提示语，不能滚动/高亮（否则提示会被滚走）
                if (showingLostPlaceholder) {
                    updateProgressForCurrent();
                    uiHandler.postDelayed(this, 120);
                    return;
                }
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
            if (showingLostPlaceholder) {
                // 原文丢失：不动光标，只更新进度
                updateProgressForCurrent();
                uiHandler.postDelayed(this, 120);
                return;
            }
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
        if (showingLostPlaceholder) return;   // 占位提示不参与高亮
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

    private void startCursorFollow() {
        setInputEditable(false);   // 播放期间禁止编辑文本框
        setVolumeEditable(false);  // 播放期间禁止拖动音量
        uiHandler.removeCallbacks(cursorUpdateRunnable);
        uiHandler.post(cursorUpdateRunnable);
    }

    private void stopCursorFollow() {
        uiHandler.removeCallbacks(cursorUpdateRunnable);
        clearHighlight();

        // 恢复可编辑前要确认：确实没有在播放，且不是占位提示状态
        boolean stillPlaying = false;
        try {
            stillPlaying = (mediaPlayer != null && mediaPlayer.isPlaying());
        } catch (Throwable ignored) {}
        if (!stillPlaying && !previewMode) {
            // 占位提示状态下文本框要一直锁着（点了提示才恢复输入）
            setInputEditable(!showingLostPlaceholder);
            setVolumeEditable(true);
        }
    }

    /**
     * 控制音量条是否可拖动。
     * 播放中拖动会实时改 player gain，但音频已按旧音量合成，容易让人误会；
     * 生成中改音量会导致签名变化。所以这两个阶段一律锁住。
     */
    private void setVolumeEditable(final boolean editable) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    if (seekVolume == null) return;
                    seekVolume.setEnabled(editable);
                    seekVolume.setAlpha(editable ? 1.0f : 0.45f);
                    log("INFO", editable ? "音量条已解锁" : "音量条已锁定");
                } catch (Throwable ignored) {}
            }
        });
    }

    /**
     * 控制文本框是否可编辑。
     * 播放期间锁住：按住/点击/键盘都无法改动文本，避免高亮错位。
     */
    /** 单参版本：自动判断原因。 */
    private void setInputEditable(final boolean editable) {
        setInputEditable(editable, null);
    }

    /**
     * 控制文本框是否可编辑。
     * @param editable true=可编辑
     * @param reason   锁定的原因（用于日志，传 null 则自动判断）
     */
    private void setInputEditable(final boolean editable, final String reason) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    // 占位状态特殊处理：不能禁用焦点，否则里面的按钮点不到。
                    // 输入已经由 InputFilter 挡住了，这里只要保持"看起来不可编辑"即可。
                    if (!editable && showingLostPlaceholder) {
                        setupPlaceholderSpans();
                        lockPlaceholderInput();
                        etInput.setCursorVisible(false);
                        String why = reason == null ? "原文丢失" : reason;
                        log("INFO", "文本框已锁定（" + why + "）");
                        return;
                    }
                    if (!editable) {
                        // 收起键盘，避免用户还能在软键盘上输入
                        android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null && etInput.hasFocus()) {
                            imm.hideSoftInputFromWindow(etInput.getWindowToken(), 0);
                        }
                    }
                    etInput.setFocusable(editable);
                    etInput.setFocusableInTouchMode(editable);
                    etInput.setLongClickable(editable);
                    etInput.setTextIsSelectable(editable);
                    // 关键：锁定时仍要保持 clickable，否则占位提示的点击收不到
                    etInput.setClickable(true);
                    if (editable) {
                        etInput.setCursorVisible(true);
                    } else {
                        etInput.setCursorVisible(false);
                    }
                    // 同步总开关 + 快照（文本监听器用它来拦截并回滚改动）
                    if (!editable) {
                        if (lockedTextSnapshot == null) {
                            lockedTextSnapshot = etInput.getText().toString();
                        }
                    } else {
                        lockedTextSnapshot = null;
                    }
                    inputEditable = editable;

                    String why = reason;
                    if (why == null) why = editable ? "" : "播放中";
                    log("INFO", editable ? "文本框已解锁" : ("文本框已锁定（" + why + "）"));
                } catch (Throwable t) {
                    log("WARN", "切换文本框编辑状态失败: " + t.getMessage());
                }
            }
        });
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
    private SeekBar seekVolume;
    private TextView tvVolume;
    /**
     * 音量调节量，语义与 SSML 的 volume 一致：-100 ~ +100。
     *   0   = 原始音量
     *  +30  = 比原始大 30%（默认）
     *  +100 = 最大
     *  -100 = 静音
     * SeekBar 的 0..200 格映射到 -100..+100。
     */
    private int volumePercent = 30;
    private Button btnStart;      // 开始转换
    private Button btnStop;       // 停止
    private Button btnPlay;       // 播放 / 暂停 / 续播（三态按钮）
    private Button btnSave;       // 下载产物
    private Button btnImportTxt;  // 导入 txt
    private Button btnPreview;    // 试听
    private Button btnLog;        // 运行日志
    private TextView tvStatus;
    private ProgressBar progressBar;
    private TextView tvTime;


    /** 导入的 txt 文件名（去掉 .txt 后缀），用于生成输出文件名。未导入时为 null。 */
    private String importedFileName;
    /** 导入时的原始文本快照：文本被改动后，下载就该改用时间戳命名。 */
    private String importedTextSnapshot = null;
    // ======================= 日志 =======================
    private final StringBuilder logBuffer = new StringBuilder();
    private final SimpleDateFormat logTimeFmt =
	new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    // ======================= 会话保存 / 恢复 =======================

    /** 文本指纹：用来判断"这份文本的音频是否已经生成过"。 */
    private static String textHash(String text) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(text.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(text.length());
        }
    }

    /** 保存当前会话状态（文本 / 语速 / 音色 / 生成段数 / 下载记录）。 */
    private void saveSession() {
        try {
            SharedPreferences.Editor e = getSharedPreferences(PREFS_SESSION, MODE_PRIVATE).edit();
            // 占位提示不是真实文本，不能存进会话（否则下次启动会恢复成占位符）
            String text = showingLostPlaceholder ? "" : etInput.getText().toString();
            e.putString(K_TEXT, text);
            e.putString(K_TEXT_HASH, textHash(text));
            e.putInt(K_RATE, ratePercent);
            e.putInt(K_VOLUME, volumePercent);
            e.putString(K_VOICE, getSelectedShortName());
            e.putInt(K_SEG_COUNT, chunks.size());
            // 导入的文件名和快照必须一起存：
            // 不存的话，重启后 importedFileName 变 null，再生成就会改用时间戳命名，
            // 于是同一份内容产生两个 mp3（一个原名、一个时间戳名）。
            e.putString(K_IMPORT_NAME, importedFileName);
            e.putString(K_IMPORT_SNAPSHOT, importedTextSnapshot);
            e.apply();
            log("INFO", "会话已保存：文本 " + text.length() + " 字，语速 "
                + ratePercent + "%，音色 " + getSelectedShortName()
                + "，已生成 " + chunks.size() + " 段"
                + "，导入名=" + (importedFileName == null ? "无" : importedFileName));
        } catch (Throwable t) {
            log("WARN", "保存会话失败: " + t.getMessage());
        }
    }

    /** 恢复上次会话。返回 true 表示恢复了文本。 */
    private boolean restoreSession() {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS_SESSION, MODE_PRIVATE);
            String text = sp.getString(K_TEXT, null);
            int rate = sp.getInt(K_RATE, 0);
            int volume = sp.getInt(K_VOLUME, 130);
            String voice = sp.getString(K_VOICE, null);
            String savedHash = sp.getString(K_TEXT_HASH, null);

            // 语速
            int p = (rate + 60) / 2;
            if (p < 0) p = 0; if (p > 60) p = 60;
            seekRate.setProgress(p);
            ratePercent = Math.max(-50, Math.min(50, rate));
            tvRate.setText((ratePercent >= 0 ? "+" : "") + ratePercent + "%");

            // 音量：0..200 直接对应百分比
            // 兼容旧格式：早期版本存的是 0~200（100=原始），新版是 -100~+100（0=原始）
            if (volume > 100) volume = volume - 100;
            volumePercent = Math.max(-100, Math.min(100, volume));
            seekVolume.setProgress(volumePercent + 100);
            tvVolume.setText(fmtVolume(volumePercent));

            restoredFromSession = true;

            // 音色（列表异步加载完再选）
            pendingVoiceRestore = voice;

            // 导入文件名与快照：重启后也要记得这份文本是从哪个 txt 来的，
            // 这样再生成时才能沿用原名，而不是退回时间戳。
            final String importName = sp.getString(K_IMPORT_NAME, null);
            final String importSnapshot = sp.getString(K_IMPORT_SNAPSHOT, null);
            importedFileName = importName;
            importedTextSnapshot = importSnapshot;
            if (importName != null) {
                log("INFO", "已恢复导入记录：源文件 " + importName + ".txt，快照 "
                    + (importSnapshot == null ? "缺失" : importSnapshot.length() + " 字"));
            }

            // 文本
            if (text != null && text.length() > 0) {
                restoringSession = true;
                etInput.setText(text);
                restoringSession = false;
                sessionTextHash = savedHash != null ? savedHash : textHash(text);
                return true;
            }
        } catch (Throwable t) {
            log("WARN", "恢复会话失败: " + t.getMessage());
        }
        return false;
    }

    /** 待恢复的音色名（音色列表异步加载，加载完再选）。 */
    private volatile String pendingVoiceRestore = null;
    /** 正在恢复会话（抑制文本监听里的联动逻辑）。 */
    private volatile boolean restoringSession = false;
    /** 是否已从会话恢复了设置（避免默认值覆盖）。 */
    private volatile boolean restoredFromSession = false;
    /** 当前文本的指纹，用来判断能否复用已生成的音频。 */
    private volatile String sessionTextHash = "";

    /** 按音色名在当前列表里找到并选中。 */
    private void applyPendingVoiceRestore() {
        final String target = pendingVoiceRestore;
        if (target == null) return;
        int idx = dynamicShortNames.indexOf(target);
        pendingVoiceRestore = null;
        if (idx < 0) return;
        selectedVoiceIdx = idx;
        final int fi = idx;
        spinnerVoice.post(new Runnable() {
            @Override public void run() {
                spinnerVoice.setSelection(fi, false);
                tvVoiceInfo.setText("完整名：" + target);
            }
        });
        log("INFO", "音色已恢复：" + target + " → 位置 " + idx);
    }

    // ======================= 已下载文件复用 =======================

    /** 当前音频（mergedAudioFile）对应的原文，播放前用来校验文本是否被改过。 */
    private volatile String audioSourceText = null;
    /** 当前音频是否有精确的 WordBoundary 映射（true=高亮准确，false=按比例估算）。 */
    private volatile boolean hasExactWordMap = false;
    /** 文本框当前显示的是「原文丢失」占位提示（点它能触发操作，不参与朗读）。 */
    private volatile boolean showingLostPlaceholder = false;
    /** 当前加载的音频在 Download/EdgeTTS/ 下的原始路径（缓存副本不算），用于写映射表。 */
    private volatile String loadedSourcePath = null;

    /** 占位提示文本。 */
    private static final String TEXT_LOST_HINT = "音频原文本已丢失";

    /** 上次下载的完整 mp3 路径（用于避免重复生成）。 */
    private volatile String lastDownloadedPath = null;
    /** 上次下载时的配置签名（文本指纹+音色+语速+音量），配置变了就不能复用。 */
    private volatile String lastDownloadedSignature = null;

    /** 生成唯一配置签名：文本 + 音色 + 语速 + 音量 全一致才算同一个产物。 */
    private String buildSignature(String text) {
        return textHash(text) + "|" + getSelectedShortName()
            + "|" + ratePercent + "|" + volumePercent;
    }

    /** 记录本次下载的产物路径和配置签名。 */
    private void saveDownloadRecord(String path, String signature) {
        lastDownloadedPath = path;
        lastDownloadedSignature = signature;
        try {
            getSharedPreferences(PREFS_SESSION, MODE_PRIVATE).edit()
                .putString("last_dl_path", path)
                .putString("last_dl_sig", signature)
                .apply();
            log("INFO", "已记录下载产物：" + path);
        } catch (Throwable ignored) {}
    }

    /** 启动时恢复上次下载记录（校验文件是否还在）。 */
    private void restoreDownloadRecord() {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS_SESSION, MODE_PRIVATE);
            String path = sp.getString("last_dl_path", null);
            String sig = sp.getString("last_dl_sig", null);
            if (path == null || sig == null) return;
            java.io.File f = new java.io.File(path);
            if (f.exists() && f.length() > 0) {
                lastDownloadedPath = path;
                lastDownloadedSignature = sig;
                log("INFO", "上次下载产物还在：" + path + "（" + (f.length() / 1024) + " KB）");
            } else {
                log("INFO", "上次下载的文件已不存在");
            }
        } catch (Throwable ignored) {}
    }

    /** 构建文本指纹：与 textHash 一致，单独包一层便于阅读。 */
    private String importKeyOf(String text) {
        if (text == null) return null;
        return textHash(text);
    }

    /**
     * 记录一次导入：文本指纹 → 标题（导入的 txt 文件名，不含后缀）。
     *
     * 只增不删。这样即便中途加载了别的音频、或文本改来改去，
     * 只要文本重新变成某一版导入过的原文，就能立刻认出该叫什么名字。
     * 上限 IMPORT_MAP_MAX 条，超出时按插入顺序淘汰最早的。
     */
    private void rememberImport(String title, String text) {
        if (title == null || title.isEmpty() || text == null || text.trim().isEmpty()) return;
        final String key = importKeyOf(text);
        if (key == null) return;
        try {
            SharedPreferences sp = getSharedPreferences(PREFS_IMPORT_MAP, MODE_PRIVATE);
            String existing = sp.getString(key, null);
            if (!title.equals(existing)) {
                SharedPreferences.Editor e = sp.edit();
                e.putString(key, title);
                // 记下插入顺序，用于超限淘汰
                String order = sp.getString(KEY_IMPORT_ORDER, "");
                if (order.indexOf(key) < 0) {
                    order = order.length() == 0 ? key : (order + "," + key);
                    // 超过上限就把最老的砍掉
                    String[] parts = order.split(",");
                    if (parts.length > IMPORT_MAP_MAX) {
                        StringBuilder nb = new StringBuilder();
                        int drop = parts.length - IMPORT_MAP_MAX;
                        for (int i = 0; i < parts.length; i++) {
                            if (i < drop) { e.remove(parts[i]); continue; }
                            if (nb.length() > 0) nb.append(',');
                            nb.append(parts[i]);
                        }
                        order = nb.toString();
                    }
                    e.putString(KEY_IMPORT_ORDER, order);
                }
                e.apply();
                log("INFO", "已登记导入标题：" + title + " ← 文本指纹 " + key.substring(0, 8));
            }
            // 同步更新「当前导入」状态
            importedFileName = title;
            importedTextSnapshot = text;
        } catch (Throwable t) {
            log("WARN", "登记导入标题失败: " + t.getMessage());
        }
    }

    /** 按文本内容查当初导入时的标题。命中返回标题，否则 null。 */
    private String lookupImportTitle(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        final String key = importKeyOf(text);
        if (key == null) return null;
        try {
            String title = getSharedPreferences(PREFS_IMPORT_MAP, MODE_PRIVATE)
                .getString(key, null);
            if (title != null && !title.isEmpty()) return title;
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * 从音频库加载音频后，把「当前文档身份」同步成这份音频自己的名字。
     *
     * 为什么必须做：否则会出现这种情况——
     *   导入《三体》→ 生成 三体.mp3 → 从音频库加载《凡人》的音频
     *   → 文本框变成凡人的内容，但 importedFileName 还是「三体」
     *   → 点生成时会用「三体」这个名字，撞上 三体.mp3，弹窗要求删除
     *   → 用户本想给凡人另存，结果把三体删了。
     *
     * @param audioPath 被加载的 mp3 路径
     * @param loadedText 映射表里的原文（可能为 null）
     */
    private void adoptDocumentIdentity(String audioPath, String loadedText) {
        if (audioPath == null) return;
        String fileName = new File(audioPath).getName();
        String stem = fileName;
        int dot = stem.toLowerCase(Locale.US).lastIndexOf(".mp3");
        if (dot > 0) stem = stem.substring(0, dot);
        if (stem.isEmpty()) return;
        // 时间戳名的音频没有「文档名」意义，当作无导入记录
        if (isTimestampName(stem)) {
            importedFileName = null;
            importedTextSnapshot = null;
            log("INFO", "加载的音频是时间戳名，清空当前导入身份");
            return;
        }
        importedFileName = stem;
        importedTextSnapshot = loadedText;
        if (loadedText != null && loadedText.trim().length() > 0) {
            rememberImport(stem, loadedText);
        }
        log("INFO", "当前文档身份已切换为《" + stem + "》");
    }

    /**
     * 老数据迁移：早期版本只存了「当前的导入名 + 快照」这一对，
     * 启动时把它们补进映射表，这样老用户的记录也能用新逻辑查到。
     */
    private void migrateLegacyImportRecord() {
        try {
            if (importedFileName == null || importedFileName.isEmpty()
                || importedTextSnapshot == null || importedTextSnapshot.trim().isEmpty()) {
                return;
            }
            String key = importKeyOf(importedTextSnapshot);
            SharedPreferences sp = getSharedPreferences(PREFS_IMPORT_MAP, MODE_PRIVATE);
            if (key != null && sp.getString(key, null) == null) {
                rememberImport(importedFileName, importedTextSnapshot);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 决定这次产物该叫什么名字（不含 .mp3）。
     *
     * 规则很简单：只要是导入的文档，文件名就固定沿用导入时的名字，
     * 不管输入框里的文字后来改成什么样——改了字仍然是同一份文档，名字不该变。
     * 只有完全没有导入记录（纯手输文本）才用时间戳命名。
     *
     * 这一点很关键：如果改字后名字退回时间戳，
     * 「文件名」这个维度就永远比不上，旧文件也就拦不住了。
     */
    private String buildOutputBaseName(String currentText) {
        if (importedFileName != null && !importedFileName.isEmpty()) {
            return importedFileName;
        }
        // 兜底：会话里的导入名可能丢了，但映射表里还留着这份文本对应的标题
        final String byMap = lookupImportTitle(currentText);
        if (byMap != null && !byMap.isEmpty()) return byMap;

        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    /** 判断是不是「yyyyMMdd_HHmmss」形式的时间戳名。 */
    private static boolean isTimestampName(String name) {
        if (name == null) return true;
        return name.matches("\\d{8}_\\d{6}");
    }

    /** Download/EdgeTTS 目录。 */
    private static File edgeTtsDir() {
        return new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS), "EdgeTTS");
    }

    /**
     * 从 .ttsmap 首行读出文本指纹。
     * 首行格式：时长|文本长度|文本指纹|原文Base64
     * @return 文本指纹字符串，读不到返回 null
     */
    private static String readMapTextHash(File mapFile) {
        if (mapFile == null || !mapFile.exists() || mapFile.length() <= 0) return null;
        java.io.BufferedReader br = null;
        try {
            br = new java.io.BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(mapFile), "UTF-8"));
            String head = br.readLine();
            if (head == null) return null;
            String[] hp = head.split("\\|", -1);
            if (hp.length < 3) return null;
            String h = hp[2];
            return (h == null || h.trim().isEmpty()) ? null : h.trim();
        } catch (Throwable t) {
            return null;
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 生成前的冲突检查结果。
     * 规则：只要过去生成的产物里有「同名」或「同内容」，都必须先删旧的才能生成新的。
     */
    static class GenConflict {
        /** 冲突的 mp3 绝对路径。 */
        String mp3Path;
        /** 与当前意图的关系。 */
        boolean sameName;
        boolean sameContent;
        /** 历史文件的文本字数（读不到为 0）。 */
        int oldTextLen;
        String oldTextHash;
        /** 是否弹窗确认过、准备覆盖。 */
        boolean approved;

        String describe() {
            StringBuilder sb = new StringBuilder();
            if (sameName) sb.append("同名");
            if (sameName && sameContent) sb.append("且同内容");
            if (!sameName && sameContent) sb.append("同内容但不同名");
            return sb.toString();
        }
    }

    /**
     * 扫描 Download/EdgeTTS/ 下所有已生成产物，找出与本次生成冲突的那一个。
     *
     * 冲突定义（任意一条命中即冲突）：
     *   1. 文件名相同（覆盖 baseName 对应的 mp3）
     *   2. 文本指纹相同（内容一样的产物已经存在，只是名字不同）
     *
     * @param baseName 本次要用的文件名（不含 .mp3）；时间戳名返回 null（天然唯一）
     * @param currentText 当前待生成的文本
     * @return 冲突信息；无冲突返回 null
     */
    private GenConflict findGenerationConflict(String baseName, String currentText) {
        final String curHash = textHash(currentText);
        final boolean isTs = isTimestampName(baseName);

        // 1. 先看同名文件
        //    buildOutputBaseName() 里只要还有导入记录就一定沿用原名，
        //    所以哪怕改了字，名字仍是《三体》，这里照样能命中旧产物。
        GenConflict byName = null;
        if (!isTs) {
            File same = new File(edgeTtsDir(), baseName + ".mp3");
            if (same.exists() && same.length() > 0) {
                byName = new GenConflict();
                byName.mp3Path = same.getAbsolutePath();
                byName.sameName = true;
                File mf = new File(mapPathFor(byName.mp3Path));
                byName.oldTextHash = readMapTextHash(mf);
                byName.sameContent = (byName.oldTextHash != null
                    && byName.oldTextHash.equals(curHash));
                byName.oldTextLen = readMapTextLen(mf);
            }
        }

        // 2. 再扫全目录找同内容（不同名）的产物
        GenConflict byContent = null;
        File dir = edgeTtsDir();
        File[] fs = null;
        try { fs = dir.listFiles(); } catch (Throwable ignored) {}
        if (fs != null) {
            for (File f : fs) {
                if (f == null || !f.isFile()) continue;
                String n = f.getName();
                if (!n.toLowerCase(Locale.US).endsWith(".mp3")) continue;
                if (f.length() <= 0) continue;
                // 同名的那份已经查过了，跳过避免重复
                if (byName != null && f.getAbsolutePath().equals(byName.mp3Path)) continue;

                File mf = new File(mapPathFor(f.getAbsolutePath()));
                String h = readMapTextHash(mf);
                if (h == null || !h.equals(curHash)) continue;

                byContent = new GenConflict();
                byContent.mp3Path = f.getAbsolutePath();
                byContent.sameContent = true;
                byContent.oldTextHash = h;
                byContent.oldTextLen = readMapTextLen(mf);
                break;
            }
        }
        if (fs == null) {
            log("INFO", "目录读不到，跳过同内容扫描（可能缺所有文件访问权限）");
        }

        // 3. 同名优先（同一个物理文件，语义更直接）
        if (byName != null) return byName;
        return byContent;
    }

    /** 从 .ttsmap 首行读出文本长度（第2段）。 */
    private static int readMapTextLen(File mapFile) {
        if (mapFile == null || !mapFile.exists() || mapFile.length() <= 0) return 0;
        java.io.BufferedReader br = null;
        try {
            br = new java.io.BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(mapFile), "UTF-8"));
            String head = br.readLine();
            if (head == null) return 0;
            String[] hp = head.split("\\|", -1);
            if (hp.length < 2) return 0;
            return (int) parseLongSafe(hp[1], 0);
        } catch (Throwable t) {
            return 0;
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 遇到冲突时的处理。
     *
     * 两种情况分开走：
     *   1. 同名 + 同内容 → 文件本来就对了，弹窗提示「已经生成过了」，直接加载复用，
     *      不删除任何东西。
     *   2. 其余（同名不同内容 / 不同名但同内容）→ 必须删掉旧的才能生成新的，
     *      弹窗明确列出会删什么，用户确认后删除并继续。
     */
    private void showConflictDialogAndProceed(final GenConflict c,
                                              final String currentText,
                                              final Runnable onProceed) {
        // ===== 情况1：同名且同内容 → 已经生成过了，直接复用 =====
        if (c.sameName && c.sameContent) {
            final String reusedPath = c.mp3Path;
            final File reusedFile = new File(reusedPath);
            log("INFO", "同名且同内容，直接复用已有产物：" + reusedPath);
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    tvStatus.setText("该文件已经生成过了 ✓  直接加载");
                }
            });
            showConfirmDialog(
                "已经生成过了",
                "这个文件之前已经生成过，内容和现在完全一样：\n"
                + "  文件      " + reusedFile.getName() + "\n"
                + (c.oldTextLen > 0
                    ? "  内容字数  " + c.oldTextLen + " 字\n" : "")
                + (reusedFile.exists()
                    ? "  文件大小  " + humanSize(reusedFile.length()) + "\n" : "")
                + "\n不需要重新生成，直接打开这个文件即可。",
                "重新生成",              // 左：强行走删除重建流程
                new Runnable() {
                    @Override public void run() {
                        // 用户坚持要重新生成 → 走删除流程
                        confirmDeleteAndRegenerate(c, currentText, onProceed);
                    }
                },
                "直接打开",              // 右：复用
                new Runnable() {
                    @Override public void run() {
                        loadDownloadedAudio(reusedPath, reusedPath);
                    }
                });
            return;
        }

        // ===== 情况2：必须删旧的 =====
        confirmDeleteAndRegenerate(c, currentText, onProceed);
    }

    /** 同名不同内容 / 不同名但同内容：弹窗确认后删除旧产物再生成。 */
    private void confirmDeleteAndRegenerate(final GenConflict c,
                                            final String currentText,
                                            final Runnable onProceed) {
        final File mp3 = new File(c.mp3Path);
        final File map = new File(mapPathFor(c.mp3Path));
        final String name = mp3.getName();

        StringBuilder sb = new StringBuilder();
        if (c.sameName) {
            sb.append("已经有一个同名文件，但内容不一样：\n");
            sb.append("  旧文件    ").append(name).append("\n");
            if (c.oldTextLen > 0) sb.append("  旧内容    ").append(c.oldTextLen).append(" 字\n");
            sb.append("  当前内容  ").append(currentText.length()).append(" 字\n");
            sb.append("\n要继续生成，必须先删除旧的那一份。");
        } else {
            sb.append("这段内容之前已经生成过了，只是文件名不同：\n");
            sb.append("  已有文件  ").append(name).append("\n");
            if (c.oldTextLen > 0) sb.append("  内容字数  ").append(c.oldTextLen).append(" 字\n");
            sb.append("\n要继续生成新的，必须先删除这一份。");
        }
        sb.append("\n将要删除：\n");
        sb.append("  ✓ 本地音频      ").append(name);
        if (mp3.exists()) sb.append("（").append(humanSize(mp3.length())).append("）");
        sb.append("\n  ✓ 本地映射表    ").append(map.getName());
        if (map.exists()) sb.append("（").append(humanSize(map.length())).append("）");
        sb.append("\n  ✓ 云端映射表    （按音频指纹）");
        sb.append("\n删除后不可恢复。");

        showConfirmDialog(
            "需要先删除旧文件",
            sb.toString(),
            "取消",
            null,
            "删除并继续生成",
            new Runnable() {
                @Override public void run() {
                    // 后台删除，避免卡 UI
                    new Thread(new Runnable() {
                        @Override public void run() {
                            boolean ok = deleteGeneratedOutput(c.mp3Path);
                            final boolean fOk = ok;
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (!fOk) {
                                        tvStatus.setText("删除旧文件失败，已取消生成");
                                        Toast.makeText(MainActivity.this,
                                            "旧文件删除失败，请检查「所有文件访问」权限",
                                            Toast.LENGTH_LONG).show();
                                        return;
                                    }
                                    log("INFO", "旧产物已删除，继续生成：" + name);
                                    onProceed.run();
                                }
                            });
                        }
                    }, "tts-delete-conflict").start();
                }
            });
    }

    /**
     * 删除一份已生成的产物：mp3 + 同名 .ttsmap + 云端记录。
     * 关键顺序：先在文件还在时算出 md5，再删文件，最后用 md5 删云端。
     *
     * @return 是否成功删除本地 mp3
     */
    private boolean deleteGeneratedOutput(final String mp3Path) {
        if (mp3Path == null) return false;
        final File mp3 = new File(mp3Path);
        final File map = new File(mapPathFor(mp3Path));

        // 1. 先算指纹（文件删了就再也算不出来）
        final String md5 = audioMd5Of(mp3Path);

        // 2. 删本地 mp3
        boolean mp3Deleted = false;
        try {
            if (mp3.exists()) mp3Deleted = mp3.delete();
            else mp3Deleted = true;   // 本来就不存在，视为已达成
        } catch (Throwable t) {
            log("WARN", "删除 mp3 失败: " + t.getMessage());
        }
        if (!mp3Deleted) {
            log("WARN", "mp3 删除失败，放弃后续清理：" + mp3Path);
            return false;
        }

        // 3. 删映射表
        try {
            if (map.exists() && map.delete()) {
                log("INFO", "映射表已删除：" + map.getAbsolutePath());
            }
        } catch (Throwable t) {
            log("WARN", "删除映射表失败: " + t.getMessage());
        }

        // 4. 删云端记录
        if (md5 != null) {
            try {
                MapCloud.delete(MainActivity.this, md5, true);
                log("INFO", "云端记录已删除：" + md5);
            } catch (Throwable t) {
                log("WARN", "删除云端记录失败: " + t.getMessage());
            }
        }
        log("INFO", "产物已删除：" + mp3Path);
        return true;
    }

    /**
     * 记录本次产物：既按路径记一份（旧的复用逻辑用），
     * 也把导入名/快照固化下来，保证重启后还能认定它是「导入文件」。
     */
    private void rememberOutput(String path, String text) {
        saveDownloadRecord(path, buildSignature(text));
        try {
            SharedPreferences.Editor e = getSharedPreferences(PREFS_SESSION, MODE_PRIVATE).edit();
            e.putString(K_IMPORT_NAME, importedFileName);
            e.putString(K_IMPORT_SNAPSHOT, importedTextSnapshot);
            e.apply();
        } catch (Throwable ignored) {}
    }

    // ======================= 音频库（列出已生成的 mp3 供选择） =======================

    /** 音频库里的一条记录。 */
    static class AudioEntry {
        String name;            // 文件名
        File file;              // 文件引用（可能为 null）
        android.net.Uri uri;    // MediaStore URI（file 为 null 时用）
        android.net.Uri deleteUri;  // 删除用的 MediaStore URI（有它才能走 MediaStore 删）
        long size;
        long date;
        AudioEntry(String n) { name = n; }
        /** 绝对路径，用于定位 .ttsmap；取不到返回 null。 */
        String absPath() {
            if (file != null) return file.getAbsolutePath();
            return null;
        }
    }

    /**
     * 扫描 Download/EdgeTTS/ 下的所有 mp3。
     *
     * Android 11+ 分区存储下，直接 new File(...).listFiles() 会因为没权限返回 null，
     * MediaStore.Audio 也查不到（那些文件属于 Downloads 表）。
     * 所以这里三路一起扫，哪路能拿到就用哪路：
     *   1) MediaStore.Downloads  ── 主路（Android 10+ 写入就在这里）
     *   2) MediaStore.Files 过滤 ── 部分机型 Downloads 表查不全
     *   3) 直接读文件目录        ── Android 9 及以下 / 有全盘权限时有效
     */
    private List<AudioEntry> scanAudioLibrary() {
        List<AudioEntry> all = new ArrayList<AudioEntry>();
        java.util.Set<String> seen = new java.util.HashSet<String>();

        int n1 = scanViaDownloads(all, seen);
        int n2 = scanViaFiles(all, seen);
        int n3 = scanViaDirectory(all, seen);
        log("INFO", "音频库扫描：Downloads表 " + n1 + " 个，Files表 " + n2 + " 个，目录 " + n3 + " 个");

        // 按修改时间倒序（最新的在前）
        java.util.Collections.sort(all, new java.util.Comparator<AudioEntry>() {
            @Override public int compare(AudioEntry a, AudioEntry b) {
                return Long.compare(b.date, a.date);
            }
        });
        return all;
    }

    /** 路1：MediaStore.Downloads（Android 10+ 最可靠）。 */
    private int scanViaDownloads(List<AudioEntry> out, java.util.Set<String> seen) {
        if (Build.VERSION.SDK_INT < 29) return 0;
        int cnt = 0;
        android.database.Cursor cur = null;
        try {
            android.net.Uri collection = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String[] proj = new String[]{
                android.provider.MediaStore.Downloads._ID,
                android.provider.MediaStore.Downloads.DISPLAY_NAME,
                android.provider.MediaStore.Downloads.SIZE,
                android.provider.MediaStore.Downloads.DATE_MODIFIED,
                android.provider.MediaStore.Downloads.RELATIVE_PATH
            };
            cur = getContentResolver().query(collection, proj, null, null,
                android.provider.MediaStore.Downloads.DATE_MODIFIED + " DESC");
            if (cur == null) return 0;
            int iName = cur.getColumnIndex(android.provider.MediaStore.Downloads.DISPLAY_NAME);
            int iSize = cur.getColumnIndex(android.provider.MediaStore.Downloads.SIZE);
            int iDate = cur.getColumnIndex(android.provider.MediaStore.Downloads.DATE_MODIFIED);
            int iPath = cur.getColumnIndex(android.provider.MediaStore.Downloads.RELATIVE_PATH);
            int iId   = cur.getColumnIndex(android.provider.MediaStore.Downloads._ID);

            while (cur.moveToNext()) {
                String name = iName >= 0 ? cur.getString(iName) : null;
                if (name == null) continue;
                if (!name.toLowerCase(Locale.US).endsWith(".mp3")) continue;
                String rel = iPath >= 0 ? cur.getString(iPath) : "";
                if (rel == null || !rel.contains("EdgeTTS")) continue;

                String key = name.toLowerCase(Locale.US);
                if (!seen.add(key)) continue;

                AudioEntry e = new AudioEntry(name);
                e.size = iSize >= 0 ? cur.getLong(iSize) : 0;
                e.date = (iDate >= 0 ? cur.getLong(iDate) * 1000L : 0);
                // 试着拼出真实路径（读映射表需要）
                e.file = guessFileInEdgeTtsDir(name);
                if (iId >= 0) {
                    android.net.Uri itemUri = android.content.ContentUris.withAppendedId(
                        collection, cur.getLong(iId));
                    e.deleteUri = itemUri;
                    if (e.file == null) e.uri = itemUri;
                }
                out.add(e);
                cnt++;
            }
        } catch (Throwable t) {
            log("WARN", "Downloads 表扫描失败: " + t.getMessage());
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return cnt;
    }

    /** 路2：MediaStore.Files 全表扫，按路径过滤（兜底）。 */
    private int scanViaFiles(List<AudioEntry> out, java.util.Set<String> seen) {
        int cnt = 0;
        android.database.Cursor cur = null;
        try {
            android.net.Uri collection = android.provider.MediaStore.Files.getContentUri("external");
            String[] proj = new String[]{
                android.provider.MediaStore.Files.FileColumns._ID,
                android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME,
                android.provider.MediaStore.Files.FileColumns.SIZE,
                android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED,
                android.provider.MediaStore.Files.FileColumns.DATA
            };
            cur = getContentResolver().query(collection, proj, null, null,
                android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC");
            if (cur == null) return 0;
            int iName = cur.getColumnIndex(android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME);
            int iSize = cur.getColumnIndex(android.provider.MediaStore.Files.FileColumns.SIZE);
            int iDate = cur.getColumnIndex(android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED);
            int iData = cur.getColumnIndex(android.provider.MediaStore.Files.FileColumns.DATA);

            while (cur.moveToNext()) {
                String data = iData >= 0 ? cur.getString(iData) : null;
                if (data == null || !data.contains("/EdgeTTS/")) continue;
                if (!data.toLowerCase(Locale.US).endsWith(".mp3")) continue;
                String name = iName >= 0 ? cur.getString(iName) : new File(data).getName();
                if (name == null) continue;

                String key = name.toLowerCase(Locale.US);
                if (!seen.add(key)) continue;

                AudioEntry e = new AudioEntry(name);
                e.size = iSize >= 0 ? cur.getLong(iSize) : 0;
                e.date = (iDate >= 0 ? cur.getLong(iDate) * 1000L : 0);
                File f = new File(data);
                e.file = f.exists() ? f : guessFileInEdgeTtsDir(name);
                int iId = cur.getColumnIndex(
                    android.provider.MediaStore.Files.FileColumns._ID);
                if (iId >= 0) {
                    e.deleteUri = android.content.ContentUris.withAppendedId(
                        collection, cur.getLong(iId));
                }
                out.add(e);
                cnt++;
            }
        } catch (Throwable t) {
            log("WARN", "Files 表扫描失败: " + t.getMessage());
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return cnt;
    }

    /** 路3：直接读目录（Android 9 及以下，或有全盘权限时有效）。 */
    private int scanViaDirectory(List<AudioEntry> out, java.util.Set<String> seen) {
        int cnt = 0;
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "EdgeTTS");
            if (!dir.isDirectory()) return 0;
            File[] fs = dir.listFiles();
            if (fs == null) {
                log("INFO", "目录读不到（分区存储限制），已跳过");
                return 0;
            }
            for (File f : fs) {
                if (!f.isFile()) continue;
                String n = f.getName().toLowerCase(Locale.US);
                if (!n.endsWith(".mp3")) continue;
                if (f.length() <= 0) continue;

                String key = f.getName().toLowerCase(Locale.US);
                if (!seen.add(key)) continue;

                AudioEntry e = new AudioEntry(f.getName());
                e.file = f;
                e.size = f.length();
                e.date = f.lastModified();
                out.add(e);
                cnt++;
            }
        } catch (Throwable t) {
            log("WARN", "目录扫描失败: " + t.getMessage());
        }
        return cnt;
    }

    /** 按文件名拼出 Download/EdgeTTS/xxx.mp3 的绝对路径，文件存在才返回。 */
    /**
     * 按标准公共下载目录拼出真实路径（不检查是否存在）。
     * 用于只有 MediaStore URI、拿不到绝对路径的场景：
     * 映射表要写到这个位置，下次才可能被 mapPathFor() 直接命中。
     */
    private static String guessRealPath(String fileName) {
        if (fileName == null || fileName.length() == 0) return null;
        try {
            File f = new File(new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "EdgeTTS"), fileName);
            return f.getAbsolutePath();
        } catch (Throwable t) {
            return null;
        }
    }

    private static File guessFileInEdgeTtsDir(String fileName) {
        try {
            File f = new File(new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "EdgeTTS"), fileName);
            return f.exists() ? f : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把字节数变成人类可读的大小。 */
    private static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** 把时间戳变成 "MM-dd HH:mm"。 */
    private static String humanTime(long ms) {
        if (ms <= 0) return "";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    /**
     * 把当前音量应用到播放器（实时生效，0~200% 全范围可调）。
     *
     * 原理：生成音频时 SSML 固定用 +100% 合成（即 200% 实际音量），
     * 所以 mp3 本身就是「满音量」版本。播放时只需按比例衰减：
     *
     *   用户想要 200% → gain 1.0（原样播放，就是满音量）
     *   用户想要 130% → gain 0.65
     *   用户想要 100% → gain 0.5
     *   用户想要  50% → gain 0.25
     *
     * gain = 目标音量 / 200，因此整个 0~200% 区间都能实时调节。
     */
    private void applyVolumeToPlayer() {
        if (mediaPlayer == null) return;
        try {
            // 音频是按 +100%（最大）合成的，播放时按比例衰减：
            //   用户 +100 → gain 1.00（原样，最大）
            //   用户    0 → gain 0.50（原始音量）
            //   用户 -100 → gain 0.00（静音）
            float gain = Math.max(0f, Math.min(1f, (volumePercent + 100) / 200f));
            mediaPlayer.setVolume(gain, gain);
            log("INFO", "音量 " + fmtVolume(volumePercent)
                + " → gain " + String.format(Locale.US, "%.2f", gain));
        } catch (Throwable t) {
            log("WARN", "设置播放音量失败: " + t.getMessage());
        }
    }

    /** 把 -100~+100 格式化成像 "+30%" 这样的显示文本。 */
    private static String fmtVolume(int v) {
        return (v >= 0 ? "+" : "") + v + "%";
    }

    /** 打开音频库前确保有文件权限。 */
    private void ensureAudioPermissionThen(Runnable action) {
        runWithFileAccess("打开音频库", action);
    }

    /** 打开音频库对话框。 */
    private void showAudioLibrary() {
        ensureAudioPermissionThen(new Runnable() {
            @Override public void run() { showAudioLibraryNow(); }
        });
    }

    /** 真正打开音频库对话框。 */
    private void showAudioLibraryNow() {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        android.view.View root = getLayoutInflater().inflate(R.layout.dialog_audio_library, null);
        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);

        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.62f);
            win.setLayout(w, h);
        }

        final TextView tvCount  = (TextView) root.findViewById(R.id.tvLibCount);
        final TextView tvLoad   = (TextView) root.findViewById(R.id.tvLibLoading);
        final TextView tvEmpty  = (TextView) root.findViewById(R.id.tvLibEmpty);
        final android.widget.ScrollView sv = (android.widget.ScrollView) root.findViewById(R.id.svLibList);
        final LinearLayout ll   = (LinearLayout) root.findViewById(R.id.llLibItems);

        root.findViewById(R.id.tvLibClose).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });

        dialog.show();

        // 后台扫描，避免卡 UI
        new Thread(new Runnable() {
            @Override public void run() {
                final List<AudioEntry> list = scanAudioLibrary();
                log("INFO", "音频库扫描完成，共 " + list.size() + " 个文件");
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        tvLoad.setVisibility(View.GONE);
                        if (list.isEmpty()) {
                            tvEmpty.setVisibility(View.VISIBLE);
                            tvCount.setText("");
                            return;
                        }
                        tvCount.setText("共 " + list.size() + " 个");
                        sv.setVisibility(View.VISIBLE);
                        ll.removeAllViews();

                        float dens = getResources().getDisplayMetrics().density;
                        for (int i = 0; i < list.size(); i++) {
                            final AudioEntry e = list.get(i);

                            // 外层横向：左边信息（可点播放），右边删除按钮
                            LinearLayout wrap = new LinearLayout(MainActivity.this);
                            wrap.setOrientation(LinearLayout.HORIZONTAL);
                            wrap.setBackgroundResource(R.drawable.bg_dialog_item);
                            wrap.setGravity(android.view.Gravity.CENTER_VERTICAL);

                            LinearLayout row = new LinearLayout(MainActivity.this);
                            row.setOrientation(LinearLayout.VERTICAL);
                            row.setPadding((int)(16*dens), (int)(11*dens), (int)(8*dens), (int)(11*dens));
                            row.setLayoutParams(new LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                            // 文件名
                            TextView tvName = new TextView(MainActivity.this);
                            tvName.setText(e.name);
                            tvName.setTextSize(14);
                            tvName.setTextColor(getResources().getColor(R.color.textMain));
                            tvName.setMaxLines(1);
                            tvName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                            row.addView(tvName);

                            // 大小 + 时间
                            TextView tvMeta = new TextView(MainActivity.this);
                            String meta = humanSize(e.size);
                            String tm = humanTime(e.date);
                            if (tm.length() > 0) meta += "  ·  " + tm;
                            tvMeta.setText(meta);
                            tvMeta.setTextSize(11);
                            tvMeta.setTextColor(getResources().getColor(R.color.textSub));
                            tvMeta.setPadding(0, (int)(3*dens), 0, 0);
                            row.addView(tvMeta);

                            row.setClickable(true);
                            row.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    dialog.dismiss();
                                    loadAudioEntry(e);
                                }
                            });
                            wrap.addView(row);

                            // 删除按钮
                            TextView tvDel = new TextView(MainActivity.this);
                            tvDel.setText("删除");
                            tvDel.setTextSize(12);
                            tvDel.setTextColor(0xFFC62828);
                            tvDel.setPadding((int)(12*dens), (int)(10*dens), (int)(16*dens), (int)(10*dens));
                            tvDel.setClickable(true);
                            final AudioEntry entryForDel = e;
                            tvDel.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    confirmDeleteAudio(entryForDel, new Runnable() {
                                        @Override public void run() {
                                            // 删掉后刷新列表
                                            dialog.dismiss();
                                            showAudioLibraryNow();
                                        }
                                    });
                                }
                            });
                            wrap.addView(tvDel);

                            ll.addView(wrap);

                            // 分隔线
                            if (i < list.size() - 1) {
                                View line = new View(MainActivity.this);
                                line.setLayoutParams(new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT, 1));
                                line.setBackgroundColor(getResources().getColor(R.color.divider));
                                ll.addView(line);
                            }
                        }
                    }
                });
            }
        }, "EdgeTTS-scanLib").start();
    }

    /**
     * 把映射表内容写到 Download/EdgeTTS/ 下，位置和 .mp3 一致。
     *
     * 目标：下次加载这份音频时，mapPathFor() 能直接在本地找到它，
     *       不需要再联网从云端拉一次。
     *
     * 写法参照 saveBytesToDownload（已在本机验证可用）：
     *   1. 先试 Environment 绝对路径直接写（Android 9 及部分机型可行）
     *   2. 不行走 MediaStore.Downloads（Android 10+ 分区存储）
     */
    private boolean writeMapToPublicDir(File target, String content) {
        if (target == null || content == null) return false;
        byte[] data;
        try {
            data = content.getBytes("UTF-8");
        } catch (Throwable t) {
            return false;
        }
        String fileName = target.getName();

        // === 方式1：Environment 绝对路径 ===
        try {
            File base = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
            File dir = new File(base, "EdgeTTS");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, fileName);
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(data);
            fos.close();
            if (out.exists() && out.length() > 0) {
                log("INFO", "映射表已写入本地：" + out.getAbsolutePath()
                    + "（" + out.length() + " 字节）");
                return true;
            }
        } catch (Throwable t) {
            log("WARN", "Environment 写映射表失败：" + t.getClass().getSimpleName()
                + " " + t.getMessage() + " — fallback MediaStore");
        }

        // === 方式2：MediaStore ===
        try {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/EdgeTTS");
                values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
            }

            android.net.Uri collection = (Build.VERSION.SDK_INT >= 29)
                ? android.provider.MediaStore.Downloads.getContentUri(
                    android.provider.MediaStore.VOLUME_EXTERNAL)
                : android.provider.MediaStore.Files.getContentUri("external");

            // 已存在同名就更新，否则新建
            android.net.Uri itemUri = null;
            if (Build.VERSION.SDK_INT >= 29) {
                android.database.Cursor cur = getContentResolver().query(collection,
                    new String[]{android.provider.MediaStore.MediaColumns._ID},
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                        + android.provider.MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                    new String[]{fileName, Environment.DIRECTORY_DOWNLOADS + "/EdgeTTS"},
                    null);
                if (cur != null) {
                    try {
                        if (cur.moveToFirst()) {
                            itemUri = android.content.ContentUris.withAppendedId(
                                collection, cur.getLong(0));
                        }
                    } finally { cur.close(); }
                }
            }
            if (itemUri == null) {
                itemUri = getContentResolver().insert(collection, values);
            }
            if (itemUri == null) {
                log("WARN", "MediaStore insert 返回 null");
                return false;
            }

            java.io.OutputStream os = getContentResolver().openOutputStream(itemUri, "wt");
            if (os == null) {
                log("WARN", "MediaStore openOutputStream 返回 null");
                return false;
            }
            try {
                os.write(data);
                os.flush();
            } finally { os.close(); }

            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues done = new android.content.ContentValues();
                done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(itemUri, done, null, null);
            }
            log("INFO", "映射表已写入本地（MediaStore）：Download/EdgeTTS/" + fileName
                + "（" + data.length + " 字节）");
            return true;
        } catch (Throwable t) {
            log("WARN", "MediaStore 写映射表失败: " + t.getMessage());
        }
        return false;
    }

    // ======================= 云端映射表同步 =======================

    private static final String PREFS_MD5 = "tts_audio_md5";

    /** 记住某个音频文件的 MD5（key=绝对路径）。 */
    private void saveAudioMd5(String audioPath, String md5) {
        try {
            if (audioPath == null || md5 == null) return;
            getSharedPreferences(PREFS_MD5, MODE_PRIVATE).edit()
                .putString(audioPath, md5).apply();
        } catch (Throwable ignored) {}
    }

    /** 取某音频文件的 MD5：先查本地记录，没有就算（并缓存）。 */
    private String audioMd5Of(String audioPath) {
        if (audioPath == null) return null;
        try {
            String cached = getSharedPreferences(PREFS_MD5, MODE_PRIVATE)
                .getString(audioPath, null);
            if (cached != null) return cached;
        } catch (Throwable ignored) {}
        File f = new File(audioPath);
        String md5 = MapCloud.fileMd5(f);
        if (md5 != null) saveAudioMd5(audioPath, md5);
        return md5;
    }

    /** 正在检查删除目标时，禁止再次点击删除按钮。 */
    private volatile boolean checkingDelete = false;

    /**
     * 弹出「删除这个音频」确认框，确认后删 mp3 + 同名 .ttsmap。
     * 整个过程在同一个对话框内完成：先显示检查中动画，查完后替换为结果。
     */
    private void confirmDeleteAudio(final AudioEntry e, final Runnable onDeleted) {
        // 防重复点击：如果正在检查，直接忽略
        if (checkingDelete) {
            log("INFO", "删除检查进行中，忽略重复点击");
            return;
        }
        checkingDelete = true;

        final String mp = (e.file != null) ? e.file.getAbsolutePath() : guessRealPath(e.name);
        final boolean mp3Exists = (mp != null) && new File(mp).exists();
        final File mapFile = (mp != null) ? new File(mapPathFor(mp)) : null;
        final boolean mapExists = (mapFile != null) && mapFile.exists();
        final long mapSize = mapExists ? mapFile.length() : 0;

        final float dens = getResources().getDisplayMetrics().density;

        // 创建对话框：先显示加载态
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        root.setPadding(0, (int)(16*dens), 0, 0);

        // 标题
        final TextView tvTitle = new TextView(this);
        tvTitle.setText("正在检查文件");
        tvTitle.setTextSize(16);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setTextColor(getResources().getColor(R.color.textMain));
        tvTitle.setPadding((int)(18*dens), 0, (int)(18*dens), (int)(10*dens));
        root.addView(tvTitle);

        // 分隔线
        View l1 = new View(this);
        l1.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1));
        l1.setBackgroundColor(getResources().getColor(R.color.divider));
        root.addView(l1);

        // 正文（先显示动态省略号）
        final TextView tvMsg = new TextView(this);
        tvMsg.setText("正在检查文件");
        tvMsg.setTextSize(13);
        tvMsg.setTextColor(getResources().getColor(R.color.textSub));
        tvMsg.setLineSpacing(0, 1.3f);
        tvMsg.setPadding((int)(18*dens), (int)(14*dens), (int)(18*dens), (int)(16*dens));
        root.addView(tvMsg);

        // 分隔线
        View l2 = new View(this);
        l2.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1));
        l2.setBackgroundColor(getResources().getColor(R.color.divider));
        root.addView(l2);

        // 按钮行（加载态先隐藏）
        final LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setVisibility(View.GONE);
        root.addView(btnRow);

        final TextView tvCancel = new TextView(this);
        tvCancel.setText("取消");
        tvCancel.setTextSize(15);
        tvCancel.setGravity(android.view.Gravity.CENTER);
        tvCancel.setTextColor(getResources().getColor(R.color.textSub));
        tvCancel.setPadding(0, (int)(14*dens), 0, (int)(14*dens));
        tvCancel.setBackgroundResource(R.drawable.bg_dialog_item);
        tvCancel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        tvCancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                checkingDelete = false;
                stopDeleteCheckAnimation();
                dialog.dismiss();
            }
        });
        btnRow.addView(tvCancel);

        final View vLine = new View(this);
        vLine.setLayoutParams(new LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT));
        vLine.setBackgroundColor(getResources().getColor(R.color.divider));
        btnRow.addView(vLine);

        final TextView tvOk = new TextView(this);
        tvOk.setText("删除");
        tvOk.setTextSize(15);
        tvOk.setGravity(android.view.Gravity.CENTER);
        tvOk.setTextColor(0xFF2E7D32);
        tvOk.setPadding(0, (int)(14*dens), 0, (int)(14*dens));
        tvOk.setBackgroundResource(R.drawable.bg_dialog_item);
        tvOk.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        btnRow.addView(tvOk);

        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);
            win.setLayout(w, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();

        // 启动省略号动画（在对话框内闪烁）
        final int[] step = {0};
        animRunnable = new Runnable() {
            @Override public void run() {
                if (!checkingDelete) { stopDeleteCheckAnimation(); return; }
                step[0] = (step[0] + 1) % ANIM_DOTS.length;
                tvMsg.setText("正在检查文件" + ANIM_DOTS[step[0]]);
                animHandler.postDelayed(this, 400);
            }
        };
        animHandler.post(animRunnable);

        // 后台线程检查文件
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    // 只有本地文件还在时才去查云端；本地都没了，不独立删云端
                    final boolean anyLocal = mp3Exists || mapExists;
                    final String md5 = anyLocal ? audioMd5Of(mp) : null;
                    final boolean cloudExists = (md5 != null)
                        && MapCloud.exists(MainActivity.this, md5);

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            checkingDelete = false;
                            stopDeleteCheckAnimation();

                            // 更新标题
                            tvTitle.setText("检查到的文件");

                            // 构建结果文本
                            StringBuilder sb = new StringBuilder();
                            sb.append("检查到的文件：\n\n");
                            sb.append(mp3Exists ? "  ✓ " : "  ✗ ");
                            sb.append("本地音频  ").append(e.name);
                            if (mp3Exists && e.size > 0)
                                sb.append("（").append(humanSize(e.size)).append("）");
                            if (!mp3Exists) sb.append("（已不存在）");
                            sb.append("\n");
                            sb.append(mapExists ? "  ✓ " : "  ✗ ");
                            sb.append("本地映射表  .ttsmap");
                            if (mapExists)
                                sb.append("（").append(humanSize(mapSize)).append("）");
                            else sb.append("（已不存在）");
                            sb.append("\n");
                            sb.append(cloudExists ? "  ✓ " : "  ✗ ");
                            sb.append("云端映射表");
                            if (!cloudExists) sb.append("（已不存在）");
                            sb.append("\n");

                            // 只有本地文件（mp3 或 .ttsmap）才允许删除
                            final boolean canDeleteLocal = mp3Exists || mapExists;
                            if (!canDeleteLocal) {
                                sb.append("\n本地文件已不存在，没有可删除的内容。");
                                sb.append("\n（云端记录仅供查看，本地无文件时不会独立删除云端记录。）");
                            } else {
                                sb.append("\n以上打勾的本地项目会被删除，连同云端记录一并清理，此操作不可恢复。");
                            }

                            tvMsg.setText(sb.toString());
                            btnRow.setVisibility(View.VISIBLE);

                            if (!canDeleteLocal) {
                                // 本地都没了，只给「知道了」
                                tvCancel.setText("知道了");
                                tvOk.setVisibility(View.GONE);
                                vLine.setVisibility(View.GONE);
                                tvCancel.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        dialog.dismiss();
                                    }
                                });
                            } else {
                                // 有本地文件，显示「取消」+「删除」
                                tvCancel.setText("取消");
                                tvOk.setVisibility(View.VISIBLE);
                                vLine.setVisibility(View.VISIBLE);
                                tvCancel.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        dialog.dismiss();
                                    }
                                });
                                tvOk.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        dialog.dismiss();
                                        deleteAudioEntry(e, new String[] { null }, new Runnable() {
                                            @Override public void run() {
                                                String p = (e.file != null)
                                                    ? e.file.getAbsolutePath() : guessRealPath(e.name);
                                                boolean gone = true;
                                                if (p != null) {
                                                    try { gone = !new File(p).exists(); } catch (Throwable ignored) {}
                                                }
                                                if (gone) {
                                                    Toast.makeText(MainActivity.this,
                                                        "已删除 " + e.name, Toast.LENGTH_SHORT).show();
                                                    if (onDeleted != null) onDeleted.run();
                                                }
                                            }
                                        });
                                    }
                                });
                            }
                        }
                    });
                } catch (Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            checkingDelete = false;
                            stopDeleteCheckAnimation();
                            dialog.dismiss();
                            Toast.makeText(MainActivity.this,
                                "检查失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }, "tts-del-check").start();
    }

    /** 停止删除检查动画。 */
    private void stopDeleteCheckAnimation() {
        if (animRunnable != null) {
            animHandler.removeCallbacks(animRunnable);
            animRunnable = null;
        }
    }

    /** 实际执行删除：mp3 优先走 MediaStore，再删同目录的 .ttsmap。 */
    /** 删除入口：确保权限后执行，成功后调用 onDone。 */
    private void deleteAudioEntry(final AudioEntry e, final String[] errOut,
                                  final Runnable onDone) {
        runWithFileAccess("删除音频", new Runnable() {
            @Override public void run() {
                String[] err = new String[1];
                doDeleteAudio(e, err);
                if (err[0] != null) {
                    if (errOut != null && errOut.length > 0) errOut[0] = err[0];
                    Toast.makeText(MainActivity.this,
                        "删除失败：" + err[0], Toast.LENGTH_LONG).show();
                    return;
                }
                if (onDone != null) onDone.run();
            }
        });
    }

    /** 真正执行删除（权限已就绪）。 */
    private void doDeleteAudio(AudioEntry e, String[] errOut) {
        boolean mp3Deleted = false;

        // 关键：必须在删文件之前把指纹算出来并缓存。
        // 删完之后再算，文件已经不在了，算不出 MD5，云端记录就删不掉。
        String mp3PathForMd5 = (e.file != null) ? e.file.getAbsolutePath() : e.absPath();
        if (mp3PathForMd5 == null) mp3PathForMd5 = guessRealPath(e.name);
        final String md5Before = audioMd5Of(mp3PathForMd5);
        if (md5Before != null) {
            log("INFO", "删除前已记录音频指纹：" + md5Before);
        } else {
            log("WARN", "删除前拿不到音频指纹，云端记录可能删不掉");
        }

        // 1. 删 mp3：优先 File API（有全盘权限时最好用），再试 MediaStore
        String mp3Path = mp3PathForMd5;
        if (mp3Path != null) {
            File f = new File(mp3Path);
            try {
                if (f.exists() && f.delete()) {
                    mp3Deleted = true;
                    log("INFO", "已删除文件：" + mp3Path);
                }
            } catch (Throwable t) {
                log("WARN", "File 删除失败: " + t.getMessage());
            }
        }
        if (!mp3Deleted && e.deleteUri != null) {
            try {
                int n = getContentResolver().delete(e.deleteUri, null, null);
                if (n > 0) {
                    mp3Deleted = true;
                    log("INFO", "已通过 MediaStore 删除：" + e.name);
                }
            } catch (Throwable t) {
                log("WARN", "MediaStore 删除失败: " + t.getMessage());
            }
        }

        if (!mp3Deleted) {
            if (errOut != null) errOut[0] = "无法删除，请在系统设置里开启「所有文件访问权限」";
            return;
        }

        // 2. 删配套的 .ttsmap + 云端记录（用删除前算好的指纹）
        deleteAuxFiles(e, md5Before);
        log("INFO", "音频已删除：" + e.name);
    }

    /** 是否已获得「所有文件访问」权限（Android 11+）。 */
    // ======================= 统一的文件权限 =======================
    //
    // App 只需要这一个权限：「所有文件访问」（MANAGE_EXTERNAL_STORAGE）。
    // 下载、删除、音频库都走 runWithFileAccess()，各自调用一次即可。
    //
    // 流程：
    //   有权限  → 立刻执行 action
    //   没权限  → 暂存 action，跳到系统设置页，用户授权后回来自动执行
    //   用户拒绝 → 丢弃 action，提示失败

    /** 权限授予后要执行的动作。 */
    private Runnable pendingFileAction = null;
    /** 权限回调时用来告诉用户是哪个功能在等权限。 */
    private String pendingFileActionHint = null;

    /** 是否已获得「所有文件访问」权限（Android 11 以下视为已获得）。 */
    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT < 30) return true;
        try {
            return android.os.Environment.isExternalStorageManager();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 确保有文件权限后执行 action。
     *
     * 这是一个统一入口，下载 / 删除 / 音频库都用它：
     *
     * <pre>
     *   runWithFileAccess("下载音频", new Runnable() {
     *       public void run() { doSave(); }
     *   });
     * </pre>
     *
     * @param hint   功能名，用于提示文案（如「下载音频」）
     * @param action 有权限后要做的事
     */
    private void runWithFileAccess(String hint, Runnable action) {
        if (hasAllFilesAccess()) {
            action.run();
            return;
        }
        pendingFileAction = action;
        pendingFileActionHint = hint;
        requestAllFilesAccess(hint);
    }

    /** 跳转系统设置页申请权限。 */
    private void requestAllFilesAccess(String hint) {
        String msg = hint == null
            ? "需要「所有文件访问」权限，请在设置中开启后返回"
            : ("「" + hint + "」需要「所有文件访问」权限，请开启后返回");
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        try {
            Intent intent = new Intent(
                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQUEST_ALL_FILES);
            log("INFO", "已跳转申请所有文件访问权限（" + hint + "）");
        } catch (Throwable t) {
            log("WARN", "跳转权限设置失败: " + t.getMessage());
            // 退回全局列表页
            try {
                Intent intent = new Intent(
                    android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(intent, REQUEST_ALL_FILES);
            } catch (Throwable t2) {
                Toast.makeText(this, "无法打开权限设置", Toast.LENGTH_SHORT).show();
                pendingFileAction = null;
                pendingFileActionHint = null;
            }
        }
    }

    /** 删除 mp3 配套的 .ttsmap 和云端记录（mp3 本体已删）。 */
    /**
     * 删除 mp3 配套的 .ttsmap 和云端记录。
     * @param knownMd5 删除 mp3 之前算好的指纹（文件删了就再也算不出来了）
     */
    private void deleteAuxFiles(AudioEntry e, final String knownMd5) {
        // 拼出真实路径：file 优先，其次按标准下载目录拼
        String mp = null;
        if (e.file != null) mp = e.file.getAbsolutePath();
        if (mp == null) mp = e.absPath();
        if (mp == null) mp = guessRealPath(e.name);

        // 删映射表
        if (mp != null) {
            File mf = new File(mapPathFor(mp));
            boolean ok = false;
            try { ok = mf.exists() && mf.delete(); } catch (Throwable ignored) {}
            if (!ok) ok = deleteViaMediaStoreFiles(mf);
            log(ok ? "INFO" : "WARN",
                (ok ? "映射表已删除：" : "映射表未能删除（可能不存在）：") + mf.getAbsolutePath());
        }

        // 删云端：用传入的指纹，绝不在这里重新计算（文件已经删了）
        if (knownMd5 != null) {
            new Thread(new Runnable() {
                @Override public void run() {
                    boolean ok = MapCloud.delete(MainActivity.this, knownMd5, true);
                    log(ok ? "INFO" : "WARN",
                        ok ? "云端记录已删除：" + knownMd5
                           : "云端记录删除失败：" + knownMd5);
                }
            }, "tts-cloud-delete").start();
        } else {
            log("WARN", "没有音频指纹，跳过云端删除");
        }
    }

    /** 通过 MediaStore.Files 删除（用于删 .ttsmap 这类非媒体文件）。 */
    private boolean deleteViaMediaStoreFiles(File f) {
        try {
            android.net.Uri collection =
                android.provider.MediaStore.Files.getContentUri("external");
            String[] proj = new String[]{
                android.provider.MediaStore.Files.FileColumns._ID,
                android.provider.MediaStore.Files.FileColumns.DATA
            };
            android.database.Cursor cur = getContentResolver().query(collection, proj, null, null, null);
            if (cur == null) return false;
            try {
                int iId = cur.getColumnIndex(android.provider.MediaStore.Files.FileColumns._ID);
                int iData = cur.getColumnIndex(android.provider.MediaStore.Files.FileColumns.DATA);
                String target = f.getAbsolutePath();
                while (cur.moveToNext()) {
                    String data = iData >= 0 ? cur.getString(iData) : null;
                    if (data != null && data.equals(target)) {
                        android.net.Uri item = android.content.ContentUris.withAppendedId(
                            collection, cur.getLong(iId));
                        return getContentResolver().delete(item, null, null) > 0;
                    }
                }
            } finally {
                try { cur.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            log("WARN", "Files 表删除失败: " + t.getMessage());
        }
        return false;
    }

    /** 从音频库选中一个文件并加载。 */
    private void loadAudioEntry(AudioEntry e) {
        try {
            if (e.file != null && e.file.exists()) {
                loadDownloadedAudio(e.file.getAbsolutePath(), e.file.getAbsolutePath());
                return;
            }
            // 只有 MediaStore URI：先拷到缓存再用
            if (e.uri != null) {
                java.io.InputStream in = getContentResolver().openInputStream(e.uri);
                if (in == null) throw new java.io.IOException("无法打开文件流");
                File tmp = new File(getExternalCacheDir(), "tts_from_lib.mp3");
                tmp.delete();
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close(); out.close();
                // 缓存副本用于读取，但真实位置按标准下载目录拼出来
                String real = guessRealPath(e.name);
                loadDownloadedAudio(tmp.getAbsolutePath(), real);
                return;
            }
            Toast.makeText(this, "这个文件读不到，可能已被删除", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            logError("从音频库加载失败", t);
            Toast.makeText(this, "加载失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ======================= 音频映射表（.ttsmap 伴随文件） =======================

    /**
     * 映射表文件名：跟 mp3 同名，但后缀是 .ttsmap。
     * 比如 三体.mp3 → 三体.ttsmap
     *
     * 内容格式（纯文本，一行一个词）：
     *   第一行：媒体时长ms|文本长度
     *   后续行：startMs,endMs,charPos
     *
     * 用独立小文件而不是塞进 mp3 里，好处是：
     *   - 不改动音频本体，任何播放器都能正常播
     *   - 音频库扫描只认 .mp3，不会看到它
     */
    /**
     * 在文本框里显示「音频原文本已丢失」占位提示。
     * 做成可点击的样式，方便以后挂功能（重新生成、手动指定文本等）。
     * 同时关闭滚动跟随，避免提示被滚走。
     */
    // ---- 云端查找动画 ----
    private final android.os.Handler animHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable animRunnable = null;
    private static final String[] ANIM_DOTS = {"", ".", "..", "..."};

    /** 启动「正在云端查找」的省略号动画，并让进度条转起来。 */
    private void startLostFetchAnimation() {
        stopLostFetchAnimation();
        try {
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setIndeterminate(true);
            tvTime.setVisibility(View.VISIBLE);
            tvTime.setText("查找中");
        } catch (Throwable ignored) {}

        animRunnable = new Runnable() {
            int step = 0;
            @Override public void run() {
                if (!showingLostPlaceholder) { stopLostFetchAnimation(); return; }
                step = (step + 1) % ANIM_DOTS.length;
                String dots = ANIM_DOTS[step];
                // 就地刷新正文里的省略号
                renderLostLoadingText(dots);
                animHandler.postDelayed(this, 400);
            }
        };
        animHandler.post(animRunnable);
    }

    /** 停止动画，恢复进度条原状。 */
    private void stopLostFetchAnimation() {
        if (animRunnable != null) {
            animHandler.removeCallbacks(animRunnable);
            animRunnable = null;
        }
        try {
            progressBar.setIndeterminate(false);
            progressBar.setVisibility(View.GONE);
            tvTime.setVisibility(View.GONE);
        } catch (Throwable ignored) {}
    }

    /** 更新「正在查找」的省略号（整段重绘，但只改文字，不影响交互）。 */
    private void renderLostLoadingText(String dots) {
        try {
            android.text.Editable ed = etInput.getText();
            if (ed == null) return;
            String full = ed.toString();
            String base = "正在云端查找这份音频的映射表";
            int idx = full.indexOf(base);
            if (idx < 0) return;
            int s = idx + base.length();
            int e = s;
            while (e < full.length() && full.charAt(e) == '.') e++;
            allowProgrammaticEdit = true;
            restoringSession = true;
            ed.replace(s, e, dots);
            restoringSession = false;
            allowProgrammaticEdit = false;
        } catch (Throwable t) {
            log("WARN", "动画刷新失败: " + t.getMessage());
        }
    }

    /** 占位提示的三种状态。 */
    private static final int LOST_IDLE    = 0;   // 初始：可点「从网上下载」
    private static final int LOST_LOADING = 1;   // 正在下载
    private static final int LOST_NOTFOUND= 2;   // 云端也没有

    private void showTextLostPlaceholder() {
        renderTextLostPlaceholder(LOST_IDLE);
    }

    /** 重新渲染「原文丢失」占位提示（就地更新，不离开输入框）。 */
    private void renderTextLostPlaceholder(int state) {
        showingLostPlaceholder = true;
        if (state != LOST_LOADING) stopLostFetchAnimation();

        String titleTxt = TEXT_LOST_HINT;
        String bodyTxt;
        String btnText = null;

        if (state == LOST_LOADING) {
            bodyTxt = "正在云端查找这份音频的映射表…";
        } else if (state == LOST_NOTFOUND) {
            bodyTxt = "已用音频指纹在云端查过，确认没有这份音频的记录，"
                + "暂时无法恢复原文。\n"
                + "你可以导入对应的 txt，或者用原文字重新生成一次。";
            btnText = "网络上也没有该音频文件";
        } else {
            bodyTxt = "本地没有这份音频的映射表，所以无法还原原文，"
                + "也就无法精确高亮。要用音频指纹到云端找一下吗？";
            btnText = "从网上下载";
        }

        // 组装：标题 + 空行 + 正文 [+ 空行 + 按钮]
        StringBuilder allB = new StringBuilder();
        allB.append(titleTxt).append("\n\n").append(bodyTxt);
        int pBtn = -1;
        if (btnText != null) {
            allB.append("\n\n");
            pBtn = allB.length();
            allB.append(btnText);
        }
        String all = allB.toString();

        android.text.SpannableString ss = new android.text.SpannableString(all);

        // 标题：加粗 + 主色 + 居中
        ss.setSpan(new android.text.style.ForegroundColorSpan(0xFF2E7D32),
            0, titleTxt.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
            0, titleTxt.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.RelativeSizeSpan(1.2f),
            0, titleTxt.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.AlignmentSpan.Standard(
                android.text.Layout.Alignment.ALIGN_CENTER),
            0, titleTxt.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        // 正文：灰色小字（注意：正文里不要再出现按钮同名文字，否则会被误加样式）
        int pBody = titleTxt.length() + 2;
        ss.setSpan(new android.text.style.ForegroundColorSpan(0xFF888888),
            pBody, pBody + bodyTxt.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.RelativeSizeSpan(0.95f),
            pBody, pBody + bodyTxt.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        if (pBtn >= 0) {
            int pEnd = pBtn + btnText.length();
            ss.setSpan(new android.text.style.RelativeSizeSpan(1.05f),
                pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new android.text.style.AlignmentSpan.Standard(
                    android.text.Layout.Alignment.ALIGN_CENTER),
                pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

            if (state == LOST_NOTFOUND) {
                // 只是状态说明，不是按钮：灰色、不加下划线、不可点
                ss.setSpan(new android.text.style.ForegroundColorSpan(0xFF999999),
                    pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                // 真按钮：绿色 + 下划线 + 加粗 + 可点
                ss.setSpan(new android.text.style.ForegroundColorSpan(0xFF2E7D32),
                    pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new android.text.style.UnderlineSpan(),
                    pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new android.text.style.ClickableSpan() {
                    @Override public void onClick(View v) {
                        if (showingLostPlaceholder) downloadMapFromCloud();
                    }
                    @Override public void updateDrawState(android.text.TextPaint tp) {
                        tp.setColor(0xFF2E7D32);
                        tp.setUnderlineText(true);
                        tp.setFakeBoldText(true);
                    }
                }, pBtn, pEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        allowProgrammaticEdit = true;
        restoringSession = true;
        etInput.setText(ss);
        restoringSession = false;
        allowProgrammaticEdit = false;

        setupPlaceholderSpans();

        tvCount.setText("原文丢失");
        lockedTextSnapshot = null;
        stopCursorFollow();
        lockPlaceholderInput();
        lockedTextSnapshot = etInput.getText().toString();
        try { etInput.clearFocus(); etInput.scrollTo(0, 0); } catch (Throwable ignored) {}

        log("WARN", "占位提示状态=" + state);
    }



    /** 让文本框里的 ClickableSpan 能响应点击。 */
    private void setupPlaceholderSpans() {
        try {
            etInput.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            etInput.setFocusable(true);
            etInput.setFocusableInTouchMode(true);
            etInput.setCursorVisible(false);
            etInput.setLongClickable(false);
            etInput.setTextIsSelectable(false);
        } catch (Throwable t) {
            log("WARN", "设置占位点击失败: " + t.getMessage());
        }
    }

    /**
     * 占位状态下的输入锁：不允许改字，但保留点击。
     * 用 InputFilter 拦截而不是 setFocusable(false)，否则 span 点不到。
     */
    /** 占位状态下，程序自己正在改文本时置 true，让 InputFilter 放行。 */
    private volatile boolean allowProgrammaticEdit = false;

    private void lockPlaceholderInput() {
        try {
            etInput.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter() {
                    @Override public CharSequence filter(CharSequence src0, int start, int end,
                                                         android.text.Spanned dest, int dstart, int dend) {
                        // 程序主动改（动画更新省略号、切换状态）必须放行，
                        // 否则动画完全动不了。
                        if (allowProgrammaticEdit) return null;
                        // 用户输入一律拒绝
                        return "";
                    }
                }
            });
        } catch (Throwable t) {
            log("WARN", "占位输入锁设置失败: " + t.getMessage());
        }
    }

    /** 解除占位状态的输入锁。 */
    private void unlockPlaceholderInput() {
        try {
            etInput.setFilters(new android.text.InputFilter[0]);
            etInput.setMovementMethod(android.text.method.ArrowKeyMovementMethod.getInstance());
            etInput.setFocusableInTouchMode(true);
            etInput.setFocusable(true);
        } catch (Throwable ignored) {}
    }


    /**
     * 从云端拉回映射表：
     *  1. 算当前已加载音频的 MD5
     *  2. 查云端
     *  3. 命中 → 写本地 .ttsmap、填回原文、恢复精确高亮
     */
    private void downloadMapFromCloud() {
        final File work = mergedAudioFile;
        if (work == null || !work.exists() || work.length() <= 0) {
            Toast.makeText(this, "当前没有可用的音频", Toast.LENGTH_SHORT).show();
            return;
        }
        // 就地切到「下载中」，不弹窗、不离开输入框
        tvStatus.setText("正在从云端查找…");
        renderTextLostPlaceholder(LOST_LOADING);
        startLostFetchAnimation();   // 省略号动画 + 进度条
        log("INFO", "开始从云端查找映射表，音频=" + work.getName()
            + "（" + (work.length() / 1024) + " KB）");

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String md5 = MapCloud.fileMd5(work);
                    if (md5 == null) {
                        runOnUiThread(new Runnable() { @Override public void run() {
                            tvStatus.setText("原文已丢失");
                            stopLostFetchAnimation();
                            renderTextLostPlaceholder(LOST_NOTFOUND);
                        }});
                        return;
                    }
                    log("INFO", "音频指纹=" + md5);

                    final MapCloud.Found found = MapCloud.fetch(MainActivity.this, md5);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (found == null || found.mapData == null
                                || found.mapData.trim().length() == 0) {
                                tvStatus.setText("原文已丢失");
                                log("WARN", "云端没有这份音频的映射表");
                                stopLostFetchAnimation();
                                renderTextLostPlaceholder(LOST_NOTFOUND);
                                return;
                            }
                            boolean ok = applyCloudMap(found, md5);
                            if (!ok) {
                                renderTextLostPlaceholder(LOST_NOTFOUND);
                            }
                        }
                    });
                } catch (Throwable t) {
                    log("WARN", "云端查找异常: " + t.getMessage());
                    runOnUiThread(new Runnable() { @Override public void run() {
                        tvStatus.setText("原文已丢失");
                        renderTextLostPlaceholder(LOST_NOTFOUND);
                    }});
                }
            }
        }, "tts-cloud-fetch").start();
    }



    /** 把云端找到的映射表落地到本地，并刷新 UI。返回是否成功恢复。 */
    private boolean applyCloudMap(MapCloud.Found f, String md5) {
        try {
            File work = mergedAudioFile;
            if (work == null) return false;

            // 1. 写到真实下载目录（持久），这才是"保存到本地"
            boolean savedPermanent = false;
            String src = loadedSourcePath;
            if (src != null && src.toLowerCase(Locale.US).endsWith(".mp3")) {
                String realMap = mapPathFor(src);
                File rmf = new File(realMap);
                boolean wrote = writeMapToPublicDir(rmf, f.mapData);
                // MediaStore 写完可能不体现在 File.length() 上，所以两条判据都试
                boolean exists = false;
                try { exists = rmf.exists() && rmf.length() > 0; } catch (Throwable ignored) {}
                if (wrote || exists) {
                    savedPermanent = true;
                    log("INFO", "云端映射表已保存到本地：" + realMap
                        + (exists ? "（" + rmf.length() + " 字节）" : "（已提交 MediaStore）"));
                } else {
                    log("WARN", "写入下载目录失败，改存缓存：" + realMap);
                }
            }

            // 2. 缓存副本也写一份，保证当前会话立即可用
            String mp = mapPathFor(work.getAbsolutePath());
            File mf = new File(mp);
            if (!MapCloud.writeFile(mf, f.mapData)) {
                if (!savedPermanent) {
                    log("WARN", "映射表写入全部失败");
                    return false;
                }
                log("WARN", "缓存副本写入失败，但下载目录已保存");
            }
            log("INFO", "云端映射表已落地本地：" + mp
                + (savedPermanent ? "（已持久化）" : "（仅缓存）"));

            // 3. 重新解析映射表（会顺带把原文读进 origText）
            final String[] origText = new String[1];
            boolean ok = loadWordMap(work.getAbsolutePath(), origText);

            // 4. 填回原文
            String t = origText[0];
            if (t == null || t.length() == 0) {
                t = f.original;
            }
            if (t != null && t.length() > 0) {
                clearTextLostPlaceholder();
                restoringSession = true;
                etInput.setText(t);
                restoringSession = false;
                tvCount.setText(t.length() + " 字");
                audioSourceText = t;
                hasExactWordMap = ok;
                tvStatus.setText("已从云端恢复 ✓  " + t.length() + " 字，高亮精确对齐");
                Toast.makeText(this, "已从云端下载映射表", Toast.LENGTH_SHORT).show();
                log("INFO", "已从云端恢复原文：" + t.length() + " 字，"
                    + mergedWordBoundaries.size() + " 个词");
                return true;
            } else {
                tvStatus.setText("已从云端下载映射表，但没有原文");
                return false;
            }
        } catch (Throwable t) {
            log("WARN", "应用云端映射表失败: " + t.getMessage());
            return false;
        }
    }

    /** 退出占位状态（重新生成或重新导入文本时调用）。 */
    private void clearTextLostPlaceholder() {
        if (!showingLostPlaceholder) return;
        showingLostPlaceholder = false;
        unlockPlaceholderInput();   // 撤回 InputFilter，恢复正常编辑
        // 不在这里解锁文本框——如果正在播放，stopCursorFollow 会处理
        boolean stillPlaying = false;
        try {
            stillPlaying = (mediaPlayer != null && mediaPlayer.isPlaying());
        } catch (Throwable ignored) {}
        if (!stillPlaying) setInputEditable(true);
        log("INFO", "已退出占位提示状态");
    }

    /**
     * 弹出确认框（圆角 + 分隔线样式，和音频库一致）。
     * 用于「加载会替换当前文本」这类需要二次确认的操作。
     */
    /** 单按钮版：取消 / 确定。 */
    private void showConfirmDialog(String title, String message,
                                   String okText, final Runnable onOk) {
        showConfirmDialog(title, message, "取消", null, okText, onOk);
    }

    /**
     * 双按钮版。
     * @param cancelText 左按钮文案（null 时默认「取消」）
     * @param onCancel   左按钮回调（null 时只关闭）
     * @param okText     右按钮文案
     * @param onOk       右按钮回调
     */
    private void showConfirmDialog(String title, String message,
                                   String cancelText, final Runnable onCancel,
                                   String okText, final Runnable onOk) {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        root.setPadding(0, (int)(16*getResources().getDisplayMetrics().density), 0, 0);

        float dens = getResources().getDisplayMetrics().density;

        // 标题
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(16);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setTextColor(getResources().getColor(R.color.textMain));
        tvTitle.setPadding((int)(18*dens), 0, (int)(18*dens), (int)(10*dens));
        root.addView(tvTitle);

        // 分隔线
        View l1 = new View(this);
        l1.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1));
        l1.setBackgroundColor(getResources().getColor(R.color.divider));
        root.addView(l1);

        // 正文
        TextView tvMsg = new TextView(this);
        tvMsg.setText(message);
        tvMsg.setTextSize(13);
        tvMsg.setTextColor(getResources().getColor(R.color.textSub));
        tvMsg.setLineSpacing(0, 1.3f);
        tvMsg.setPadding((int)(18*dens), (int)(14*dens), (int)(18*dens), (int)(16*dens));
        root.addView(tvMsg);

        // 分隔线
        View l2 = new View(this);
        l2.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1));
        l2.setBackgroundColor(getResources().getColor(R.color.divider));
        root.addView(l2);

        // 按钮行：取消 | 确定
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(btnRow);

        TextView tvCancel = new TextView(this);
        tvCancel.setText(cancelText != null ? cancelText : "取消");
        tvCancel.setTextSize(15);
        tvCancel.setGravity(android.view.Gravity.CENTER);
        tvCancel.setTextColor(getResources().getColor(R.color.textSub));
        tvCancel.setPadding(0, (int)(14*dens), 0, (int)(14*dens));
        tvCancel.setBackgroundResource(R.drawable.bg_dialog_item);
        tvCancel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final Runnable cancelCb = onCancel;
        tvCancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                if (cancelCb != null) cancelCb.run();
            }
        });
        btnRow.addView(tvCancel);

        // 竖分隔线
        final View vLine = new View(this);
        vLine.setLayoutParams(new LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT));
        vLine.setBackgroundColor(getResources().getColor(R.color.divider));
        btnRow.addView(vLine);

        TextView tvOk = new TextView(this);
        tvOk.setText(okText);
        tvOk.setTextSize(15);
        tvOk.setGravity(android.view.Gravity.CENTER);
        tvOk.setTextColor(0xFF2E7D32);
        tvOk.setPadding(0, (int)(14*dens), 0, (int)(14*dens));
        tvOk.setBackgroundResource(R.drawable.bg_dialog_item);
        tvOk.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        tvOk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                if (onOk != null) onOk.run();
            }
        });
        btnRow.addView(tvOk);

        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);
            win.setLayout(w, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    /**
     * 映射表路径：跟 mp3 同目录同前缀，但文件名以「.」开头。
     *
     * 以点开头是 Unix 的隐藏文件约定，文件管理器默认不显示，目录看起来干净。
     * 例：三体.mp3 → .三体.ttsmap
     */
    /**
     * 映射表路径。
     *
     * 注意不能用「.」开头的隐藏文件名：Android 11+ 分区存储下，
     * 隐藏文件用 File API 读会报 EACCES (Permission denied)。
     * 所以改用普通名字 + 特殊后缀，靠音频库的 .mp3 过滤把它藏起来。
     * 例：三体.mp3 → 三体.mp3.ttsmap
     */
    private static String mapPathFor(String mp3Path) {
        if (mp3Path == null) return null;
        return mp3Path + ".ttsmap";
    }

    /**
     * 把当前 mergedWordBoundaries + 原始文本 一起存成映射文件。
     *
     * 存原文是关键：以后从音频库加载时，直接把文本框换成这份原文，
     * 高亮和朗读就绝对对齐了，不用管用户当时文本框里是什么。
     */
    private boolean saveWordMap(String mp3Path, int totalDurationMs, int textLen, String fullText) {
        if (mp3Path == null || mergedWordBoundaries.isEmpty()) return false;
        java.io.PrintWriter pw = null;
        try {
            String mp = mapPathFor(mp3Path);
            File f = new File(mp);
            pw = new java.io.PrintWriter(new java.io.OutputStreamWriter(
                new FileOutputStream(f), "UTF-8"));

            // 第一行：时长|文本长度|文本指纹|原文Base64（原文里可能有换行，必须编码）
            String b64 = "";
            try {
                b64 = android.util.Base64.encodeToString(
                    (fullText == null ? "" : fullText).getBytes("UTF-8"),
                    android.util.Base64.NO_WRAP);
            } catch (Throwable ignored) {}
            pw.println(totalDurationMs + "|" + textLen + "|" + textHash(fullText) + "|" + b64);

            for (long[] wb : mergedWordBoundaries) {
                pw.println(wb[0] + "," + wb[1] + "," + wb[2]);
            }
            pw.flush();
            log("INFO", "映射表已保存：" + mp + "（" + mergedWordBoundaries.size()
                + " 个词，含原文 " + textLen + " 字）");

            // 同步一份到云端（后台线程，失败不影响本地）
            final File mp3F = new File(mp3Path);
            final File mapF = f;
            final int fTextLen = textLen;
            final String fText = fullText;
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        String md5 = MapCloud.fileMd5(mp3F);
                        if (md5 == null) { log("WARN", "算不出音频指纹，跳过云端同步"); return; }
                        saveAudioMd5(mp3F.getAbsolutePath(), md5);   // 存本地，供以后查找
                        String mapContent = MapCloud.readFile(mapF);
                        MapCloud.upload(MainActivity.this, md5, mp3F.getName(),
                            fTextLen, fText, mapContent);
                    } catch (Throwable t) {
                        log("WARN", "云端同步异常: " + t.getMessage());
                    }
                }
            }, "tts-cloud-upload").start();

            return true;
        } catch (Throwable t) {
            log("WARN", "保存映射表失败: " + t.getMessage());
            return false;
        } finally {
            if (pw != null) try { pw.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 读取映射表并加载到 mergedWordBoundaries。
     * 返回 true 表示成功且文本指纹匹配（高亮可精确对齐）。
     * 文本不匹配时仍然加载（至少时长对），但返回 false 提示可能不准。
     */
    /**
     * 读取映射表。
     * 成功时填好 mergedWordBoundaries，并通过 outOriginalText[0] 返回原文。
     * 调用方应把文本框替换成这份原文，保证高亮与朗读绝对对齐。
     *
     * @param outOriginalText 长度1的数组，用于传回原文；读不到置 null
     * @return true 表示映射表可用
     */
    private boolean loadWordMap(String mp3Path, final String[] outOriginalText) {
        mergedWordBoundaries.clear();
        mergedTotalDurationMs = 0;
        if (outOriginalText != null) outOriginalText[0] = null;
        if (mp3Path == null) return false;

        String mp = mapPathFor(mp3Path);
        File f = new File(mp);
        if (!f.exists() || f.length() == 0) {
            log("INFO", "没有映射表，只能按时间比例估算高亮：" + mp);
            return false;
        }

        java.io.BufferedReader br = null;
        try {
            br = new java.io.BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(f), "UTF-8"));

            String head = br.readLine();
            if (head == null) return false;
            String[] hp = head.split("\\|", -1);
            int durMs = 0;
            String originalText = null;
            if (hp.length >= 1) durMs = (int) Math.min(Integer.MAX_VALUE, parseLongSafe(hp[0], 0));
            if (hp.length >= 4 && hp[3] != null && hp[3].length() > 0) {
                try {
                    byte[] raw = android.util.Base64.decode(hp[3], android.util.Base64.NO_WRAP);
                    originalText = new String(raw, "UTF-8");
                } catch (Throwable ignored) {}
            }
            mergedTotalDurationMs = durMs;

            String line;
            while ((line = br.readLine()) != null) {
                if (line.length() == 0) continue;
                String[] p3 = line.split(",");
                if (p3.length < 3) continue;
                mergedWordBoundaries.add(new long[]{
                    parseLongSafe(p3[0], 0),
                    parseLongSafe(p3[1], 0),
                    parseLongSafe(p3[2], 0)
                });
            }

            if (outOriginalText != null) outOriginalText[0] = originalText;

            log("INFO", "映射表已加载：" + mergedWordBoundaries.size() + " 个词，时长 "
                + durMs + "ms，原文 " + (originalText == null ? "缺失" : originalText.length() + " 字"));
            return !mergedWordBoundaries.isEmpty();
        } catch (Throwable t) {
            log("WARN", "读取映射表失败: " + t.getMessage());
            return false;
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) {}
        }
    }

    private static long parseLongSafe(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Throwable t) { return def; }
    }

    /**
     * 把已下载的 mp3 加载成可播放状态（不重新合成）。
     * 做法：复制一份到缓存目录当 mergedAudioFile，再建占位 Chunk，
     * 这样「朗读」「下载」按钮都能正常工作。
     */
    /** 从音频库加载。realPath = Download/EdgeTTS 下的真实文件，可能为空（只有 cache 副本）。 */
    private void loadDownloadedAudio(final String path, final String realPath) {
        workerThread = new Thread(new Runnable() {
            @Override public void run() {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        updateUiState(true);
                        tvStatus.setText("正在加载已下载的音频…");
                    }
                });
                try {
                    java.io.File src = new java.io.File(path);
                    if (!src.exists() || src.length() == 0) {
                        throw new java.io.IOException("文件不存在或为空");
                    }

                    // 注意：不能用 tts_ 前缀，onDestroy 会清理这类临时文件
                    File work = new File(getExternalCacheDir(), "loaded_audio_work.mp3");
                    final String workPath = work.getAbsolutePath();

                    // 先清掉上一轮的分段/合并文件，再复制。
                    // 关键：跳过 work 自己——上一次加载时 chunks 里的 audioFile 就是 work，
                    // 如果复制后才清理，会把刚写好的文件删掉（表现：复制了 4MB，读出来 0KB）。
                    for (Chunk old : chunks) {
                        try {
                            if (old.audioFile != null
                                && !workPath.equals(old.audioFile.getAbsolutePath())) {
                                old.audioFile.delete();
                            }
                        } catch (Exception ignored) {}
                    }
                    chunks.clear();
                    if (mergedAudioFile != null) {
                        try {
                            if (!workPath.equals(mergedAudioFile.getAbsolutePath())) {
                                mergedAudioFile.delete();
                            }
                        } catch (Exception ignored) {}
                    }
                    mergedAudioFile = null;

                    work.delete();
                    FileInputStream fis = new FileInputStream(src);
                    FileOutputStream fos = new FileOutputStream(work);
                    byte[] buf = new byte[65536];
                    int n;
                    long copied = 0;
                    while ((n = fis.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        copied += n;
                    }
                    fis.close();
                    fos.close();

                    // 校验复制结果：源文件有内容但复制出来是 0，说明读失败
                    if (copied <= 0 || work.length() <= 0) {
                        throw new java.io.IOException("音频文件读取失败（可能是权限或文件损坏）");
                    }
                    log("INFO", "已复制音频：" + copied + " 字节");
                    mergedAudioFile = work;
                    mergedTotalDurationMs = 0;
                    mergedWordBoundaries.clear();

                    String text = etInput.getText().toString();
                    Chunk c = new Chunk(work, text, 0);
                    chunks.add(c);

                    // 读回映射表：优先查真实下载目录（.ttsmap 存在那里），
                    // 找不到再退回缓存副本旁边。这样从云端拉回并落盘后，
                    // 下次加载就能直接命中本地，不必再联网。
                    final String[] origText = new String[1];
                    String lookupPathTmp = null;
                    if (realPath != null && realPath.length() > 0) {
                        File rmf = new File(mapPathFor(realPath));
                        if (rmf.exists() && rmf.length() > 0) {
                            lookupPathTmp = realPath;
                        }
                    }
                    if (lookupPathTmp == null) {
                        File cmf = new File(mapPathFor(path));
                        if (cmf.exists() && cmf.length() > 0) lookupPathTmp = path;
                        else lookupPathTmp = (realPath != null && realPath.length() > 0) ? realPath : path;
                    }
                    // 必须是 final：下面的匿名 Runnable 要读它
                    final String lookupPath = lookupPathTmp;
                    final boolean mapOk = loadWordMap(lookupPath, origText);
                    log("INFO", "映射表查找路径：" + mapPathFor(lookupPath)
                        + "（" + (mapOk ? "命中" : "未命中") + "）");

                    // 记住真实位置：映射表要写回这里，下次就能直接本地命中
                    loadedSourcePath = (realPath != null && realPath.length() > 0)
                        ? realPath : path;

                    // 加载完立刻确认文件真的能用，避免"复制成功但被删"这类问题拖到点播放才暴露
                    if (!work.exists() || work.length() <= 0) {
                        throw new java.io.IOException("工作文件写入后不可用（"
                            + (work.exists() ? work.length() + " 字节" : "文件不存在") + "）");
                    }
                    log("INFO", "已加载下载产物：" + path + " → " + work.getAbsolutePath()
                        + "（" + (work.length() / 1024) + " KB）");

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            updateUiState(false);
                            final String name = new File(path).getName();

                            if (!mapOk) {
                                // 没有映射表 → 无法知道原文，清空文本框并显示占位提示
                                audioSourceText = null;
                                hasExactWordMap = false;
                                showTextLostPlaceholder();
                                tvStatus.setText("已加载：" + name + "（原文已丢失，无法高亮定位）");
                                log("WARN", "该音频没有映射表，已清空文本框并显示占位提示");
                                return;
                            }
                            clearTextLostPlaceholder();
                            hasExactWordMap = true;

                            final String t = origText[0];
                            if (t == null || t.length() == 0) {
                                // 有映射表但没存原文（旧版文件）
                                // 原文拿不到，但文档身份仍要跟着这份音频走
                                adoptDocumentIdentity(path, null);
                                tvStatus.setText("已加载：" + name + " ✓  高亮精确对齐");
                                return;
                            }

                            // 映射表带原文：只在「文本框有内容且与原文不同」时才问，其余情况直接填
                            String current = etInput.getText().toString();

                            // 情况1：文本框是空的 → 直接填入，不用问
                            if (current.trim().length() == 0) {
                                restoringSession = true;
                                etInput.setText(t);
                                restoringSession = false;
                                tvCount.setText(t.length() + " 字");
                                tvStatus.setText("已加载：" + name + " ✓  原文已填入，高亮精确对齐");
                                audioSourceText = t;
                                adoptDocumentIdentity(path, t);
                                return;
                            }

                            // 情况2：内容完全一致 → 什么都不用做
                            if (current.equals(t)) {
                                tvStatus.setText("已加载：" + name + " ✓  高亮精确对齐");
                                audioSourceText = t;
                                adoptDocumentIdentity(path, t);
                                return;
                            }

                            // 情况3：有内容且不一致 → 问用户要不要覆盖
                            final String nameFinal = name;
                            showConfirmDialog(
                                "替换文本框内容？",
                                "这个音频自带原文（" + t.length() + " 字）。\n\n"
                                + "加载它会用这份原文替换你文本框里的内容"
                                + (current.length() > 0 ? "（当前 " + current.length() + " 字，会被覆盖）" : "")
                                + "，这样高亮才能和朗读严格对应。\n\n"
                                + "选「取消」则保留当前文本，高亮按时间比例估算。",
                                "替换",
                                new Runnable() {
                                    @Override public void run() {
                                        restoringSession = true;
                                        etInput.setText(t);
                                        restoringSession = false;
                                        tvCount.setText(t.length() + " 字");
                                        tvStatus.setText("已加载：" + nameFinal + " ✓  原文已填入，高亮精确对齐");
                                        audioSourceText = t;
                                        clearTextLostPlaceholder();
                                        // 把当前文档身份切成这份音频自己的名字，
                                        // 否则之后点生成会误用上一份文档的名字去撞别人的文件
                                        adoptDocumentIdentity(path, t);
                                    }
                                });
                        }
                    });
                } catch (final Throwable t) {
                    logError("加载已下载音频失败", t);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            updateUiState(false);
                            tvStatus.setText("加载失败，将重新生成");
                            lastDownloadedPath = null;
                            lastDownloadedSignature = null;
                        }
                    });
                }
            }
        }, "EdgeTTS-loadCached");
        workerThread.start();
    }



    private void log(String level, String msg) {
        // 多线程（合成线程 / 云端线程 / 扫描线程）都会调这里，StringBuilder 必须加锁，
        // 否则并发 append 会让内容交错甚至越界崩溃。
        String time;
        synchronized (logBuffer) {
            time = logTimeFmt.format(new Date());
            logBuffer.append("[").append(time).append("] [").append(level).append("] ")
                .append(msg).append("\n");
        }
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

        // 云端同步：注入日志回调
        MapCloud.setLogger(new MapCloud.Log() {
            @Override public void log(String level, String msg) {
                MainActivity.this.log(level, msg);
            }
        });

        bindViews();

        // 先恢复上次会话（必须在 setupVoiceSpinner 之前，否则音色恢复会被默认值覆盖）
        boolean restored = restoreSession();
        if (!restored) {
            etInput.setText("在下方输入文字，或点「导入 txt」打开本地文件。\n\n"
                            + "Edge TTS 会自动按标点和字数分段，每段最多 "
                            + MAX_CHUNK_SIZE + " 字，逐段合成并顺序播放。");
        }

        setupTextWatcher();
        setupVoiceSpinner();   // 内部会应用 pendingVoiceRestore
        setupRateSeekbar();    // 内部 setProgress 会用 restoreSession 恢复的值
        setupButtons();

        // 恢复上次下载记录（用于避免重复生成）
        restoreDownloadRecord();

        // 老数据迁移：把旧版「导入名 + 快照」补进文本指纹映射表，
        // 这样老用户新版本也能用「改回来还认得」的逻辑
        migrateLegacyImportRecord();

        tvCount.setText(etInput.getText().length() + " 字");
        if (restored) {
            tvStatus.setText("已恢复上次内容（" + etInput.getText().length() + " 字）");
        } else {
            tvStatus.setText("就绪 —— 选音色、输文本，然后点「生成语音」");
        }
        updateUiState(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveSession();   // 切后台/锁屏时保存
    }

    @Override
    protected void onDestroy() {
        saveSession();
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
        // 占位提示状态下的点击响应（以后可以在这里挂功能）

        tvCount       = (TextView) findViewById(R.id.tvCount);
        spinnerVoice  = (Spinner)  findViewById(R.id.spinnerVoice);
        tvVoiceInfo   = (TextView) findViewById(R.id.tvVoiceInfo);
        seekRate      = (SeekBar)  findViewById(R.id.seekRate);
        tvRate        = (TextView) findViewById(R.id.tvRate);
        seekVolume    = (SeekBar)  findViewById(R.id.seekVolume);
        tvVolume      = (TextView) findViewById(R.id.tvVolume);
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

    /** 播放/生成期间文本框的总开关：true=允许编辑。 */
    private volatile boolean inputEditable = true;
    /** 拦截期间保存的正确文本，用于回滚。 */
    private String lockedTextSnapshot = null;

    private void setupTextWatcher() {
        etInput.addTextChangedListener(new TextWatcher() {
            private boolean rollingBack = false;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                // 锁定期间检测到改动 → 立刻回滚（双保险，防某些输入法绕过 setFocusable）
                if (!inputEditable && !rollingBack && lockedTextSnapshot != null) {
                    if (!s.toString().equals(lockedTextSnapshot)) {
                        rollingBack = true;
                        try {
                            restoringSession = true;
                            etInput.setText(lockedTextSnapshot);
                            etInput.setSelection(lockedTextSnapshot.length());
                            restoringSession = false;
                            log("WARN", "锁定期间检测到文本被修改，已回滚");
                        } catch (Throwable ignored) {}
                        rollingBack = false;
                        return;
                    }
                }
                tvCount.setText((s == null ? 0 : s.length()) + " 字");
            }
        });
    }

    // ======================= 动态音色缓存 =======================
    // ======================= 会话持久化 =======================
    /** 保存当前会话：文本、语速、音色、生成状态、下载状态。 */
    private static final String PREFS_SESSION = "edge_tts_session";
    private static final String K_TEXT        = "session_text";
    private static final String K_TEXT_HASH   = "session_text_hash";
    private static final String K_RATE        = "session_rate";
    private static final String K_VOLUME      = "session_volume";
    private static final String K_VOICE       = "session_voice";
    private static final String K_SEG_COUNT   = "session_seg_count";
    /**
     * 导入的 txt 文件名（不含后缀）。
     * 必须持久化：否则退出重进后 importedFileName 变 null，
     * 再次生成会改用时间戳命名，凭空多出一个同内容的 mp3。
     */
    private static final String K_IMPORT_NAME     = "session_import_name";
    /** 导入时的文本快照，用于判断文本有没有被改过（改过就不能再沿用旧文件名）。 */
    private static final String K_IMPORT_SNAPSHOT = "session_import_snapshot";

    /**
     * 导入标题映射表：「文本指纹 → 标题」。
     * 与 K_IMPORT_NAME 的区别：这里只增不删，能记住所有导入过的文档，
     * 所以文本改了又改回来、或中途加载了别的音频，仍然认得出原名。
     */
    private static final String PREFS_IMPORT_MAP   = "tts_import_map";
    /** 插入顺序，用于超出上限时淘汰最老的条目。 */
    private static final String KEY_IMPORT_ORDER   = "__order__";
    /** 映射表最多保留多少条，防止无限增长（一条约 40 字节，200 条约 8 KB）。 */
    private static final int    IMPORT_MAP_MAX     = 200;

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

        // 音量：SeekBar 0..200 直接就是实际音量百分比，默认 130%
        seekVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                volumePercent = progress - 100;   // 0..200 格 → -100..+100
                if (volumePercent < -100) volumePercent = -100;
                if (volumePercent > 100) volumePercent = 100;
                tvVolume.setText(fmtVolume(volumePercent));
                // 拖动时立刻作用到正在播放的音频
                if (fromUser) {
                    applyVolumeToPlayer();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                if (mediaPlayer != null) {
                    tvStatus.setText("音量 " + fmtVolume(volumePercent));
                }
            }
        });
        // 如果已经恢复过设置就不覆盖，否则用默认 130%
        if (!restoredFromSession) {
            seekVolume.setProgress(130);
            volumePercent = 30;
            tvVolume.setText(fmtVolume(30));
        }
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
				@Override public void onClick(View v) { onPlayPauseClicked(); }
			});
        btnSave.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { startSaveFlow(); }
			});
        btnLog.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { showLogDialog(); }
			});
        // 状态框点击 → 打开音频库
        if (tvStatus != null) {
            tvStatus.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showAudioLibrary(); }
            });
        }
    }

    private void updateUiState(boolean busy) {
        uiBusy = busy;
        // 不忙的时候恢复文本框可编辑（播放中由 stopCursorFollow 单独控制）
        if (!busy && !showingLostPlaceholder) {
            boolean playing = false;
            try { playing = (mediaPlayer != null && mediaPlayer.isPlaying()); } catch (Throwable ignored) {}
            if (!playing && playerState == PlayerState.IDLE) {
                setInputEditable(true);
                setVolumeEditable(true);
            }
        }
        // 只要没在干活，开始按钮就能点（重新合成会覆盖旧 chunks）；
        // 播放/暂停中不允许再生成，必须先停止
        boolean playerOccupied = playerState != PlayerState.IDLE;
        btnStart.setEnabled(!busy && playerState == PlayerState.IDLE);
        btnStop.setEnabled(busy || playerOccupied);
        btnSave.setEnabled(!busy && playerState == PlayerState.IDLE && !chunks.isEmpty());
        btnPreview.setEnabled(!busy && playerState == PlayerState.IDLE);
        btnImportTxt.setEnabled(!busy && playerState == PlayerState.IDLE);
        spinnerVoice.setEnabled(!busy && playerState == PlayerState.IDLE);
        seekRate.setEnabled(!busy && playerState == PlayerState.IDLE);
        btnLog.setEnabled(!busy);
        // 播放按钮不再因「播放中」被禁用，而是按状态切文字（播放 / 暂停 / 续播）
        refreshPlayButton();
    }

    // ======================= 播放器按钮（播放 / 暂停 / 续播） =======================

    /**
     * 「播放 / 暂停 / 续播」统一入口。
     * 播放期间按钮保持可点，用户不必再靠「停止」来打断音频。
     */
    private void onPlayPauseClicked() {
        switch (playerState) {
            case PLAYING:
                pausePlayback();
                break;
            case PAUSED:
                resumePlayback();
                break;
            default:
                replay();   // IDLE → 从头开始播放
                break;
        }
    }

    /** 暂停：保留 MediaPlayer 位置，按钮切到「续播」。 */
    private void pausePlayback() {
        MediaPlayer mp = mediaPlayer;
        if (mp == null) {
            // 播放器对象已经没了（被 stopAll / 出错释放），只能回到初始状态
            setPlayerState(PlayerState.IDLE);
            return;
        }
        try {
            // prepare 完成前不能 pause；先记状态，onPrepared 里会按暂停处理（不 start）
            if (playerPrepared) mp.pause();
        } catch (Throwable t) {
            log("WARN", "暂停失败: " + t.getMessage());
        }
        setPlayerState(PlayerState.PAUSED);
        // 只停光标跟随，保留当前高亮，方便用户知道暂停在哪一句
        uiHandler.removeCallbacks(cursorUpdateRunnable);
        tvStatus.setText("已暂停 — 点「续播」继续");
        log("INFO", "播放已暂停");
    }

    /** 续播：从暂停位置继续；播放器对象没了就从头重播。 */
    private void resumePlayback() {
        MediaPlayer mp = mediaPlayer;
        if (mp == null) {
            setPlayerState(PlayerState.IDLE);
            startPlaybackNow();
            return;
        }
        if (!playerPrepared) {
            // 还在 prepare 中：先切回 PLAYING，onPrepared 会正常开始播放
            setPlayerState(PlayerState.PLAYING);
            tvStatus.setText("继续播放…");
            log("INFO", "续播请求早于 prepare 完成，等 onPrepared 后开始");
            return;
        }
        try {
            mp.start();
            setPlayerState(PlayerState.PLAYING);
            startCursorFollow();
            boolean mergedMode = (mergedAudioFile != null && mergedAudioFile.exists());
            if (mergedMode) {
                tvStatus.setText("朗读中");
            } else {
                tvStatus.setText("朗读 " + (currentPlayIndex + 1) + "/" + chunks.size());
            }
            log("INFO", "播放已续播");
        } catch (Throwable t) {
            log("WARN", "续播失败: " + t.getMessage() + "，改为从头播放");
            setPlayerState(PlayerState.IDLE);
            startPlaybackNow();
        }
    }

    /** 切换播放器状态并同步按钮文字 / 可点状态。顺序播放跨段时状态保持不变。 */
    private void setPlayerState(PlayerState s) {
        playerState = s;
        refreshPlayButton();
    }

    /** 按当前播放器状态刷新「播放 / 暂停 / 续播」按钮。 */
    private void refreshPlayButton() {
        Runnable r = new Runnable() {
            @Override public void run() {
                if (btnPlay == null) return;
                switch (playerState) {
                    case PLAYING: btnPlay.setText("暂停"); break;
                    case PAUSED:  btnPlay.setText("续播"); break;
                    default:      btnPlay.setText("播放"); break;
                }
                boolean hasAudio = !chunks.isEmpty()
                    || (mergedAudioFile != null && mergedAudioFile.exists());
                boolean playerOccupied = playerState != PlayerState.IDLE;
                // 播放/暂停中始终可点（用于暂停、续播）；空闲时只有「不忙 + 有音频」才可点
                btnPlay.setEnabled(playerOccupied || (!uiBusy && hasAudio && !previewMode));
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else uiHandler.post(r);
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
						DirectEdgeTTS.synthesize(v, finalText, out, 20000, edgeLog, ratePercent, volumePercent);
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
        // 占位提示不能被当成朗读内容
        if (showingLostPlaceholder) {
            Toast.makeText(this, "请先输入或导入文本", Toast.LENGTH_SHORT).show();
            return;
        }
        final String text = etInput.getText().toString();
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "请先输入或导入文本", Toast.LENGTH_SHORT).show();
            return;
        }

        // ===== 生成前冲突检查 =====
        // 规则：只要过去生成的产物里有「同名」或「同内容」，都必须先删旧的才能生成新的。
        // 这样永远不会出现两个同内容文件共用一条云端记录、或加载到旧内容的情况。
        final String baseName = buildOutputBaseName(text);
        final GenConflict conflict = findGenerationConflict(baseName, text);
        if (conflict != null) {
            log("INFO", "生成前发现冲突（" + conflict.describe() + "）：" + conflict.mp3Path
                + "，需要用户确认删除后才能继续");
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    tvStatus.setText("发现已有同名/同内容文件，需要先删除");
                }
            });
            showConflictDialogAndProceed(conflict, text, new Runnable() {
                @Override public void run() { doSynthesize(text); }
            });
            return;
        }

        doSynthesize(text);
    }

    /**
     * 真正执行合成。
     * 从 startSynthesizeAndPlay() 拆出来，是因为冲突检查需要等用户确认，
     * 确认后才调用这里。
     */
    private void doSynthesize(final String text) {
        currentAction = StopReason.SYNTHESIZING;
        setInputEditable(false, "生成中");   // 生成期间禁止改文本，否则分段和音频对不上
        setVolumeEditable(false);            // 生成期间禁止拖音量，否则签名对不上
        final String shortName = getSelectedShortName();
        final int finalRate = ratePercent;
        final int finalVolume = volumePercent;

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
									DirectEdgeTTS.synthesize(voice, pieces.get(i), out, 20000, edgeLog,
										finalRate, finalVolume);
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
							// 记住这份音频对应的原文，播放前用来校验文本有没有被改
							audioSourceText = text;
							hasExactWordMap = !mergedWordBoundaries.isEmpty();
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
        setPlayerState(PlayerState.IDLE);   // 试听不走播放器三态，按钮保持「播放」
        updateUiState(true);  // 试听播放期间停止按钮可点
        try {
            if (mediaPlayer != null) { try { mediaPlayer.release(); } catch (Exception ignored) {} mediaPlayer = null; }
            playerPrepared = false;
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());
            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
					@Override public void onPrepared(MediaPlayer mp) {
						playerPrepared = true;
						applyVolumeToPlayer();
						mp.start();
						startProgress((int) mp.getDuration(), 0);
						startCursorFollow();
						tvStatus.setText("试听播放中");
					}
				});
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
					@Override public void onCompletion(MediaPlayer mp) {
						previewMode = false;   // 试听结束，恢复普通模式（否则之后播放不会高亮）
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
        setPlayerState(PlayerState.PLAYING);   // 跨段时状态保持 PLAYING
        updateUiState(true);  // 播放期间标记忙 → 停止按钮可点
        if (currentPlayIndex >= chunks.size()) {
            runOnUiThread(new Runnable() {
					@Override public void run() {
						currentAction = StopReason.NONE;
						// 自然播放完成 → 回到初始状态，按钮变回「播放」
						setPlayerState(PlayerState.IDLE);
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
            playerPrepared = false;
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());
            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
					@Override public void onPrepared(MediaPlayer mp) {
						if (userStopped) return;
						playerPrepared = true;
						try {
							// 准备阶段用户就点了暂停：不 start，等「续播」
							boolean wantPaused = (playerState == PlayerState.PAUSED);
							if (!wantPaused && (mp == null || !mp.isPlaying())) {
								applyVolumeToPlayer();
								mp.start();
								highlightAndScrollChunk(chunkNow);
								startCursorFollow();
								tvStatus.setText("朗读 " + (idx + 1) + "/" + chunks.size());
							} else if (wantPaused) {
								tvStatus.setText("已暂停 — 点「续播」继续");
							}
							// 进度累计与是否暂停无关：这一段的时长先记上，续播后进度才准
							startProgress((int) mp.getDuration(), prevPlayedMs);
							prevPlayedMs += (int) mp.getDuration();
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
						sequentialPlay();   // 下一段：状态仍是 PLAYING
					}
				});
            mediaPlayer.setOnErrorListener(new MediaPlayer.OnErrorListener() {
					@Override public boolean onError(MediaPlayer mp, int what, int extra) {
						stopCursorFollow();
						userStopped = true;
						runOnUiThread(new Runnable() {
								@Override public void run() {
									setPlayerState(PlayerState.IDLE);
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
						setPlayerState(PlayerState.IDLE);
						tvStatus.setText("播放初始化失败：" + t.getMessage());
						hideProgress();
						updateUiState(false);
					}
				});
        }
    }

    private void replay() {
        if (chunks.isEmpty()
            && (mergedAudioFile == null || !mergedAudioFile.exists())) {
            Toast.makeText(this, "没有可播放的音频", Toast.LENGTH_SHORT).show();
            return;
        }

        // 播放前校验：如果文本被改过，高亮会对不上，先提示用户
        final String cur = etInput.getText().toString();
        final String src = audioSourceText;
        if (src != null && !cur.equals(src)) {
            showTextChangedBeforePlayDialog(cur, src);
            return;
        }

        startPlaybackNow();
    }

    /** 文本与音频不匹配时的确认框。 */
    private void showTextChangedBeforePlayDialog(final String currentText, final String sourceText) {
        showConfirmDialog(
            "文本已改动",
            "当前音频是按另外一份文本生成的，而你现在文本框里的内容和它不一致"
            + "（当前 " + currentText.length() + " 字，音频原文 " + sourceText.length() + " 字）。\n\n"
            + "继续播放的话，高亮位置会逐渐偏离实际朗读的内容。\n\n"
            + "建议选「用原文」把文本恢复成音频对应的原文，高亮才能准确。",
            "仍要播放",
            new Runnable() {
                @Override public void run() { startPlaybackNow(); }
            },
            "用原文",
            new Runnable() {
                @Override public void run() {
                    restoringSession = true;
                    etInput.setText(sourceText);
                    restoringSession = false;
                    tvCount.setText(sourceText.length() + " 字");
                    tvStatus.setText("文本已恢复为音频原文 ✓");
                    startPlaybackNow();
                }
            });
    }

    /** 真正开始播放。 */
    private void startPlaybackNow() {
        userStopped = false;

        // 优先播合并好的单文件
        if (mergedAudioFile != null && mergedAudioFile.exists()
            && mergedAudioFile.length() > 0) {
            playMerged(mergedAudioFile);
            return;
        }

        // 合并文件没了 → 检查 chunks 里的段文件还在不在
        boolean anyChunkExists = false;
        for (Chunk c : chunks) {
            if (c.audioFile != null && c.audioFile.exists() && c.audioFile.length() > 0) {
                anyChunkExists = true;
                break;
            }
        }
        if (anyChunkExists) {
            currentPlayIndex = 0;
            prevPlayedMs = 0;
            sequentialPlay();
            return;
        }

        // 全都没了
        log("WARN", "音频文件已不存在，无法播放：" + (mergedAudioFile == null
            ? "mergedAudioFile=null" : mergedAudioFile.getAbsolutePath() + " 存在=" + mergedAudioFile.exists()));
        Toast.makeText(this, "音频文件已被清理，请重新从音频库选择", Toast.LENGTH_LONG).show();
        tvStatus.setText("音频文件已被清理");
        setPlayerState(PlayerState.IDLE);
        updateUiState(false);
    }

    /** 播放合并好的完整 mp3（单文件，无间隔）。 */
    private void playMerged(File file) {
        previewMode = false;
        currentAction = StopReason.PLAYING;
        setPlayerState(PlayerState.PLAYING);   // 按钮变「暂停」
        updateUiState(true);
        try {
            if (mediaPlayer != null) { try { mediaPlayer.release(); } catch (Exception ignored) {} mediaPlayer = null; }
            playerPrepared = false;
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());
            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                    @Override public void onPrepared(MediaPlayer mp) {
                        if (userStopped) return;
                        playerPrepared = true;
                        applyVolumeToPlayer();
                        // 准备阶段用户就点了暂停：不 start，等「续播」
                        if (playerState == PlayerState.PAUSED) {
                            startProgress((int) mp.getDuration(), 0);
                            tvStatus.setText("已暂停 — 点「续播」继续");
                            log("INFO", "prepare 完成时处于暂停态，等待续播");
                            return;
                        }
                        mp.start();
                        log("INFO", "开始播放：时长=" + mp.getDuration() + "ms，"
                            + "WordBoundary=" + mergedWordBoundaries.size() + " 个，"
                            + "音频=" + file.getName() + "，文本=" + etInput.getText().length() + " 字");
                        if (mergedWordBoundaries.isEmpty()) {
                            log("WARN", "⚠ WordBoundary 为空 → 高亮只能靠时间比例，可能不准");
                        }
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
                                    // 自然播放完成 → 回到初始状态，按钮变回「播放」
                                    setPlayerState(PlayerState.IDLE);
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
                                    setPlayerState(PlayerState.IDLE);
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
            setPlayerState(PlayerState.IDLE);
            tvStatus.setText("播放失败：" + t.getMessage());
            updateUiState(false);
        }
    }

    /** 当前正在进行的动作 —— 用来在 stopAll 里决定状态提示 */
    private volatile StopReason currentAction = StopReason.NONE;

    private void stopAll() {
        userStopped = true;          // 先标记，避免 stopCursorFollow 误判"还在播"
        previewMode = false;
        // 点击停止 → 播放器回到初始状态，按钮变回「播放」
        setPlayerState(PlayerState.IDLE);
        stopCursorFollow();
        hideProgress();
        DirectEdgeTTS.cancelSynthesize();  // 立刻关 WebSocket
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
        playerPrepared = false;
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
    /** 保存（下载）入口：确保有文件权限后执行。 */
    private void startSaveFlow() {
        runWithFileAccess("下载音频", new Runnable() {
            @Override public void run() { doSave(); }
        });
    }

    private void doSave() {
        if (chunks.isEmpty()) { Toast.makeText(this, "没有可保存的结果", Toast.LENGTH_SHORT).show(); return; }

        // 命名规则统一走 buildOutputBaseName()：
        // 导入的文件且文本没改过 → 用原名；否则用时间戳。
        final String currentText = etInput.getText().toString();
        final String baseName = buildOutputBaseName(currentText);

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
						// 记录产物路径 + 配置签名，下次同样的配置可直接复用
						// rememberOutput 里还会把导入名/快照立刻写盘，
						// 避免「刚导出就退出」导致重启后忘了这是导入的文件
						rememberOutput(fileAbs, etInput.getText().toString());

						// 把 WordBoundary 映射表存成伴随文件，以后从音频库加载时高亮能精确对齐
						if (fileAbs != null && fileAbs.toLowerCase(Locale.US).endsWith(".mp3")) {
							saveWordMap(fileAbs, mergedTotalDurationMs,
								etInput.getText().length(), etInput.getText().toString());
						} else {
							log("WARN", "保存路径不是 .mp3，跳过映射表：" + fileAbs);
						}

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
    /**
     * 查询 MediaStore 文件的真实绝对路径。
     * 拿不到就按「标准公共下载目录 + 文件名」拼一个（绝大多数机型这条路径是对的）。
     */
    private String queryFilePath(Uri uri) {
        String name = null;
        try (android.database.Cursor c = getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {}

        if (name == null) return null;

        // 优先拼标准公共下载目录（绝对路径）
        File guess = new File(new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS), "EdgeTTS"), name);
        return guess.getAbsolutePath();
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

        if (requestCode == REQUEST_ALL_FILES) {
            boolean granted = hasAllFilesAccess();
            final Runnable action = pendingFileAction;
            final String hint = pendingFileActionHint;
            pendingFileAction = null;
            pendingFileActionHint = null;

            if (granted) {
                log("INFO", "所有文件访问权限已开启" + (hint != null ? "（" + hint + "）" : ""));
                if (action != null) action.run();
            } else {
                log("WARN", "所有文件访问权限未授予" + (hint != null ? "（" + hint + "）" : ""));
                Toast.makeText(this,
                    hint == null ? "没有权限，操作已取消" : ("没有权限，" + hint + "已取消"),
                    Toast.LENGTH_LONG).show();
            }
            return;
        }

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
										// 登记进「文本指纹 → 标题」映射表，只增不删
										rememberImport(importedName, text);
										clearTextLostPlaceholder();
										restoringSession = true;
										etInput.setText(text);
										restoringSession = false;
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
        String snapshot;
        synchronized (logBuffer) {
            snapshot = logBuffer.length() == 0 ? "(无日志)" : logBuffer.toString();
        }
        final String text = snapshot;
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
