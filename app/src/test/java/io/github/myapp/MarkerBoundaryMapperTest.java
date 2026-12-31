package io.github.myapp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class MarkerBoundaryMapperTest {

    @Test public void mapsSequentialWordsThroughSubstitutionAndSkipsPause() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        MarkerBoundaryMapper m = new MarkerBoundaryMapper(r);
        assertEquals(0, m.mapWord("崇庆"));
        assertEquals(-1, m.mapWord("，"));
        assertEquals(2, m.mapWord("很重要"));
        assertEquals(5, m.mapWord("不存在的词"));
        assertTrue(m.isAligned());
    }

    @Test public void displayEndForPauseOnlyRangeIsEmpty() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        assertEquals(2, r.displayEndFor(2, 3));
        assertEquals(2, r.displayIndexFor(2));
    }

    @Test public void laoxiaTimingTokensMapToDisplayAndSkipPauses() {
        SpeechMarkup.Result r = SpeechMarkup.parse("第一句[停]第二句[停停]第三句");
        List<String> tokens = new ArrayList<String>();
        List<long[]> bounds = new ArrayList<long[]>();
        TtsTiming.estimate(r.synthText, 5000, tokens, bounds);
        MarkerBoundaryMapper m = new MarkerBoundaryMapper(r);
        List<Integer> positions = new ArrayList<Integer>();
        for (String tok : tokens) {
            int p = m.mapWord(tok);
            if (p >= 0) positions.add(p);
        }
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8), positions);
        assertEquals(9, m.displayLength());
        assertTrue(m.isAligned());
    }

    @Test public void notAlignedWhenFewWordsMapped() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        MarkerBoundaryMapper m = new MarkerBoundaryMapper(r);
        m.mapWord("崇");
        assertFalse(m.isAligned());
    }
}
