package io.github.myapp;

import java.util.ArrayList;

/**
 * 多音字与停顿标记解析器（纯 Java，无 Android 依赖）。
 *
 * <p>语法：
 * <ul>
 *   <li>多音字：{@code 原字(同音字)}，圆括号半角/全角可混用；</li>
 *   <li>停顿：{@code [停]} → 合成 {@code ，}，{@code [停停]} → 合成 {@code 。}，方括号半角/全角须同类配对；</li>
 *   <li>转义：{@code \} 后紧跟 {@code ( （ [ ［ \} 时，反斜杠被消耗，后一字符按字面量保留。</li>
 * </ul>
 * 解析只做一次从左到右扫描，不使用正则。
 */
public final class SpeechMarkup {

    private SpeechMarkup() {}

    /**
     * 解析带标记原文。
     *
     * @param rawText 带标记原文，null 按空串处理
     * @return 解析结果（display/synth 文本、synth→display 映射、计数与 raw 定位信息）
     */
    public static Result parse(String rawText) {
        String raw = rawText == null ? "" : rawText;
        Scanner scanner = new Scanner(raw);
        scanner.scan();
        return scanner.build();
    }

    /** 解析结果（不可变）。 */
    public static final class Result {
        /** 带标记原文（null 已归一为 ""）。 */
        public final String rawText;
        /** 干净显示文本（界面/歌词/导出/云端）。 */
        public final String displayText;
        /** 送合成文本。 */
        public final String synthText;
        /** 长度 == synthText.length()；值为对应显示下标，停顿标点为 -1。 */
        public final int[] synthToDisplay;
        /** 多音字标记个数。 */
        public final int polyphoneCount;
        /** 停顿标记个数。 */
        public final int pauseCount;

        private final int[] displayRawStart;
        private final int[] displayRawEnd;

        private Result(String rawText, String displayText, String synthText,
                       int[] synthToDisplay, int[] displayRawStart, int[] displayRawEnd,
                       int polyphoneCount, int pauseCount) {
            this.rawText = rawText;
            this.displayText = displayText;
            this.synthText = synthText;
            this.synthToDisplay = synthToDisplay;
            this.displayRawStart = displayRawStart;
            this.displayRawEnd = displayRawEnd;
            this.polyphoneCount = polyphoneCount;
            this.pauseCount = pauseCount;
        }

        public boolean hasMarkers() {
            return polyphoneCount > 0 || pauseCount > 0;
        }

        /** synth 下标 → 向后第一个已映射的显示下标；找不到返回 displayText.length()。 */
        public int displayIndexFor(int synthIndex) {
            int len = synthToDisplay.length;
            for (int j = Math.max(synthIndex, 0); j < len; j++) {
                int d = synthToDisplay[j];
                if (d >= 0) return d;
            }
            return displayText.length();
        }

        /** synth 半开区间 [start, endExclusive) → 最后一个已映射的显示下标 + 1；整段无映射返回 displayIndexFor(synthStart)。 */
        public int displayEndFor(int synthStart, int synthEndExclusive) {
            int start = Math.max(synthStart, 0);
            int end = Math.min(synthEndExclusive, synthToDisplay.length);
            for (int j = end - 1; j >= start; j--) {
                int d = synthToDisplay[j];
                if (d >= 0) return d + 1;
            }
            return displayIndexFor(synthStart);
        }

        /** 预览截断用：保留映射到的显示下标 < maxDisplayChars 的 synth 前缀（d == -1 的停顿标点算前面内容，保留）。 */
        public String synthPrefixForDisplay(int maxDisplayChars) {
            if (maxDisplayChars <= 0) return "";
            int len = synthToDisplay.length;
            for (int j = 0; j < len; j++) {
                if (synthToDisplay[j] >= maxDisplayChars) return synthText.substring(0, j);
            }
            return synthText;
        }

        /** 显示下标 → raw 起始下标；用于流式收完前输入框仍是 raw 时的高亮定位。 */
        public int rawIndexForDisplay(int displayIndex) {
            if (displayIndex <= 0) return 0;
            if (displayIndex >= displayText.length()) return rawText.length();
            return displayRawStart[displayIndex];
        }
    }

