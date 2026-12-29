package io.github.myapp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 微软 Edge TTS WebSocket 协议构造/解析工具，批量合成与流式播放共用。
 * 纯 Java，无 android.* 依赖，可直接 JVM 单测。
 */
public final class EdgeTtsProtocol {

    private EdgeTtsProtocol() {}

    public static final String TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    public static final String CHROMIUM_FULL_VERSION = "143.0.3650.75";
    public static final String SEC_MS_GEC_VERSION = "2-" + CHROMIUM_FULL_VERSION;
    public static final String EDGE_URL_BASE =
        "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1";
    public static final String OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3";

    private static final byte[] AUDIO_HEADER_MARK = new byte[]{
        0x50, 0x61, 0x74, 0x68, 0x3a, 0x61, 0x75, 0x64, 0x69, 0x6f, 0x0d, 0x0a
    };

    public static String buildUrl(String trustedClientToken, String secMsGecToken) {
        return EDGE_URL_BASE + "?TrustedClientToken=" + trustedClientToken
            + "&Sec-MS-GEC=" + secMsGecToken
            + "&Sec-MS-GEC-Version=" + SEC_MS_GEC_VERSION;
    }

    public static String buildSpeechConfig(String timestamp) {
        return "X-Timestamp:" + timestamp + "\r\n" +
            "Content-Type:application/json; charset=utf-8\r\n" +
            "Path:speech.config\r\n\r\n" +
            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{" +
            "\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"true\"}," +
            "\"outputFormat\":\"" + OUTPUT_FORMAT + "\"}}}}\n";
    }

    public static String buildSsml(String locale, String voiceName, String content, int ratePercent) {
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='" +
            locale + "'>" +
            "<voice name='" + voiceName + "'>" +
            "<prosody pitch='+0Hz' rate='" + signedRate(ratePercent) +
            "' volume='+0%'>" +
            escapeXml(content) +
            "</prosody></voice></speak>";
    }

    public static String buildSsmlMessage(String requestId, String timestamp, String ssml) {
        return "X-RequestId:" + requestId + "\r\n" +
            "Content-Type:application/ssml+xml\r\n" +
            "X-Timestamp:" + timestamp + "Z\r\n" +
            "Path:ssml\r\n\r\n" + ssml;
    }

    public static String signedRate(int ratePercent) {
        return (ratePercent >= 0 ? "+" : "") + ratePercent + "%";
    }

    public static String escapeXml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;");
    }

    /** 查找 {@code Path:audio\r\n} 标记，返回其后音频帧起始下标；找不到返回 0。 */
    public static int audioFrameStart(byte[] raw) {
        if (raw == null) return 0;
        for (int i = 0; i <= raw.length - AUDIO_HEADER_MARK.length; i++) {
            boolean ok = true;
            for (int j = 0; j < AUDIO_HEADER_MARK.length; j++) {
                if (raw[i + j] != AUDIO_HEADER_MARK[j]) { ok = false; break; }
            }
            if (ok) return i + AUDIO_HEADER_MARK.length;
        }
        return 0;
    }

    /**
     * 解析 audio.metadata 里的 WordBoundary。
     * 返回 [{startMs, endMs}]；词文本依次追加到 wordsOut（与返回值一一对应）。
     */
    public static List<long[]> parseWordBoundaries(String message, List<String> wordsOut) {
        List<long[]> out = new ArrayList<long[]>();
        if (message == null || !message.contains("Path:audio.metadata")) return out;
        int idx = message.indexOf('{');
        if (idx < 0) return out;
        try {
            JSONObject jo = JSON.parseObject(message.substring(idx));
            if (jo == null) return out;
            JSONArray arr = jo.getJSONArray("Metadata");
            if (arr == null) return out;
            List<long[]> parsed = new ArrayList<long[]>();
            List<String> texts = new ArrayList<String>();
            for (int i = 0; i < arr.size(); i++) {
                JSONObject md = arr.getJSONObject(i);
                if (md == null || !"WordBoundary".equals(md.getString("Type"))) continue;
                JSONObject data = md.getJSONObject("Data");
                if (data == null) continue;
                long offMs = data.getLongValue("Offset") / 10000;
                long durMs = data.getLongValue("Duration") / 10000;
                parsed.add(new long[]{offMs, offMs + durMs});
                texts.add(wordText(data));
            }
            out.addAll(parsed);
            if (wordsOut != null) wordsOut.addAll(texts);
            return out;
        } catch (Exception e) {
            return new ArrayList<long[]>();
        }
    }

    private static String wordText(JSONObject data) {
        String word = null;
        try {
            Object t = data.get("text");
            if (t instanceof JSONObject) {
                word = ((JSONObject) t).getString("Text");
            } else if (t != null) {
                word = String.valueOf(t);
            }
            if (word == null) word = data.getString("Text");
        } catch (Exception ignored) {
            // 单个词文本缺失不该影响其它词条解析，按空串处理
        }
        return word != null ? word : "";
    }

    public static boolean isTurnEnd(String message) {
        return message != null && message.contains("Path:turn.end");
    }
}
