package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class Mp3TrackParserTest {

    @Test
    public void extractsTrackNumber() {
        assertEquals(7, Mp3TrackParser.extractTrack(id3WithTlenAndTrack("07/12")));
        assertEquals(12, Mp3TrackParser.extractTrack(id3WithTlenAndTrack("12")));
    }

    @Test
    public void returns9999WhenMissingOrInvalid() {
        assertEquals(9999, Mp3TrackParser.extractTrack(id3WithTlenOnly()));
        assertEquals(9999, Mp3TrackParser.extractTrack("not id3".getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] id3WithTlenAndTrack(String trackText) {
        byte[] tlen = buildFrame("TLEN", join(new byte[]{0}, "125000".getBytes(StandardCharsets.ISO_8859_1)));
        byte[] trck = buildFrame("TRCK", join(new byte[]{0}, trackText.getBytes(StandardCharsets.ISO_8859_1)));
        return wrapId3(3, join(tlen, trck));
    }

    private static byte[] id3WithTlenOnly() {
        byte[] tlen = buildFrame("TLEN", join(new byte[]{0}, "125000".getBytes(StandardCharsets.ISO_8859_1)));
        return wrapId3(3, tlen);
    }

    private static byte[] wrapId3(int version, byte[] frames) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'I', 'D', '3', (byte) version, 0, 0});
        out.writeBytes(syncSafe(frames.length));
        out.writeBytes(frames);
        return out.toByteArray();
    }

    private static byte[] buildFrame(String id, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(id.getBytes(StandardCharsets.ISO_8859_1));
        out.write((payload.length >>> 24) & 0xFF);
        out.write((payload.length >>> 16) & 0xFF);
        out.write((payload.length >>> 8) & 0xFF);
        out.write(payload.length & 0xFF);
        out.write(0); out.write(0);
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] join(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static byte[] syncSafe(int value) {
        return new byte[] {
                (byte) ((value >> 21) & 0x7F), (byte) ((value >> 14) & 0x7F),
                (byte) ((value >> 7) & 0x7F), (byte) (value & 0x7F)
        };
    }
}
