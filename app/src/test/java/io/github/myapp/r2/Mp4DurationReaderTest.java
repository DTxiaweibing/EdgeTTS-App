package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.ByteArrayOutputStream;

public class Mp4DurationReaderTest {

    @Test
    public void readsMvhdDuration() {
        assertEquals(125000L, Mp4DurationReader.durationMs(mp4WithMvhdV0(1000, 125000)));
        assertEquals(3600000L, Mp4DurationReader.durationMs(mp4WithMvhdV1(1000, 3600000L)));
    }

    @Test
    public void returnsMinusOneWhenMissing() {
        assertEquals(-1L, Mp4DurationReader.durationMs(mp4WithMoofOnly()));
        assertEquals(-1L, Mp4DurationReader.durationMs(new byte[]{1, 2, 3}));
    }

    private static byte[] mp4WithMvhdV0(int timescale, int duration) {
        byte[] mvhd = mvhdV0(timescale, duration);
        return box("moov", mvhd);
    }

    private static byte[] mp4WithMvhdV1(int timescale, long duration) {
        byte[] mvhd = mvhdV1(timescale, duration);
        return box("moov", mvhd);
    }

    private static byte[] mp4WithMoofOnly() {
        return box("moof", new byte[0]);
    }

    private static byte[] mvhdV0(int timescale, int duration) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(0); p.writeBytes(new byte[]{0, 0, 0}); // version/flags
        p.writeBytes(u32(0)); p.writeBytes(u32(0)); // create/modify
        p.writeBytes(u32(timescale));
        p.writeBytes(u32(duration));
        return box("mvhd", p.toByteArray());
    }

    private static byte[] mvhdV1(int timescale, long duration) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(1); p.writeBytes(new byte[]{0, 0, 0}); // version/flags
        p.writeBytes(u64(0)); p.writeBytes(u64(0)); // create/modify
        p.writeBytes(u32(timescale));
        p.writeBytes(u64(duration));
        return box("mvhd", p.toByteArray());
    }

    private static byte[] box(String type, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(u32(8 + payload.length));
        out.writeBytes(type.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] u32(int v) {
        return new byte[] {(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    private static byte[] u64(long v) {
        return new byte[] {
                (byte) (v >>> 56), (byte) (v >>> 48), (byte) (v >>> 40), (byte) (v >>> 32),
                (byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v
        };
    }
}
