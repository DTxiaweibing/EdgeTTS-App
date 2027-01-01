package io.github.myapp;

/**
 * 把流式词边界映射到显示坐标：在合成文本中顺序定位词，跳过纯停顿标点。
 * 纯 Java，无 Android 依赖。
 */
public final class MarkerBoundaryMapper {

    private final SpeechMarkup.Result markup;
    private int synthCursor;
    private int lastDisplayEnd;

    public MarkerBoundaryMapper(SpeechMarkup.Result markup) {
        this.markup = markup == null ? SpeechMarkup.parse(null) : markup;
    }

    /**
     * 按顺序映射一个词到显示坐标。
     *
     * @return 显示下标；命中纯停顿标点区间返回 -1；未命中/null/空词返回当前游标对应的显示下标（不为 -1）
     */
    public synchronized int mapWord(String word) {
        if (word == null || word.length() == 0) return markup.displayIndexFor(synthCursor);
        int found = markup.synthText.indexOf(word, synthCursor);
        if (found < 0) return markup.displayIndexFor(synthCursor);
        int end = found + word.length();
        synthCursor = end;
        if (isPauseOnly(found, end)) return -1;
        lastDisplayEnd = Math.max(lastDisplayEnd, markup.displayEndFor(found, end));
        return markup.displayIndexFor(found);
    }

    /** 命中区间 [start, end) 是否全部映射为 -1（纯停顿标点）。 */
    private boolean isPauseOnly(int start, int end) {
        for (int j = start; j < end; j++) {
            if (markup.synthToDisplay[j] >= 0) return false;
        }
        return true;
    }

    public synchronized boolean isAligned() {
        return lastDisplayEnd > markup.displayText.length() * 0.5;
    }

    public int displayLength() {
        return markup.displayText.length();
    }
}
