package io.github.myapp;

import org.junit.Test;
import static org.junit.Assert.*;

public class PinyinSyllableTest {

    @Test public void acceptsPlainStandardSyllables() {
        String[] valid = {"a", "e", "o", "ai", "ou", "er", "chong", "zhang", "zhuang",
            "shuang", "xiong", "lü", "nü", "lüe", "nüe", "ju", "qu", "xu", "yu", "yi", "wu"};
        for (String s : valid) {
            assertTrue(s, PinyinSyllable.isValid(s));
        }
    }

    @Test public void acceptsStandardToneMarks() {
        String[] valid = {"ā", "á", "ǎ", "à", "mā", "má", "mǎ", "mà",
            "chóng", "chǒng", "zhǎng", "shuāng", "xióng", "guó", "hǎo", "hào", "liú",
            "shuǐ", "nǚ", "lǜ", "lüè", "jué", "yuán", "yīng", "wǔ",
            "hǒu", "duō", "zhōu", "hēi", "duì", "xué", "shēng", "qiū", "huì",
            "yī", "yú", "ér", "ěr", "ān", "ēng", "jūn", "qún", "xún",
            "gǒu", "shǒu", "jiù", "guī", "xiè", "yuè", "kuài", "jiāo", "chuáng"};
        for (String s : valid) {
            assertTrue(s, PinyinSyllable.isValid(s));
        }
    }

    @Test public void caseInsensitive() {
        assertTrue(PinyinSyllable.isValid("CHONG"));
        assertTrue(PinyinSyllable.isValid("Chóng"));
        assertTrue(PinyinSyllable.isValid("Nǚ"));
    }

    @Test public void rejectsNumericTonesAndNonStandardSpellings() {
        String[] invalid = {"", "chong2", "chóng2", "zhang3", "ni3", "v", "lv", "nv",
            "abc", "zhongg", "jü", "chua", "rua", "held"};
        for (String s : invalid) {
            assertFalse(s, PinyinSyllable.isValid(s));
        }
        assertFalse(PinyinSyllable.isValid(null));
    }

    @Test public void rejectsWrongTonePlacementOrMultipleTones() {
        String[] invalid = {"haò", "lǜe", "hàǒ", "máǎ", "gùo",
            "hoū", "dùi", "xùe", "qīu", "jǜn", "goū"};
        for (String s : invalid) {
            assertFalse(s, PinyinSyllable.isValid(s));
        }
    }

    @Test public void rejectsInternalOrTrailingJunk() {
        assertFalse(PinyinSyllable.isValid("chong "));
        assertFalse(PinyinSyllable.isValid(" chong"));
        assertFalse(PinyinSyllable.isValid("ch-ong"));
        assertFalse(PinyinSyllable.isValid("cho'ng"));
        assertFalse(PinyinSyllable.isValid("chóng。"));
    }
}
