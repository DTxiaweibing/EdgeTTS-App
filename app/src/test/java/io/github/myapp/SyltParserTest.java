package io.github.myapp;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SyltParserTest {

    @Test
    public void parsesUtf8SyltFrameBody() throws Exception {
        byte[] body = buildBody(3, new String[]{"第一行", "第二行"});
        String text = SyltParser.parseText(body);
        assertNotNull(text);
        assertTrue(text.contains("第一行"));
        assertTrue(text.contains("第二行"));
    }

    @Test
    public void parsesUtf16SyltFrameBody() throws Exception {
        byte[] body = buildUtf16Body(new String[]{"你好", "世界"});
        String text = SyltParser.parseText(body);
        assertNotNull(text);
        assertTrue(text.contains("你好"));
        assertTrue(text.contains("世界"));
    }

    @Test
    public void readsFrameBuiltBySyltLyrics() {
        byte[] frame = SyltLyrics.buildFrame("第一行。\n第二行。", null, 10000);
        assertNotNull(frame);
        assertTrue(frame.length > 10);
        byte[] body = new byte[frame.length - 10];
        System.arraycopy(frame, 10, body, 0, body.length);
        String text = SyltParser.parseText(body);
        assertNotNull(text);
        assertTrue(text.contains("第一行"));
        assertTrue(text.contains("第二行"));
        assertArrayEquals(frame, SyltParser.withFrameHeader(body));
    }

    @Test
    public void handlesEmptyOrBrokenInput() {
        assertNull(SyltParser.parseText(null));
        assertNull(SyltParser.parseText(new byte[0]));
        assertNull(SyltParser.withFrameHeader(null));
    }

    private static byte[] buildBody(int enc, String[] lines) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(enc);
        out.write("chi".getBytes(StandardCharsets.ISO_8859_1));
        out.write(2);
        out.write(1);
        out.write(0);
        int ms = 0;
        for (String line : lines) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
            out.write(0);
            writeTimestamp(out, ms);
            ms += 1000;
        }
        return out.toByteArray();
    }

    private static byte[] buildUtf16Body(String[] lines) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(1);
        out.write("chi".getBytes(StandardCharsets.ISO_8859_1));
        out.write(2);
        out.write(1);
        out.write(0);
        out.write(0);
        int ms = 0;
        for (String line : lines) {
            out.write(0xFF);
            out.write(0xFE);
            out.write(line.getBytes(StandardCharsets.UTF_16LE));
            out.write(0);
            out.write(0);
            writeTimestamp(out, ms);
            ms += 1000;
        }
        return out.toByteArray();
    }

    private static void writeTimestamp(ByteArrayOutputStream out, int ms) {
        out.write((ms >>> 24) & 0xFF);
        out.write((ms >>> 16) & 0xFF);
        out.write((ms >>> 8) & 0xFF);
        out.write(ms & 0xFF);
    }
}
