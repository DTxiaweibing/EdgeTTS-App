package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class R2MediaMetaReaderTest {

    @Test
    public void readsMp3TrackAndDuration() {
        byte[] id3Head = id3WithTrackAndTlen("07/12", "915000");
        R2MediaMetaReader.RangeSource fake = (key, start, end) -> id3Head;

        MediaMeta mp3 = new R2MediaMetaReader(fake).readMp3("a/001.mp3", 999999L);

        assertEquals(7, mp3.getTrack());
        assertEquals(915000L, mp3.getDurationMs());
        assertNull(mp3.getAnomaly());
    }

    @Test
    public void readsMp4FromTailWhenHeadHasNoMoov() {
        byte[] mp4HeadWithNoMoov = box("ftyp", new byte[]{0, 0, 0, 0});
        byte[] mp4TailWithMoovV0 = box("moov", mvhdV0(1000, 125000));
        R2MediaMetaReader.RangeSource fake = (key, start, end) -> start == 0 ? mp4HeadWithNoMoov : mp4TailWithMoovV0;

        MediaMeta mp4 = new R2MediaMetaReader(fake).readMp4("v/main.mp4", 500000000L);

        assertEquals(125000L, mp4.getDurationMs());
        assertNull(mp4.getAnomaly());
    }

    @Test
    public void readsFaststartMp4WhoseMoovExceedsHeadWindow() {
        byte[] moovPayload = join(mvhdV0(1000, 125000), box("free", new byte[400 * 1024]));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("moov", moovPayload),
                box("mdat", new byte[4096]));
        R2MediaMetaReader.RangeSource fake = (key, start, end) -> {
            int from = (int) Math.max(0, start);
            int to = (int) Math.min(file.length, end + 1);
            if (from >= to) return new byte[0];
            byte[] out = new byte[to - from];
            System.arraycopy(file, from, out, 0, out.length);
            return out;
        };

        MediaMeta mp4 = new R2MediaMetaReader(fake).readMp4("v/faststart.mp4", file.length);

        assertEquals(125000L, mp4.getDurationMs());
        assertNull(mp4.getAnomaly());
    }

    @Test
    public void rangeFailureReturnsUnknownInsteadOfCrashing() {
        R2MediaMetaReader.RangeSource failing = (key, start, end) -> {
            throw new RuntimeException("network down");
        };

        MediaMeta mp4 = new R2MediaMetaReader(failing).readMp4("v/bad.mp4", 5000L);

        assertEquals(9999, mp4.getTrack());
        assertEquals(0L, mp4.getDurationMs());
        assertEquals("duration<=0: v/bad.mp4", mp4.getAnomaly());
    }

    @Test
    public void reportsMissingMp3MetaAsAnomaly() {
        R2MediaMetaReader.RangeSource fake = (key, start, end) -> new byte[0];

        MediaMeta broken = new R2MediaMetaReader(fake).readMp3("a/bad.mp3", 10L);

        assertEquals(9999, broken.getTrack());
        assertEquals(0L, broken.getDurationMs());
        assertEquals("duration<=0: a/bad.mp3", broken.getAnomaly());
    }

    private static byte[] id3WithTrackAndTlen(String trackText, String tlen) {
        byte[] tlenFrame = frame("TLEN", join(new byte[]{0}, tlen.getBytes(StandardCharsets.ISO_8859_1)));
        byte[] trckFrame = frame("TRCK", join(new byte[]{0}, trackText.getBytes(StandardCharsets.ISO_8859_1)));
        return wrapId3(join(tlenFrame, trckFrame));
    }

    private static byte[] wrapId3(byte[] frames) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'I', 'D', '3', 3, 0, 0});
        out.writeBytes(syncSafe(frames.length));
        out.writeBytes(frames);
        return out.toByteArray();
    }

    private static byte[] frame(String id, byte[] payload) {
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

    private static byte[] mvhdV0(int timescale, int duration) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(0); p.writeBytes(new byte[]{0, 0, 0});
        p.writeBytes(u32(0)); p.writeBytes(u32(0));
        p.writeBytes(u32(timescale)); p.writeBytes(u32(duration));
        return box("mvhd", p.toByteArray());
    }

    private static byte[] box(String type, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(u32(8 + payload.length));
        out.writeBytes(type.getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    private static byte[] syncSafe(int v) {
        return new byte[] {(byte) ((v >> 21) & 0x7F), (byte) ((v >> 14) & 0x7F), (byte) ((v >> 7) & 0x7F), (byte) (v & 0x7F)};
    }

    private static byte[] u32(int v) {
        return new byte[] {(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }
}
