package io.github.myapp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WordMapTextTest {

    private static List<long[]> bounds() {
        List<long[]> list = new ArrayList<long[]>();
        list.add(new long[]{0, 100, 0});
        return list;
    }

    private static String[] head(String map) {
        return map.split("\n")[0].split("\\|", -1);
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test public void originalStaysDisplayWhileHashUsesRawSource() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆");
        String map = WordMapText.build(1000, r.displayText.length(), r.displayText,
            bounds(), r.rawText);
        String[] hp = head(map);
        assertEquals("1000", hp[0]);
        assertEquals("2", hp[1]);
        assertEquals(md5("重(崇)庆"), hp[2]);
        assertEquals(Base64.getEncoder().encodeToString("重庆".getBytes(StandardCharsets.UTF_8)),
            hp[3]);
        assertTrue(map.contains("\n0,100,0\n"));
    }

    @Test public void sameDisplayDifferentHomophoneProduceDifferentHash() {
        SpeechMarkup.Result a = SpeechMarkup.parse("重(重)庆");
        SpeechMarkup.Result b = SpeechMarkup.parse("重(崇)庆");
        String[] ha = head(WordMapText.build(1000, 2, a.displayText, bounds(), a.rawText));
        String[] hb = head(WordMapText.build(1000, 2, b.displayText, bounds(), b.rawText));
        assertEquals(ha[3], hb[3]);
        assertNotEquals(ha[2], hb[2]);
    }

    @Test public void legacyFourArgBuildUnchanged() {
        String map = WordMapText.build(1000, -1, "你好", bounds());
        String[] hp = head(map);
        assertEquals("2", hp[1]);
        assertEquals(md5("你好"), hp[2]);
        assertEquals(Base64.getEncoder().encodeToString("你好".getBytes(StandardCharsets.UTF_8)),
            hp[3]);
    }
}
