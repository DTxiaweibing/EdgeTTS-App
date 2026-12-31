package io.github.myapp;

import java.util.ArrayList;
import java.util.List;

/**
 * 跨段 WordBoundary 映射：累计段偏移 + 在全文里顺序定位字符位置。
 * 条目格式 [startMs, endMs, charPos]，与现有 mergedWordBoundaries 一致。
 * charPos 为显示文本坐标；纯停顿标点不生成条目。
 */
public final class StreamWordMapper {

    private final SpeechMarkup.Result markup;
    private final MarkerBoundaryMapper boundaryMapper;
    private final List<long[]> entries = new ArrayList<long[]>();

    public StreamWordMapper(String fullText) {
        this(SpeechMarkup.parse(fullText));
    }

    public StreamWordMapper(SpeechMarkup.Result markup) {
        this.markup = markup == null ? SpeechMarkup.parse(null) : markup;
        this.boundaryMapper = new MarkerBoundaryMapper(this.markup);
    }

    public synchronized void addWord(long localStartMs, long localEndMs, String word,
                                     long segmentOffsetMs) {
        int charPos = boundaryMapper.mapWord(word);
        if (charPos < 0) return;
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
        return !entries.isEmpty() && boundaryMapper.isAligned();
    }

    public synchronized void alignByRatioIfNeeded() {
        if (entries.isEmpty() || isAligned()) return;
        int n = entries.size();
        int fullLen = markup.displayText.length();
        for (int i = 0; i < n; i++) {
            entries.get(i)[2] = (long) fullLen * i / n;
        }
    }
}
