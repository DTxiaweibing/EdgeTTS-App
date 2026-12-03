package io.github.myapp;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import io.github.whitemagic2014.tts.EdgeGec;
import io.github.whitemagic2014.tts.EdgeTtsClock;
import io.github.whitemagic2014.tts.bean.Voice;

/**
 * Edge TTS WebSocket 直连实现。
 * 协议流程：connect → send config → send SSML → receive audio until turn.end → close
 */
public class DirectEdgeTTS {

    private static final byte[] AUDIO_HEADER_MARK = new byte[]{
		0x50, 0x61, 0x74, 0x68, 0x3a, 0x61, 0x75, 0x64, 0x69, 0x6f, 0x0d, 0x0a
    };

    private static final String EDGE_URL_BASE =
	"wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1";
    private static final String TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final String CHROMIUM_FULL_VERSION = "143.0.3650.75";
    private static final String SEC_MS_GEC_VERSION = "2-" + CHROMIUM_FULL_VERSION;

    private static final AtomicBoolean cancel = new AtomicBoolean(false);
    public static void cancelSynthesize() { cancel.set(true); }
    public static boolean isCancelled() { return cancel.get(); }
    public static void resetCancel() { cancel.set(false); }

    /** 上一次 synthesize 的 WordBoundary（ms 单位，段内绝对时间）。每个元素 [startMs, endMs]。 */
    public static final List<long[]> lastWordBoundaries = new ArrayList<long[]>();
    /** 与 lastWordBoundaries 一一对应的词文本（Edge 返回的原始 word）。 */
    public static final List<String> lastWordTexts = new ArrayList<String>();

    // ===== 动态音色列表 =====
    private static final String VOICE_LIST_URL =
	"https://speech.platform.bing.com/consumer/speech/synthesize/readaloud/voices/list" +
	"?trustedclienttoken=6A5AA1D4EAFF4E9FB37E23D68491D6F4";

    /** 从 Edge 服务器拉完整音色 JSON，失败返回 null。 */
    public static String fetchVoices() {
        try {
            long ticks = EdgeTtsClock.getAdjustedTicks();
            String token = EdgeGec.generateToken(ticks);
            String url = VOICE_LIST_URL + "&Sec-MS-GEC=" + token +
				"&Sec-MS-GEC-Version=" + SEC_MS_GEC_VERSION;
            java.net.HttpURLConnection conn =
				(java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent",
									"Mozilla/5.0 Chrome/143.0.0.0 Edg/143.0.0.0");
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Origin",
									"chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold");
            int code = conn.getResponseCode();
            if (code != 200) {
                android.util.Log.e("DirectEdgeTTS", "fetchVoices HTTP " + code);
                return null;
            }
            java.io.BufferedReader r = new java.io.BufferedReader(
				new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            android.util.Log.e("DirectEdgeTTS", "fetchVoices 失败: " + t.getMessage());
            return null;
        }
    }

    // ======================= synthesize =======================

    public static void synthesize(Voice voice, String content, File outputFile,
                                  int connectTimeoutMs, List<String> edgeLog) throws Exception {
        synthesize(voice, content, outputFile, connectTimeoutMs, edgeLog, 0);
    }

    /**
     * 合成入口：失败自动重试 3 次（每次重新对时 + 重新生成 token）。
     */
    public static void synthesize(Voice voice, String content, File outputFile,
                                  int connectTimeoutMs, List<String> edgeLog,
                                  int ratePercent) throws Exception {
        synthesize(voice, content, outputFile, connectTimeoutMs, edgeLog, ratePercent, 130);
    }

