package io.github.myapp;

import java.util.ArrayList;
import java.util.List;

/**
 * 老夏线路没有 WordBoundary 时的近似时间轴生成器。
 *
 * <p>按中文逐字、英文逐词切 token，再按 token 字数比例把整段音频时长均分。
 * 句子级高亮和时间轴跟随大致准确；逐词精确时间戳仍需微软直连。
 * 纯计算、无 Android 依赖，方便单测。
 */
public final class TtsTiming {

    private TtsTiming() {}

    /**
     * 生成估算的词边界。
     *
     * @param text       这一段文字
     * @param durationMs 这一段音频真实时长（毫秒）
     * @param outWords   输出词文本；与 outBounds 一一对应
     * @param outBounds  输出 {startMs, endMs}，按时间递增
     */
    public static void estimate(String text, int durationMs,
                                List<String> outWords, List<long[]> outBounds) {
        if (outWords == null || outBounds == null) return;
        outWords.clear();
        outBounds.clear();
        if (text == null || text.length() == 0) return;

        List<String> tokens = tokenize(text);
        if (tokens.isEmpty()) return;

        int totalWeight = 0;
        for (String t : tokens) totalWeight += Math.max(1, t.length());
        if (totalWeight <= 0) return;

        long dur = durationMs > 0 ? durationMs : Math.max(1000L, (long) text.length() * 250L);
        int acc = 0;
        for (int i = 0; i < tokens.size(); i++) {
            String tok = tokens.get(i);
            int w = Math.max(1, tok.length());
            long start = dur * acc / totalWeight;
            acc += w;
            long end = (i == tokens.size() - 1) ? dur : dur * acc / totalWeight;
            if (end <= start) end = Math.min(dur, start + 1);
            outWords.add(tok);
            outBounds.add(new long[]{start, end});
        }
    }

    /** 中文/日文/韩文逐字，连续拉丁字母或数字合成一个词，标点各自成 token。 */
    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<String>();
        if (text == null) return tokens;
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int n = Character.charCount(cp);
            String ch = text.substring(i, i + n);
            i += n;
            if (Character.isWhitespace(cp)) {
                flushWord(word, tokens);
            } else if (isCjk(cp) || !Character.isLetterOrDigit(cp)) {
                flushWord(word, tokens);
                tokens.add(ch);
            } else {
                word.append(ch);
            }
        }
        flushWord(word, tokens);
        return tokens;
    }

    private static void flushWord(StringBuilder word, List<String> tokens) {
        if (word.length() > 0) {
            tokens.add(word.toString());
            word.setLength(0);
        }
    }

    private static boolean isCjk(int cp) {
        return (cp >= 0x3040 && cp <= 0x30FF)
            || (cp >= 0x3400 && cp <= 0x9FFF)
            || (cp >= 0xF900 && cp <= 0xFAFF)
            || (cp >= 0xAC00 && cp <= 0xD7AF)
            || (cp >= 0x20000 && cp <= 0x2FA1F);
    }
}
