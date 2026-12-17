package io.github.myapp;

import java.util.List;

/**
 * LRC 格式歌词文本生成器 —— 用于写进 USLT 帧。
 *
 * 为什么需要它（关键背景）：
 *   AIMP 官方开发者明确说明过：AIMP 读的是 USLT 帧，而且要求里面装的是
 *   「LRC 兼容格式」的文本；SYLT 标准帧目前极少数播放器支持。
 *   所以只写 SYLT，AIMP 这类播放器要么没歌词，要么显示成一大坨纯文本
 *   完全不滚动。补一份 LRC 文本进 USLT，它们才能正常逐行滚动。
 *
 * LRC 格式（最通用的一种）：
 *   [mm:ss.xx] 一行歌词
 *   例如 [00:03.01]第一章 有效氯的基本概念
 *
 * 兼容性说明：
 *   - 毫秒用两位（厘秒）就够了，几乎所有播放器都认；三位也有人用，
 *     但少数老播放器解析会出错，所以这里固定两位。
 *   - 时间戳必须升序，否则部分播放器直接不滚动。
 *   - 只输出时间行，不写 [ti:]/[ar:] 这些元信息：
 *     AIMP 会优先用音频自己的标签，写进去反而可能覆盖显示。
 *
 * 纯字符串拼接，可在任意线程调用。
 */
public final class LrcLyrics {

    private LrcLyrics() {}

    /**
     * 生成 LRC 文本。
     *
     * @param fullText   原始文本
     * @param boundaries 词边界列表，每项 = {startMs, endMs, charPos}；可为 null
     * @param totalMs    音频总时长（毫秒）
     * @return LRC 文本；没有可用歌词时返回 null
     */
    public static String buildText(String fullText, List<long[]> boundaries, int totalMs) {
        List<LyricLines.Line> lines = LyricLines.split(fullText, boundaries, totalMs);
        if (lines.isEmpty()) return null;

        StringBuilder sb = new StringBuilder(lines.size() * 40);
        long prev = -1;
        for (LyricLines.Line ln : lines) {
            String t = ln.text;
            if (t == null || t.isEmpty()) continue;

            long ms = ln.startMs;
            if (ms < 0) ms = 0;
            // 双重保险：LyricLines 已经钳制过，这里再挡一次乱序
            if (ms < prev) ms = prev;
            prev = ms;

            appendTimeTag(sb, ms);
            sb.append(t).append('\n');
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * 从 LRC 文本还原成「纯歌词」文本（去掉行首的 [mm:ss.xx] 时间标签）。
     *
     * <p>导入外部 MP3 时，USLT 帧里通常是一份 LRC；把它还原成纯文本填进输入框，
     * 用户可以直接改歌词、再点生成写回同一份 MP3。没有时间标签时原样返回。
     *
     * @param lrc 歌词文本（可能为 LRC）
     * @return 纯文本歌词；输入为空或无可用行时返回空串
     */
    public static String toPlainText(String lrc) {
        if (lrc == null || lrc.trim().isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = lrc.split("\\r?\\n");
        for (String line : lines) {
            String s = line == null ? "" : line.trim();
            // 去掉行首连续的时间标签 / 元信息标签（如 [00:03.01] [ar:xxx]）
            while (s.startsWith("[")) {
                int close = s.indexOf(']');
                if (close <= 0) break;
                s = s.substring(close + 1).trim();
            }
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }

    /** 追加一个 [mm:ss.xx] 时间标签（毫秒按规定截成两位厘秒）。 */
    private static void appendTimeTag(StringBuilder sb, long ms) {
        long totalSec = ms / 1000L;
        long minute = totalSec / 60L;
        long second = totalSec % 60L;
        long centi = (ms % 1000L) / 10L;   // 毫秒 → 两位厘秒

        sb.append('[');
        // 分钟至少两位；超过 99 分钟就自然变三位，播放器也能认
        if (minute < 10) sb.append('0');
        sb.append(minute).append(':');
        if (second < 10) sb.append('0');
        sb.append(second).append('.');
        if (centi < 10) sb.append('0');
        sb.append(centi).append(']');
    }
}
