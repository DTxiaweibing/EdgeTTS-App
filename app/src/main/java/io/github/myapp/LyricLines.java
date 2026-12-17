package io.github.myapp;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌词分行 + 时间分配 —— SYLT 和 LRC 两种格式共用的基础逻辑。
 *
 * 为什么单独抽出来：
 *   同一份文本要输出成两种歌词格式（SYLT 二进制帧、LRC 文本），
 *   如果各写一套分行规则，两边的断行位置迟早会不一致，
 *   播放器里就会出现「二进制歌词和文本歌词对不上」的怪现象。
 *   这里只算一次，两边共用同一批行和时间。
 *
 * 分行规则：
 *   1. 先按换行切 —— 尊重作者自己的分段
 *   2. 每段按句末标点切 —— 长段落变成一行行短句
 *   3. 还是太长就硬切 —— 避免出现超长的一行
 *   4. 纯标点 / 纯空白的行丢掉
 *
 * 时间来源：
 *   有词级边界（startMs,endMs,charPos）时，取「字符位置 ≥ 本行起点」的
 *   第一个词的时间，这样歌词出现的时刻和 App 内逐字高亮完全一致。
 *   没有边界时按字符数在总时长里线性插值兜底。
 *
 * 纯内存计算，可在任意线程调用。
 */
public final class LyricLines {

    private LyricLines() {}

    /** 一行歌词。 */
    public static final class Line {
        /** 这一行显示的文字（已去掉首尾空白）。 */
        public final String text;
        /** 这一行在原文里的起始字符位置，用来定位时间。 */
        public final int startChar;
        /** 起始毫秒时间，由 {@link #split} 计算好后填入。 */
        public long startMs;

        Line(String text, int startChar) {
            this.text = text;
            this.startChar = startChar;
        }
    }

    /** 一行最多多少字符，超过就在标点处或直接硬切。 */
    private static final int MAX_LINE_CHARS = 28;

    /** 最多输出多少行，防止极端文本生成超大帧。 */
    private static final int MAX_LINES = 3000;

    /** 句末标点：用来把长段落切成一行行。 */
    private static final String SENTENCE_END = "。！？；…!?;\n";

    /**
     * 把原文切成带时间的歌词行。
     *
     * @param fullText   原始文本
     * @param boundaries 词边界列表，每项 = {startMs, endMs, charPos}；可为 null
     * @param totalMs    音频总时长（毫秒），boundaries 为空时用来估算
     * @return 歌词行；文本为空返回空列表（不是 null）
     */
    public static List<Line> split(String fullText, List<long[]> boundaries, int totalMs) {
        List<Line> out = new ArrayList<Line>();
        if (fullText == null || fullText.isEmpty()) return out;

        int n = fullText.length();
        int i = 0;
        while (i < n && out.size() < MAX_LINES) {
            // 跳过开头的空白
            while (i < n && Character.isWhitespace(fullText.charAt(i))) i++;
            if (i >= n) break;

            int startChar = i;
            int end = i;
            while (end < n) {
                char c = fullText.charAt(end);
                // 换行：到这就断（换行本身不进歌词）
                if (c == '\n' || c == '\r') break;
                // 句末标点：连标点一起收进这一行，然后断
                if (SENTENCE_END.indexOf(c) >= 0) {
                    end++;
                    break;
                }
                // 一行太长：硬断，避免出现超长歌词条
                if (end - startChar >= MAX_LINE_CHARS) {
                    end++;
                    break;
                }
                end++;
            }
            if (end <= startChar) end = startChar + 1;
            if (end > n) end = n;

            String lineText = fullText.substring(startChar, end).trim();
            // 只有标点/空白的行不要：否则歌词里会出现孤零零的「。」
            if (hasContent(lineText)) {
                out.add(new Line(lineText, startChar));
            }
            i = end;
        }

        assignTimes(out, fullText, boundaries, totalMs);
        return out;
    }

    /**
     * 为每行分配开始时间，并做三重钳制：
     *   - 不小于 0
     *   - 不超过音频总时长（词边界异常时也不会写出「歌放完才出现」的歌词）
     *   - 严格不减（部分播放器遇到乱序时间戳会整帧丢弃）
     */
    private static void assignTimes(List<Line> lines, String fullText,
                                    List<long[]> boundaries, int totalMs) {
        boolean hasB = boundaries != null && !boundaries.isEmpty();
        long prev = 0;
        if (hasB) {
            int bi = 0;
            int bn = boundaries.size();
            for (Line ln : lines) {
                while (bi < bn && boundaries.get(bi)[2] < ln.startChar) bi++;
                long ms = (bi < bn) ? boundaries.get(bi)[0] : boundaries.get(bn - 1)[0];
                if (ms < 0) ms = 0;
                if (totalMs > 0 && ms > totalMs) ms = totalMs;
                if (ms < prev) ms = prev;
                ln.startMs = ms;
                prev = ms;
            }
        } else {
            int total = totalMs > 0 ? totalMs : 0;
            int len = fullText.length();
            if (len <= 0) len = 1;
            for (Line ln : lines) {
                long ms = (long) total * ln.startChar / len;
                if (ms < prev) ms = prev;
                ln.startMs = ms;
                prev = ms;
            }
        }
    }

    /**
     * 没有词级时间信息时，按行在总时长里线性分配时间，生成一份「估算映射表」。
     *
     * <p>导入的外部 MP3 没有 WordBoundary，歌词只能按行近似对齐。
     * 跟 {@link #split} 一样分行，保证 SYLT/LRC/PRIV 三份歌词的断行完全一致。
     *
     * @param fullText 歌词文本
     * @param totalMs  音频总时长（毫秒）
     * @return 每项 {startMs, endMs, charPos}；没有可用的行时返回空列表
     */
    public static List<long[]> buildProportionalBoundaries(String fullText, int totalMs) {
        List<long[]> out = new ArrayList<long[]>();
        List<Line> lines = split(fullText, null, totalMs);
        if (lines.isEmpty()) return out;
        int dur = Math.max(0, totalMs);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            long start = Math.max(0, line.startMs);
            if (dur > 0 && start > dur) start = dur;
            long end = (i + 1 < lines.size()) ? lines.get(i + 1).startMs : dur;
            if (end < start) end = start;
            out.add(new long[]{start, end, line.startChar});
        }
        return out;
    }

    /** 这一行是否含真正的内容（字母 / 数字 / 汉字等），纯标点不算。 */
    private static boolean hasContent(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) return true;
        }
        return false;
    }
}
