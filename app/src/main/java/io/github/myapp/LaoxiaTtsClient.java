// standards-exempt: 第三方 HTTP 接口客户端，含请求重试/取消/流式落盘，按资源生命周期组织，不拆纯函数外壳
package io.github.myapp;

import com.alibaba.fastjson.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 老夏语音工坊 TTS 客户端（公开免费接口，兼容 OpenAI TTS 格式）。
 *
 * POST https://api.laoxiaapp.dpdns.org/v1/audio/speech
 * 返回 24kHz / 48kbps 单声道 MP3，与微软直连输出格式一致。
 *
 * 错误处理：
 *   - 429：读 Retry-After，等窗口过去重试一次；仍失败则抛给上层自动切回微软直连
 *   - 其他 HTTP / 网络错误：抛异常，由上层决定重试或切回直连
 *   - 取消：stopAll 调 {@link #cancel()}，会断开当前连接并中止等待
 */
public final class LaoxiaTtsClient {

    private LaoxiaTtsClient() {}

    public static final String ENDPOINT = "https://api.laoxiaapp.dpdns.org/v1/audio/speech";
    private static final int MAX_RATE_LIMIT_RETRIES = 1;
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 120000;
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 14) okhttp/4.12.0";

    private static volatile boolean cancelled = false;
    private static volatile HttpURLConnection activeConn = null;

    public static void cancel() {
        cancelled = true;
        HttpURLConnection c = activeConn;
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    public static void resetCancel() {
        cancelled = false;
    }

    public static boolean isCancelled() {
        return cancelled;
    }

    /** 语速百分比（-50..50）换算成接口 speed 倍数（0.5..1.5）。 */
    public static double speedFromRate(int ratePercent) {
        int r = Math.max(-50, Math.min(50, ratePercent));
        return Math.round((1.0 + r / 100.0) * 100.0) / 100.0;
    }

    /** 音调 Hz 转接口字符串：+10 / -10 / 0。 */
    public static String pitchParam(int pitchHz) {
        int v = TtsRouteSettings.clampPitch(pitchHz);
        return (v > 0 ? "+" : "") + v;
    }

    /** 组装请求 JSON（拆成纯函数方便单测）。 */
    public static String buildBody(String voice, String content, int ratePercent,
                                   int pitchHz, String style) {
        JSONObject o = new JSONObject();
        o.put("input", content == null ? "" : content);
        o.put("voice", voice == null ? "zh-CN-XiaoxiaoNeural" : voice);
        o.put("speed", speedFromRate(ratePercent));
        o.put("pitch", pitchParam(pitchHz));
        o.put("style", TtsRouteSettings.isValidStyle(style) ? style : "general");
        return o.toJSONString();
    }

    /** 解析 429 的 Retry-After 秒数，非法值按 30 秒处理。 */
    public static int parseRetryAfterSeconds(String header) {
        if (header == null) return 30;
        try {
            int s = Integer.parseInt(header.trim());
            if (s < 1) return 1;
            return Math.min(s, 120);
        } catch (Throwable ignored) {
            return 30;
        }
    }

    /** 从错误响应里提取可读消息。 */
    public static String parseErrorMessage(String body, int status) {
        String raw = body == null ? "" : body.trim();
        try {
            if (raw.startsWith("{")) {
                JSONObject o = JSONObject.parseObject(raw);
                JSONObject err = o == null ? null : o.getJSONObject("error");
                String msg = err == null ? null : err.getString("message");
                if (msg != null && msg.length() > 0) {
                    return "老夏线路 " + status + "：" + msg;
                }
            }
        } catch (Throwable ignored) {}
        if (raw.length() > 0) {
            if (raw.length() > 160) raw = raw.substring(0, 160) + "…";
            return "老夏线路 " + status + "：" + raw;
        }
        return "老夏线路请求失败（HTTP " + status + "）";
    }

    /**
     * 合成一段文字并写入 outputFile。
     *
     * @throws Exception 网络/接口错误；若是用户停止，isCancelled() 为 true
     */
    public static void synthesize(String voice, String content, File outputFile,
                                  int ratePercent, int pitchHz, String style,
                                  List<String> log) throws Exception {
        String body = buildBody(voice, content, ratePercent, pitchHz, style);
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        int rateLimitRetries = 0;
        while (true) {
            if (cancelled) throw new IOException("已取消");
            HttpURLConnection conn = null;
            try {
                conn = openConnection(payload);
                int code = conn.getResponseCode();
                if (code == 200) {
                    writeResponse(conn, outputFile);
                    return;
                }
                String errBody = readText(conn.getErrorStream(), 4096);
                if (code == 429 && rateLimitRetries < MAX_RATE_LIMIT_RETRIES) {
                    rateLimitRetries++;
                    int waitSec = parseRetryAfterSeconds(conn.getHeaderField("Retry-After"));
                    appendLog(log, "老夏线路 429 限流，" + waitSec + " 秒后重试");
                    sleepInterruptible(waitSec * 1000L + 300L);
                    continue;
                }
                throw new IOException(parseErrorMessage(errBody, code));
            } catch (IOException e) {
                if (cancelled) throw new IOException("已取消", e);
                throw e;
            } finally {
                if (activeConn == conn) activeConn = null;
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static HttpURLConnection openConnection(byte[] payload) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "audio/mpeg, application/json, */*");
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setFixedLengthStreamingMode(payload.length);
        activeConn = conn;
        OutputStream os = conn.getOutputStream();
        try {
            os.write(payload);
            os.flush();
        } finally {
            try { os.close(); } catch (Throwable ignored) {}
        }
        return conn;
    }

    private static void writeResponse(HttpURLConnection conn, File outputFile) throws IOException {
        if (outputFile.exists()) outputFile.delete();
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        InputStream in = conn.getInputStream();
        FileOutputStream fos = new FileOutputStream(outputFile);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelled) throw new IOException("已取消");
                fos.write(buf, 0, n);
            }
            fos.flush();
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
            try { in.close(); } catch (Throwable ignored) {}
        }
        if (!outputFile.exists() || outputFile.length() <= 0) {
            try { outputFile.delete(); } catch (Throwable ignored) {}
            throw new IOException("老夏线路返回了空音频");
        }
    }

    private static String readText(InputStream in, int maxBytes) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0 && bos.size() < maxBytes) {
                bos.write(buf, 0, Math.min(n, maxBytes - bos.size()));
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static void sleepInterruptible(long ms) throws IOException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (cancelled) throw new IOException("已取消");
            long left = end - System.currentTimeMillis();
            try {
                Thread.sleep(Math.max(1, Math.min(200, left)));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IOException("已取消", ie);
            }
        }
        if (cancelled) throw new IOException("已取消");
    }

    private static void appendLog(List<String> log, String msg) {
        if (log != null) log.add(msg);
    }
}