    /** 单次扫描状态：StringBuilder 累积文本，临时列表累积映射与 raw 下标。 */
    private static final class Scanner {
        private final String raw;
        private final int n;
        private final StringBuilder display = new StringBuilder();
        private final StringBuilder synth = new StringBuilder();
        private final ArrayList<Integer> map = new ArrayList<>();
        private final ArrayList<Integer> rawStarts = new ArrayList<>();
        private final ArrayList<Integer> rawEnds = new ArrayList<>();
        private int polyphoneCount;
        private int pauseCount;

        Scanner(String raw) {
            this.raw = raw;
            this.n = raw.length();
        }

        void scan() {
            int i = 0;
            while (i < n) {
                char c = raw.charAt(i);
                if (c == '\\' && i + 1 < n && isEscapable(raw.charAt(i + 1))) {
                    appendMapped(raw.charAt(i + 1), raw.charAt(i + 1), i, i + 2);
                    i += 2;
                } else if (c == '[' || c == '［') {
                    int next = matchPause(i);
                    if (next > 0) {
                        i = next;
                    } else {
                        appendMapped(c, c, i, i + 1);
                        i++;
                    }
                } else if (isPolyphoneAt(i)) {
                    int d = display.length();
                    display.append(c);
                    synth.append(raw.charAt(i + 2));
                    rawStarts.add(i);
                    rawEnds.add(i + 1);
                    map.add(d);
                    polyphoneCount++;
                    i += 4;
                } else {
                    appendMapped(c, c, i, i + 1);
                    i++;
                }
            }
        }

        Result build() {
            if (display.length() == 0) {
                return new Result(raw, "", "", new int[0], new int[0], new int[0],
                        polyphoneCount, pauseCount);
            }
            return new Result(raw, display.toString(), synth.toString(),
                    toIntArray(map), toIntArray(rawStarts), toIntArray(rawEnds),
                    polyphoneCount, pauseCount);
        }

        /** 当前字符是 BMP 汉字且形如 原字(同音字)，括号半角/全角可混用。 */
        private boolean isPolyphoneAt(int i) {
            if (i + 3 >= n) return false;
            return isHan(raw.charAt(i))
                    && isOpenParen(raw.charAt(i + 1))
                    && isHan(raw.charAt(i + 2))
                    && isCloseParen(raw.charAt(i + 3));
        }

        /** 匹配 [停] / [停停]（方括号须同类配对）；成功追加合成标点并返回下一扫描下标，失败返回 -1。 */
        private int matchPause(int i) {
            char right = raw.charAt(i) == '[' ? ']' : '］';
            if (i + 2 < n && raw.charAt(i + 1) == '停' && raw.charAt(i + 2) == right) {
                appendPause('，');
                return i + 3;
            }
            if (i + 3 < n && raw.charAt(i + 1) == '停' && raw.charAt(i + 2) == '停'
                    && raw.charAt(i + 3) == right) {
                appendPause('。');
                return i + 4;
            }
            return -1;
        }

        private void appendPause(char punctuation) {
            synth.append(punctuation);
            map.add(-1);
            pauseCount++;
        }

        private void appendMapped(char displayChar, char synthChar, int rawStart, int rawEnd) {
            int d = display.length();
            display.append(displayChar);
            synth.append(synthChar);
            rawStarts.add(rawStart);
            rawEnds.add(rawEnd);
            map.add(d);
        }

        private static boolean isEscapable(char c) {
            return c == '(' || c == '（' || c == '[' || c == '［' || c == '\\';
        }

        private static boolean isOpenParen(char c) {
            return c == '(' || c == '（';
        }

        private static boolean isCloseParen(char c) {
            return c == ')' || c == '）';
        }

        private static boolean isHan(char c) {
            return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
        }

        private static int[] toIntArray(ArrayList<Integer> list) {
            int[] out = new int[list.size()];
            for (int k = 0; k < out.length; k++) out[k] = list.get(k);
            return out;
        }
    }
}