    /** 带音量（0~150%）的合成入口。 */
    public static void synthesize(Voice voice, String content, File outputFile,
                                  int connectTimeoutMs, List<String> edgeLog,
                                  int ratePercent, int volumePercent) throws Exception {
        resetCancel();

        Exception last = null;
        String lastDetail = "未知错误";

        for (int attempt = 1; attempt <= 3; attempt++) {
            if (cancel.get()) return;
            try {
                synthesizeOnce(voice, content, outputFile, connectTimeoutMs, edgeLog,
                               ratePercent, volumePercent);
                return;
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                last = e;
                lastDetail = e.getMessage();
                appendLog(edgeLog, "第 " + attempt + "/3 次连接失败：" + lastDetail);
                if (cancel.get()) return;
                if (attempt < 3) {
                    // 重新和服务器对时：手机时间不准会导致 Sec-MS-GEC 被拒（403）
                    EdgeTtsClock.resetSync();
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
        throw new RuntimeException("连接 Edge 语音失败（已重试 3 次）：" + lastDetail, last);
    }

    /** 单次连接 + 合成。失败时抛出带具体原因的异常。 */
    private static void synthesizeOnce(Voice voice, String content, File outputFile,
                                       int connectTimeoutMs, List<String> edgeLog,
                                       int ratePercent, int volumePercent) throws Exception {
        lastWordBoundaries.clear();
        lastWordTexts.clear();

        // 1. 构造 URL + token
        String url;
        try {
            long ticks = EdgeTtsClock.getAdjustedTicks();
            String token = EdgeGec.generateToken(ticks);
            url = EDGE_URL_BASE + "?TrustedClientToken=" + TRUSTED_CLIENT_TOKEN +
				"&Sec-MS-GEC=" + token + "&Sec-MS-GEC-Version=" + SEC_MS_GEC_VERSION;
            appendLog(edgeLog, "token OK, 本地时间=" + dateToString(new Date()) + ", ticks=" + ticks);
        } catch (Throwable t) {
            url = EDGE_URL_BASE + "?TrustedClientToken=" + TRUSTED_CLIENT_TOKEN;
            appendLog(edgeLog, "token 生成失败，fallback 无 token: " + t);
        }

        // 2. headers
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold");
        headers.put("User-Agent", "Mozilla/5.0 Chrome/143.0.0.0 Edg/143.0.0.0");
        headers.put("Accept-Encoding", "gzip, deflate, br, zstd");
        headers.put("Accept-Language", "en-US,en;q=0.9");

        // 3. 清理输出
        if (outputFile.exists()) outputFile.delete();
        outputFile.getParentFile().mkdirs();

        final CountDownLatch done = new CountDownLatch(1);
        final List<String> errors = new ArrayList<String>();
        final boolean[] connected = {false};
        final Exception[] connectError = {null};

        final WebSocketClient client = new WebSocketClient(
			new URI(url), new Draft_6455(), headers, connectTimeoutMs) {

            private FileOutputStream fos = null;

            @Override
            public void onOpen(ServerHandshake handshakedata) {
                connected[0] = true;
                appendLog(edgeLog, "onOpen: " + handshakedata.getHttpStatus());
            }

            @Override
            public void onMessage(String message) {
                if (cancel.get()) { done.countDown(); return; }
                appendLog(edgeLog, "onMessage: " + message.substring(0, Math.min(120, message.length())));
                if (message.contains("Path:turn.end")) {
                    appendLog(edgeLog, "turn.end");
                    done.countDown();
                } else if (message.contains("Path:audio.metadata")) {
                    try {
                        int idx = message.indexOf('{');
                        if (idx >= 0) {
                            JSONObject jo = JSON.parseObject(message.substring(idx));
                            com.alibaba.fastjson.JSONArray arr = jo.getJSONArray("Metadata");
                            if (arr != null) {
                                for (int i = 0; i < arr.size(); i++) {
                                    JSONObject md = arr.getJSONObject(i);
                                    if ("WordBoundary".equals(md.getString("Type"))) {
                                        JSONObject data = md.getJSONObject("Data");
                                        long offMs = data.getLongValue("Offset") / 10000;
                                        long durMs = data.getLongValue("Duration") / 10000;
                                        lastWordBoundaries.add(new long[]{offMs, offMs + durMs});
                                        // Edge 的 metadata：Data.text 是个对象 {Text, Length, BoundaryType}
                                        String word = null;
                                        try {
                                            Object t = data.get("text");
                                            if (t instanceof com.alibaba.fastjson.JSONObject) {
                                                word = ((com.alibaba.fastjson.JSONObject) t).getString("Text");
                                            } else if (t != null) {
                                                word = String.valueOf(t);
                                            }
                                            if (word == null) word = data.getString("Text");
                                        } catch (Throwable ignored) {}
                                        lastWordTexts.add(word != null ? word : "");
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        appendLog(edgeLog, "metadata err: " + e.getMessage());
                    }
                }
            }

            @Override
            public void onMessage(ByteBuffer bytes) {
                if (!connected[0]) return;
                try {
                    byte[] raw = bytes.array();
                    int skip = -1;
                    for (int i = 0; i <= raw.length - AUDIO_HEADER_MARK.length; i++) {
                        boolean ok = true;
                        for (int j = 0; j < AUDIO_HEADER_MARK.length; j++) {
                            if (raw[i + j] != AUDIO_HEADER_MARK[j]) { ok = false; break; }
                        }
                        if (ok) { skip = i + AUDIO_HEADER_MARK.length; break; }
                    }
                    if (skip == -1) skip = 0;
                    if (fos == null) fos = new FileOutputStream(outputFile);
                    fos.write(raw, skip, raw.length - skip);
                    fos.flush();
                } catch (Exception e) {
                    appendLog(edgeLog, "audio write err: " + e.getMessage());
                    errors.add("write: " + e.getMessage());
                    done.countDown();
                }
            }

            @Override
            public void onClose(int code, String reason, boolean remote) {
                appendLog(edgeLog, "onClose: code=" + code + " reason=" + reason);
                if (code == 1007) errors.add("语音不存在或无法合成 (code 1007)");
                if (fos != null) { try { fos.close(); fos = null; } catch (Exception ignored) {} }
                done.countDown();
            }

            @Override
            public void onError(Exception ex) {
                connectError[0] = ex;
                StringWriter sw = new StringWriter();
                ex.printStackTrace(new PrintWriter(sw));
                appendLog(edgeLog, "onError: " + describe(ex));
                errors.add(describe(ex));
            }
        };

        // 4. 连接
        try {
            client.connectBlocking();
        } catch (Throwable t) {
            connectError[0] = (t instanceof Exception) ? (Exception) t : new Exception(t);
            appendLog(edgeLog, "connectBlocking 异常: " + t);
        }
        if (!client.isOpen()) {
            String why;
            if (!errors.isEmpty()) {
                why = errors.get(errors.size() - 1);
            } else if (connectError[0] != null) {
                why = describe(connectError[0]);
            } else {
                why = "握手被拒绝/无响应";
            }
            try { client.close(); } catch (Exception ignored) {}
            throw new RuntimeException("websocket 连接失败, readyState="
									   + client.getReadyState() + "，原因：" + why, connectError[0]);
        }

        // 5. 发 config + SSML
        String dateStr = dateToString(new Date());
        String reqId = UUID.randomUUID().toString().replace("-", "");

        String audioFormat = "X-Timestamp:" + dateStr + "\r\n" +
			"Content-Type:application/json; charset=utf-8\r\n" +
			"Path:speech.config\r\n\r\n" +
			"{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{" +
			"\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"true\"}," +
			"\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\n";

        String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='" +
			voice.getLocale() + "'>" +
			"<voice name='" + voice.getName() + "'>" +
			"<prosody pitch='+0Hz' rate='" + signedRate(ratePercent)
			+ "' volume='" + signedVolume(volumePercent) + "'>" +
			escapeXml(content) +
			"</prosody></voice></speak>";

        String ssmlHeadersPlusData = "X-RequestId:" + reqId + "\r\n" +
			"Content-Type:application/ssml+xml\r\n" +
			"X-Timestamp:" + dateStr + "Z\r\n" +
			"Path:ssml\r\n\r\n" + ssml;

        client.send(audioFormat);
        client.send(ssmlHeadersPlusData);

        // 6. 等待
        try {
            while (!cancel.get() && !done.await(1, TimeUnit.SECONDS)) { /* 轮询 */ }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }

        // 7. 关闭 + 检查
        try { client.close(); } catch (Exception ignored) {}

        if (cancel.get()) return; // 外部取消不算错误

        if (!outputFile.exists() || outputFile.length() == 0) {
            throw new RuntimeException("输出文件为空或不存在" +
									   (errors.size() > 0 ? "，Edge 错误: " + errors.get(0) : ""));
        }
        if (errors.size() > 0) {
            throw new RuntimeException("Edge TTS 错误: " + errors.get(0));
        }
    }

    // ===== 工具方法 =====
    private static void appendLog(List<String> log, String msg) {
        log.add(msg);
        android.util.Log.d("DirectEdgeTTS", msg);
    }

    /** 把底层异常翻译成可读原因，方便在「运行日志」里定位问题。 */
    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String msg = t.getClass().getSimpleName() + ": " + t.getMessage();
        String lower = msg.toLowerCase(Locale.US);
        if (lower.contains("403")) {
            msg += "（服务器拒绝连接：多为手机系统时间不准，或网络被拦截）";
        } else if (t instanceof java.net.UnknownHostException) {
            msg += "（域名解析失败，请检查网络）";
        } else if (lower.contains("timeout") || lower.contains("timed out")) {
            msg += "（连接超时，请检查网络）";
        } else if (lower.contains("ssl") || lower.contains("certificate")) {
            msg += "（TLS 握手失败，请检查系统时间和网络）";
        }
        return msg;
    }

    /**
     * 音量换算：调用方传的是「实际音量百分比」0~200（100 = 原始音量），
     * SSML 的 volume 参数接受的是「相对变化量」-100%~+100%。
     * 所以直接减去 100 即可：130% → +30%，50% → -50%，200% → +100%。
     */
    /**
     * SSML 音量：固定用 +100%（即 200% 原始音量）合成。
     *
     * 这样做是为了「大音量合成、小音量播放」：
     * 生成时一次性把音量做满，播放时用 MediaPlayer 增益按比例衰减，
     * 于是 0~200% 全范围都能实时调节，拖动音量条立刻能听出变化。
     *
     * 实测 Edge 原始输出峰值只到 -1.6dB 左右，放大到 +100% 后削波约 0.02%，
     * 人耳基本听不出失真。
     */
    public static final int SYNTH_VOLUME_BOOST = 200;

    /** SSML 里的 volume 参数：固定 +100%，对应 200% 实际音量。 */
    private static String signedVolume() {
        return "+100%";
    }

    /** 保留旧签名以兼容（参数被忽略，一律用满音量合成）。 */
    private static String signedVolume(int ignoredVolumePercent) {
        return signedVolume();
    }

    private static String signedRate(int ratePercent) {
        return (ratePercent >= 0 ? "+" : "") + ratePercent + "%";
    }

    private static String escapeXml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
			.replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String dateToString(Date d) {
        return new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT'Z (zzzz)", Locale.ENGLISH).format(d);
    }
}

