package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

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

    @Test
    public void readsMoovAnywhereThroughRangeReader() {
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("mdat", new byte[2048]),
                box("moov", mvhdV0(1000, 125000)));

        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void readsFaststartMoovLargerThanPrefix() {
        byte[] moovPayload = join(mvhdV0(1000, 125000), box("free", new byte[400 * 1024]));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("moov", moovPayload),
                box("mdat", new byte[64]));

        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void readsMvhdAfterLargeChildByFetchingWholeMoov() {
        byte[] moovPayload = join(box("free", new byte[100 * 1024]), mvhdV0(1000, 125000));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("moov", moovPayload),
                box("mdat", new byte[64]));

        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void skipsFreeWideUuidAnd64BitBoxesInOneWindow() {
        byte[] payload = new byte[2048];
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("free", new byte[16]),
                box("wide", new byte[]{0, 0, 0, 0}),
                box64("mdat", 16L + payload.length, payload),
                box("uuid", new byte[20]),
                box("moov", mvhdV0(1000, 125000)));
        final List<Long> starts = new ArrayList<>();
        Mp4DurationReader.RangeReader recording = new Mp4DurationReader.RangeReader() {
            @Override
            public byte[] read(long start, long endInclusive) {
                starts.add(start);
                return slice(file).read(start, endInclusive);
            }
        };

        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, recording));
        // 1KB 窗口吃掉连续盒头，超大 mdat 跳过后再读一次盒头，moov 前缀 64KB 一次
        assertTrue("range 往返过多: " + starts, starts.size() <= 4);
    }

    @Test
    public void readsSizeZeroMoovAtEnd() {
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("mdat", new byte[64]),
                box("moov", mvhdV0(1000, 125000)));
        int moovStart = file.length - box("moov", mvhdV0(1000, 125000)).length;
        file[moovStart] = 0;
        file[moovStart + 1] = 0;
        file[moovStart + 2] = 0;
        file[moovStart + 3] = 0;

        assertEquals(125000L, Mp4DurationReader.durationMs(file));
        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void readsMoovTailLargerThanFourMegabytes() {
        byte[] moovPayload = join(mvhdV0(1000, 125000), box("free", new byte[4500 * 1024]));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}),
                box("mdat", new byte[256]),
                box("moov", moovPayload));

        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void fallsBackToFirstVideoTrackMdhdWhenMvhdIsZero() {
        byte[] mdhd = mdhdV0(90000, 9000000L);
        byte[] hdlr = box("hdlr", join(new byte[8], "vide".getBytes(
                java.nio.charset.StandardCharsets.ISO_8859_1)));
        byte[] track = box("trak", join(tkhdV0(1000, 0L), box("mdia", join(mdhd, hdlr))));
        byte[] moov = box("moov", join(mvhdV0(1000, 0), track));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}), moov);

        assertEquals(100000L, Mp4DurationReader.durationMs(file));
        assertEquals(100000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void fallsBackToTkhdWhenMdhdMissing() {
        byte[] track = box("trak", tkhdV0(1000, 125000L));
        byte[] moov = box("moov", join(mvhdV0(1000, 0), track));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}), moov);

        assertEquals(125000L, Mp4DurationReader.durationMs(file));
        assertEquals(125000L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void fragmentedZeroDurationReturnsUnknownWithoutCrash() {
        byte[] moov = box("moov", join(mvhdV0(1000, 0), box("mvex", new byte[0])));
        byte[] file = join(box("ftyp", new byte[]{0, 0, 0, 0}), moov,
                box("moof", new byte[16]), box("mdat", new byte[16]));

        assertEquals(-1L, Mp4DurationReader.durationMs(file));
        assertEquals(-1L, Mp4DurationReader.durationMs(file.length, slice(file)));
    }

    @Test
    public void emptyAndTruncatedFilesDoNotCrash() {
        assertEquals(-1L, Mp4DurationReader.durationMs(new byte[0]));
        assertEquals(-1L, Mp4DurationReader.durationMs(new byte[]{0, 0, 0, 8, 'm'}));
        assertEquals(-1L, Mp4DurationReader.durationMs(0L, slice(new byte[0])));
        byte[] truncated = new byte[]{0, 0, 0, 80, 'm', 'o', 'o', 'v', 0, 0};
        assertEquals(-1L, Mp4DurationReader.durationMs(truncated.length, slice(truncated)));
    }

    private static Mp4DurationReader.RangeReader slice(final byte[] file) {
        return new Mp4DurationReader.RangeReader() {
            @Override
            public byte[] read(long start, long endInclusive) {
                int from = (int) Math.max(0, start);
                int to = (int) Math.min(file.length, endInclusive + 1);
                if (from >= to) return new byte[0];
                byte[] out = new byte[to - from];
                System.arraycopy(file, from, out, 0, out.length);
                return out;
            }
        };
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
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

    private static byte[] mdhdV0(int timescale, long duration) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(0); p.writeBytes(new byte[]{0, 0, 0});
        p.writeBytes(u32(0)); p.writeBytes(u32(0));
        p.writeBytes(u32(timescale)); p.writeBytes(u32((int) duration));
        return box("mdhd", p.toByteArray());
    }

    private static byte[] tkhdV0(int timescale, long duration) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(0); p.writeBytes(new byte[]{0, 0, 0});
        p.writeBytes(u32(0)); p.writeBytes(u32(0));
        p.writeBytes(u32(1)); p.writeBytes(u32(0));
        p.writeBytes(u32((int) duration));
        p.writeBytes(new byte[16]);
        return box("tkhd", p.toByteArray());
    }

    private static byte[] box64(String type, long totalSize, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(u32(1));
        out.writeBytes(type.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        out.writeBytes(u64(totalSize));
        out.writeBytes(payload);
        return out.toByteArray();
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
