package io.github.myapp;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class StreamWordMapperTest {
    @Test public void mapsWordsAcrossSegmentsWithOffsetAndCursor() {
        StreamWordMapper m = new StreamWordMapper("第一句。第二句。");
        m.addWord(0, 300, "第一句", 0);
        m.addWord(0, 300, "第二句", 1000);
        List<long[]> e = m.entries();
        assertEquals(2, e.size());
        assertArrayEquals(new long[]{0, 300, 0}, e.get(0));
        assertArrayEquals(new long[]{1000, 1300, 4}, e.get(1));
        assertTrue(m.isAligned());
    }

    @Test public void repeatedWordUsesSequentialCursor() {
        StreamWordMapper m = new StreamWordMapper("的的的");
        m.addWord(0, 100, "的", 0);
        m.addWord(0, 100, "的", 200);
        assertEquals(0, m.entries().get(0)[2]);
        assertEquals(1, m.entries().get(1)[2]);
    }

    @Test public void delayAppliesToAllBoundaries() {
        StreamWordMapper m = new StreamWordMapper("你好世界");
        m.addWord(0, 500, "你好", 0);
        m.addTimeDelay(22);
        assertEquals(22, m.entries().get(0)[0]);
        assertEquals(522, m.entries().get(0)[1]);
    }

    @Test public void misalignedFallsBackToRatio() {
        StreamWordMapper m = new StreamWordMapper("abcdefghij");
        m.addWord(0, 100, "zzz", 0); // not found -> cursor 0 stays
        m.addWord(100, 200, "qqq", 0);
        assertFalse(m.isAligned());
        m.alignByRatioIfNeeded();
        assertEquals(0, m.entries().get(0)[2]);
        assertEquals(5, m.entries().get(1)[2]);
    }

    @Test public void markedMarkupMapsToDisplayCoordsAndDropsPurePause() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        StreamWordMapper m = new StreamWordMapper(r);
        m.addWord(0, 100, "崇庆", 0);
        m.addWord(100, 200, "，", 0);
        m.addWord(200, 400, "很", 0);
        List<long[]> e = m.entries();
        assertEquals(2, e.size());
        assertArrayEquals(new long[]{0, 100, 0}, e.get(0));
        assertArrayEquals(new long[]{200, 400, 2}, e.get(1));
        assertTrue(m.isAligned());
    }

    @Test public void ratioFallbackUsesDisplayLengthNotRawLength() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        StreamWordMapper m = new StreamWordMapper(r);
        m.addWord(0, 100, "zzz", 0);
        m.addWord(100, 200, "qqq", 0);
        assertFalse(m.isAligned());
        m.alignByRatioIfNeeded();
        assertEquals(0, m.entries().get(0)[2]);
        assertEquals(2, m.entries().get(1)[2]); // display 长度 5：5*1/2 = 2
    }
}
