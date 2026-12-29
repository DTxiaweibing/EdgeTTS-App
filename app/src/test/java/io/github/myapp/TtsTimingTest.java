package io.github.myapp;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TtsTimingTest {

    @Test
    public void tokenizeSplitsCjkCharsAndLatinWords() {
        List<String> tokens = TtsTiming.tokenize("你好 World 123，OK！");
        assertEquals(Arrays.asList("你", "好", "World", "123", "，", "OK", "！"), tokens);
    }

    @Test
    public void tokenizeHandlesEmptyAndWhitespace() {
        assertTrue(TtsTiming.tokenize(null).isEmpty());
        assertTrue(TtsTiming.tokenize("   \n\t ").isEmpty());
    }

    @Test
    public void estimateCoversWholeDurationMonotonically() {
        List<String> words = new ArrayList<String>();
        List<long[]> bounds = new ArrayList<long[]>();
        TtsTiming.estimate("你好，world。", 3000, words, bounds);

        assertFalse(words.isEmpty());
        assertEquals(words.size(), bounds.size());
        assertEquals(0L, bounds.get(0)[0]);
        assertEquals(3000L, bounds.get(bounds.size() - 1)[1]);
        for (int i = 1; i < bounds.size(); i++) {
            assertTrue(bounds.get(i)[0] >= bounds.get(i - 1)[0]);
            assertTrue(bounds.get(i)[1] > bounds.get(i)[0]);
        }
    }

    @Test
    public void estimateKeepsTextOrder() {
        List<String> words = new ArrayList<String>();
        List<long[]> bounds = new ArrayList<long[]>();
        TtsTiming.estimate("第一句。第二句!", 1200, words, bounds);

        StringBuilder joined = new StringBuilder();
        for (String w : words) joined.append(w);
        assertEquals("第一句。第二句!", joined.toString());
    }

    @Test
    public void punctuationGetsLongerWeightThanChineseChar() {
        List<String> words = new ArrayList<String>();
        List<long[]> bounds = new ArrayList<long[]>();
        TtsTiming.estimate("你好，世界。", 10000, words, bounds);

        int han = words.indexOf("好");
        int comma = words.indexOf("，");
        int period = words.indexOf("。");
        long hanMs = bounds.get(han)[1] - bounds.get(han)[0];
        long commaMs = bounds.get(comma)[1] - bounds.get(comma)[0];
        long periodMs = bounds.get(period)[1] - bounds.get(period)[0];

        assertTrue(commaMs > hanMs * 1.4);
        assertTrue(periodMs > commaMs * 1.4);
    }

    @Test
    public void latinWordWeightDoesNotScaleByEveryLetter() {
        List<String> words = new ArrayList<String>();
        List<long[]> bounds = new ArrayList<long[]>();
        TtsTiming.estimate("你 hello 好 们", 10000, words, bounds);

        int han = words.indexOf("好");
        int hello = words.indexOf("hello");
        long hanMs = bounds.get(han)[1] - bounds.get(han)[0];
        long helloMs = bounds.get(hello)[1] - bounds.get(hello)[0];

        assertTrue(helloMs > hanMs * 1.5);
        assertTrue(helloMs < hanMs * 4.0);
    }

    @Test
    public void estimateClearsOutputsAndHandlesBlank() {
        List<String> words = new ArrayList<String>(Arrays.asList("old"));
        List<long[]> bounds = new ArrayList<long[]>();
        bounds.add(new long[]{1, 2});

        TtsTiming.estimate("", 1000, words, bounds);

        assertTrue(words.isEmpty());
        assertTrue(bounds.isEmpty());
    }
}
