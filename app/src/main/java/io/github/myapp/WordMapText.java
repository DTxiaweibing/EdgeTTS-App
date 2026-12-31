package io.github.myapp;

import java.util.List;

/**
 * 映射表文本（.ttsmap 格式）的构造器 —— 本地 PRIV 帧与云端同步共用同一种文本。
 *
 * <p>原来这段拼接只存在于 MainActivity；导入 MP3 重新加工时也要产出同样的文本，
 * 抽到这里避免两边格式分叉（行首字段顺序、Base64 编码方式必须完全一致）。
 */
public final class WordMapText {

    private WordMapText() {}

    /**
     * 构造映射表纯文本。
     *
     * @param totalDurationMs 媒体总时长（毫秒）
     * @param textLen         原文长度；传负数时按 fullText.length() 计算
     * @param fullText        原文
     * @param boundaries      词边界，每项 {startMs, endMs, charPos}
     * @return 映射表文本；边界为空时返回 null
     */
    public static String build(int totalDurationMs, int textLen, String fullText,
                               List<long[]> boundaries) {
        return build(totalDurationMs, textLen, fullText, boundaries, fullText);
    }

    /**
     * 构造映射表纯文本：原文用展示文本，指纹可来自带标记的原始文本。
     *
     * @param totalDurationMs 媒体总时长（毫秒）
     * @param textLen         展示文本长度；传负数时按 displayText.length() 计算
     * @param displayText     展示给用户的原文（不含标记）
     * @param boundaries      词边界，每项 {startMs, endMs, charPos}
     * @param hashSourceText  指纹来源原文；为 null 时用 displayText
     * @return 映射表文本；边界为空时返回 null
     */
    public static String build(int totalDurationMs, int textLen, String displayText,
                               List<long[]> boundaries, String hashSourceText) {
        if (boundaries == null || boundaries.isEmpty()) return null;
        String text = displayText == null ? "" : displayText;
        int len = textLen < 0 ? text.length() : textLen;
        String hashSource = hashSourceText == null ? text : hashSourceText;
        StringBuilder sb = new StringBuilder();
        String b64 = "";
        try {
            b64 = java.util.Base64.getEncoder().encodeToString(
                text.getBytes("UTF-8"));
        } catch (Throwable ignored) {}
        sb.append(totalDurationMs).append('|')
          .append(len).append('|')
          .append(textHash(hashSource)).append('|')
          .append(b64).append('\n');
        for (long[] wb : boundaries) {
            if (wb == null || wb.length < 3) continue;
            sb.append(wb[0]).append(',').append(wb[1]).append(',').append(wb[2]).append('\n');
        }
        return sb.toString();
    }

    /** 文本 MD5 指纹，与 MainActivity.textHash 的格式保持一致。 */
    private static String textHash(String text) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest((text == null ? "" : text).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(text == null ? 0 : text.length());
        }
    }
}
