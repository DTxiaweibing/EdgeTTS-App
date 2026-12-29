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
    public void estimateClearsOutputsAndHandlesBlank() {
        List<String> words = new ArrayList<String>(Arrays.asList("old"));
        List<long[]> bounds = new ArrayList<long[]>();
        bounds.add(new long[]{1, 2});

        TtsTiming.estimate("", 1000, words, bounds);

        assertTrue(words.isEmpty());
        assertTrue(bounds.isEmpty());
    }
}
