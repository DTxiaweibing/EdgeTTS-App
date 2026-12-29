package io.github.myapp;

import java.util.ArrayList;
import java.util.List;

/**
 * 跨段 WordBoundary 映射：累计段偏移 + 在全文里顺序定位字符位置。
 * 条目格式 [startMs, endMs, charPos]，与现有 mergedWordBoundaries 一致。
 */
public final class StreamWordMapper {

    private final String fullText;
    private final List<long[]> entries = new ArrayList<long[]>();
    private int textCursor = 0;

    public StreamWordMapper(String fullText) {
        this.fullText = fullText == null ? "" : fullText;
    }

    public synchronized void addWord(long localStartMs, long localEndMs, String word,
                                     long segmentOffsetMs) {
        int charPos = textCursor;
        if (word != null && word.length() > 0) {
            int found = fullText.indexOf(word, textCursor);
            if (found >= 0) {
                charPos = found;
                textCursor = found + word.length();
            }
        }
        entries.add(new long[]{localStartMs + segmentOffsetMs,
            localEndMs + segmentOffsetMs, charPos});
    }

    public synchronized void addTimeDelay(long delayMs) {
        for (long[] e : entries) {
            e[0] += delayMs;
            e[1] += delayMs;
        }
    }

    /** 返回内部可变列表，供调用方写入 mergedWordBoundaries（调用方需自行拷贝/同步）。 */
    public synchronized List<long[]> entries() {
        return entries;
    }

    public synchronized boolean isAligned() {
        if (entries.isEmpty()) return false;
        // 按已定位到的文本游标判断是否覆盖了正文后半段（比只看最后一个词的起始位置更稳：
        // 两词文本的最后一句可能正好从全文 50% 处开始）。
        return textCursor > fullText.length() * 0.5;
    }

    public synchronized void alignByRatioIfNeeded() {
        if (entries.isEmpty() || isAligned()) return;
        int n = entries.size();
        int fullLen = fullText.length();
        for (int i = 0; i < n; i++) {
            entries.get(i)[2] = (long) fullLen * i / n;
        }
    }
}
