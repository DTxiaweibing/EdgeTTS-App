package io.github.myapp;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpeechMarkupTest {

    @Test public void plainTextIsIdentity() {
        SpeechMarkup.Result r = SpeechMarkup.parse("你好，世界！");
        assertEquals("你好，世界！", r.rawText);
        assertEquals("你好，世界！", r.displayText);
        assertEquals("你好，世界！", r.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5}, r.synthToDisplay);
        assertEquals(0, r.polyphoneCount);
        assertEquals(0, r.pauseCount);
        assertFalse(r.hasMarkers());
        assertEquals(0, r.rawIndexForDisplay(0));
        assertEquals(6, r.rawIndexForDisplay(6));
    }

    @Test public void nullAndEmptyBecomeEmpty() {
        SpeechMarkup.Result r = SpeechMarkup.parse(null);
        assertEquals("", r.rawText);
        assertEquals("", r.displayText);
        assertEquals("", r.synthText);
        assertEquals(0, r.synthToDisplay.length);
        assertFalse(r.hasMarkers());
    }

    @Test public void polyphoneReplacesInSynthAndHidesParenInDisplay() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆");
        assertEquals("重庆", r.displayText);
        assertEquals("崇庆", r.synthText);
        assertArrayEquals(new int[]{0, 1}, r.synthToDisplay);
        assertEquals(1, r.polyphoneCount);
        assertTrue(r.hasMarkers());
        assertEquals(0, r.rawIndexForDisplay(0));
        assertEquals(4, r.rawIndexForDisplay(1));
        assertEquals(5, r.rawIndexForDisplay(2));
    }

    @Test public void fullWidthAndMixedParensAccepted() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重（崇）庆长(常）大（代)");
        assertEquals("重庆长大", r.displayText);
        assertEquals("崇庆常代", r.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3}, r.synthToDisplay);
        assertEquals(3, r.polyphoneCount);
    }

    @Test public void consecutivePolyphonesMapSequentially() {
        SpeechMarkup.Result r = SpeechMarkup.parse("长(常)大(代)");
        assertEquals("长大", r.displayText);
        assertEquals("常代", r.synthText);
        assertArrayEquals(new int[]{0, 1}, r.synthToDisplay);
        assertEquals(2, r.polyphoneCount);
    }

    @Test public void invalidPolyphoneKeptLiteral() {
        String[] cases = {"好(abc)", "好(你好)", "(崇)", "重()", "A(崇)", "好（崇", "好(崇"};
        for (String s : cases) {
            SpeechMarkup.Result r = SpeechMarkup.parse(s);
            assertEquals(s, r.displayText);
            assertEquals(s, r.synthText);
            assertEquals(0, r.polyphoneCount);
            assertFalse(r.hasMarkers());
        }
    }

    @Test public void pinyinAnnotationReplacesInSynthAndHidesParenInDisplay() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(chóng)庆");
        assertEquals("重庆", r.displayText);
        assertEquals("chóng庆", r.synthText);
        assertArrayEquals(new int[]{0, 0, 0, 0, 0, 1}, r.synthToDisplay);
        assertEquals(1, r.polyphoneCount);
        assertTrue(r.hasMarkers());
        assertEquals(0, r.rawIndexForDisplay(0));
        assertEquals(8, r.rawIndexForDisplay(1));
        assertEquals(9, r.rawIndexForDisplay(2));
        assertEquals(0, r.displayIndexFor(0));
        assertEquals(0, r.displayIndexFor(4));
        assertEquals(1, r.displayIndexFor(5));
        assertEquals(2, r.displayIndexFor(6));
        assertEquals(1, r.displayEndFor(0, 5));
        assertEquals(2, r.displayEndFor(0, 7));
        assertEquals("chóng", r.synthPrefixForDisplay(1));
    }

    @Test public void pinyinWithoutToneIsNeutralAndUppercaseIsLowered() {
        SpeechMarkup.Result a = SpeechMarkup.parse("重(chong)庆");
        assertEquals("重庆", a.displayText);
        assertEquals("chong庆", a.synthText);

        SpeechMarkup.Result b = SpeechMarkup.parse("重（CHÓNG)庆");
        assertEquals("重庆", b.displayText);
        assertEquals("chóng庆", b.synthText);
        assertEquals(1, b.polyphoneCount);
    }

    @Test public void consecutivePinyinAnnotationsMapSequentially() {
        SpeechMarkup.Result r = SpeechMarkup.parse("长(zhǎng)大(dà)");
        assertEquals("长大", r.displayText);
        assertEquals("zhǎngdà", r.synthText);
        assertArrayEquals(new int[]{0, 0, 0, 0, 0, 1, 1}, r.synthToDisplay);
        assertEquals(2, r.polyphoneCount);
        assertEquals(8, r.rawIndexForDisplay(1));
        assertEquals(13, r.rawIndexForDisplay(2));
    }

    @Test public void pinyinMixedWithPause() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(chóng)庆[停]很重要");
        assertEquals("重庆很重要", r.displayText);
        assertEquals("chóng庆，很重要", r.synthText);
        assertArrayEquals(new int[]{0, 0, 0, 0, 0, 1, -1, 2, 3, 4}, r.synthToDisplay);
        assertEquals(1, r.polyphoneCount);
        assertEquals(1, r.pauseCount);
    }

    @Test public void nonStandardPinyinOrNumericToneKeptLiteral() {
        String[] cases = {"好(abc)", "好(chong2)", "好(zhang3)", "好(haò)", "好(lv)",
            "好(chóng", "好()", "A(chóng)", "好(chóng )"};
        for (String s : cases) {
            SpeechMarkup.Result r = SpeechMarkup.parse(s);
            assertEquals(s, r.displayText);
            assertEquals(s, r.synthText);
            assertEquals(0, r.polyphoneCount);
            assertFalse(r.hasMarkers());
        }
    }

    @Test public void escapedPinyinAnnotationStaysLiteral() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重\\(chóng)");
        assertEquals("重(chóng)", r.displayText);
        assertEquals("重(chóng)", r.synthText);
        assertEquals(0, r.polyphoneCount);
        assertFalse(r.hasMarkers());
    }

    @Test public void pausesBecomePunctuationInSynthAndVanishInDisplay() {
        SpeechMarkup.Result r = SpeechMarkup.parse("今天天气很好[停]我们出去玩[停停]好");
        assertEquals("今天天气很好我们出去玩好", r.displayText);
        assertEquals("今天天气很好，我们出去玩。好", r.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5, -1, 6, 7, 8, 9, 10, -1, 11},
            r.synthToDisplay);
        assertEquals(2, r.pauseCount);
        assertEquals(0, r.polyphoneCount);
        assertTrue(r.hasMarkers());
    }

    @Test public void fullWidthBracketsWork() {
        SpeechMarkup.Result r = SpeechMarkup.parse("第一句［停］第二句［停停］第三句");
        assertEquals("第一句第二句第三句", r.displayText);
        assertEquals("第一句，第二句。第三句", r.synthText);
        assertEquals(2, r.pauseCount);
    }

    @Test public void invalidPauseKeptLiteral() {
        String[] cases = {"[停停停]", "[其他]", "[停", "[停］x", "停]"};
        for (String s : cases) {
            SpeechMarkup.Result r = SpeechMarkup.parse(s);
            assertEquals(s, r.displayText);
            assertEquals(s, r.synthText);
            assertEquals(0, r.pauseCount);
            assertFalse(r.hasMarkers());
        }
    }

    @Test public void escapesKeepLiteralCharacters() {
        SpeechMarkup.Result a = SpeechMarkup.parse("重\\(崇)");
        assertEquals("重(崇)", a.displayText);
        assertEquals("重(崇)", a.synthText);
        assertEquals(0, a.polyphoneCount);
        assertFalse(a.hasMarkers());

        SpeechMarkup.Result b = SpeechMarkup.parse("\\[停]");
        assertEquals("[停]", b.displayText);
        assertEquals("[停]", b.synthText);
        assertEquals(0, b.pauseCount);

        SpeechMarkup.Result c = SpeechMarkup.parse("a\\\\b");
        assertEquals("a\\b", c.displayText);
        assertEquals("a\\b", c.synthText);
        assertArrayEquals(new int[]{0, 1, 2}, c.synthToDisplay);

        SpeechMarkup.Result d = SpeechMarkup.parse("C:\\dir");
        assertEquals("C:\\dir", d.displayText);
        assertEquals("C:\\dir", d.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5}, d.synthToDisplay);

        SpeechMarkup.Result e = SpeechMarkup.parse("重\\［停]");
        assertEquals("重［停]", e.displayText);
        assertEquals("重［停]", e.synthText);
    }

    @Test public void mixedMarkersMapSynthToDisplayAndPauseIsUnmapped() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要[停停]你听明白了吗");
        assertEquals("重庆很重要你听明白了吗", r.displayText);
        assertEquals("崇庆，很重要。你听明白了吗", r.synthText);
        assertEquals(1, r.polyphoneCount);
        assertEquals(2, r.pauseCount);
        assertArrayEquals(new int[]{0, 1, -1, 2, 3, 4, -1, 5, 6, 7, 8, 9, 10},
            r.synthToDisplay);
        assertEquals(0, r.displayIndexFor(0));
        assertEquals(2, r.displayIndexFor(2));
        assertEquals(5, r.displayIndexFor(6));
        assertEquals(11, r.displayIndexFor(13));
        assertEquals(2, r.displayEndFor(0, 2));
        assertEquals(2, r.displayEndFor(2, 3));
        assertEquals("崇庆，", r.synthPrefixForDisplay(2));
        assertEquals(4, r.rawIndexForDisplay(1));
        assertEquals(8, r.rawIndexForDisplay(2));
        assertEquals(15, r.rawIndexForDisplay(5));
        assertEquals(r.rawText.length(), r.rawIndexForDisplay(r.displayText.length()));
    }

    @Test public void allMarkersProducesEmptyTexts() {
        SpeechMarkup.Result r = SpeechMarkup.parse("[停][停停]");
        assertEquals("", r.displayText);
        assertEquals("", r.synthText);
        assertEquals(0, r.synthToDisplay.length);
        assertEquals(2, r.pauseCount);
        assertTrue(r.hasMarkers());
        assertEquals("", r.synthPrefixForDisplay(5));
        assertEquals(0, r.rawIndexForDisplay(0));
    }
}
