package io.github.myapp;

import java.util.ArrayList;
import java.util.List;

/**
 * 老夏线路没有 WordBoundary 时的近似时间轴生成器。
 *
 * <p>按中文逐字、英文逐词、标点停顿分别计权，再按整段音频时长缩放。
 * 首尾静音也计入总权重：第一个词从 0 开始高亮，最后一个词结束对齐音频末尾，
 * 中间词的起点尽量贴近真实停顿与语速。纯计算、无 Android 依赖，方便单测。
 */
public final class TtsTiming {

    /** 首尾静音的等效权重（约 180ms / 590ms，按普通中文语速换算）。 */
    private static final double LEAD_SILENCE_WEIGHT = 1.0;
    private static final double TRAIL_SILENCE_WEIGHT = 3.2;
    private static final double COMMA_PAUSE_WEIGHT = 1.9;
    private static final double SENTENCE_PAUSE_WEIGHT = 3.5;
    private static final double OTHER_PUNCT_WEIGHT = 0.2;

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

        double[] weights = new double[tokens.size()];
        double totalWeight = LEAD_SILENCE_WEIGHT + TRAIL_SILENCE_WEIGHT;
        for (int i = 0; i < tokens.size(); i++) {
            weights[i] = weightOf(tokens.get(i));
            totalWeight += weights[i];
        }
        if (totalWeight <= 0) return;

        long dur = durationMs > 0 ? durationMs : Math.max(1000L, (long) text.length() * 250L);
        int last = tokens.size() - 1;
        double acc = 0.0;
        for (int i = 0; i < tokens.size(); i++) {
            double startWeight = (i == 0) ? 0.0 : LEAD_SILENCE_WEIGHT + acc;
            acc += weights[i];
            double endWeight = (i == last) ? totalWeight : LEAD_SILENCE_WEIGHT + acc;
            long start = (long) Math.floor(dur * startWeight / totalWeight);
            long end = (long) Math.floor(dur * endWeight / totalWeight);
            if (i == last) end = dur;
            if (i > 0 && start < outBounds.get(i - 1)[1]) start = outBounds.get(i - 1)[1];
            if (end <= start) end = Math.min(dur, start + 1);
            outWords.add(tokens.get(i));
            outBounds.add(new long[]{start, end});
        }
    }

    private static double weightOf(String tok) {
        int cp = tok.codePointAt(0);
        if (isCjk(cp)) return 1.0;
        if (tok.length() == 1 && !Character.isLetterOrDigit(cp)) {
            char c = tok.charAt(0);
            if (isSentenceEnd(c)) return SENTENCE_PAUSE_WEIGHT;
            if (isCommaPause(c)) return COMMA_PAUSE_WEIGHT;
            return OTHER_PUNCT_WEIGHT;
        }
        if (isAllDigits(tok)) {
            return Math.max(1.3, Math.min(4.5, tok.length() * 0.9));
        }
        return Math.max(1.3, Math.min(4.5, 0.6 + 0.32 * tok.length()));
    }

    private static boolean isSentenceEnd(char c) {
        return c == '。' || c == '！' || c == '？' || c == '\n'
            || c == '.' || c == '!' || c == '?' || c == '…';
    }

    private static boolean isCommaPause(char c) {
        return c == '，' || c == ',' || c == '、' || c == '：' || c == ':'
            || c == '；' || c == ';';
    }

    private static boolean isAllDigits(String tok) {
        for (int i = 0; i < tok.length(); i++) {
            if (!Character.isDigit(tok.charAt(i))) return false;
        }
        return tok.length() > 0;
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
