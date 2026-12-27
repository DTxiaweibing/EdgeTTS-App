package io.github.myapp.r2;

import java.nio.charset.StandardCharsets;

public final class Mp4DurationReader {

    /** 按区间读取媒体字节；失败时返回 null 或空数组。 */
    public interface RangeReader {
        byte[] read(long start, long endInclusive);
    }

    private static final int WINDOW_BYTES = 1024;
    private static final int MOOV_PREFIX_BYTES = 64 * 1024;
    private static final long MAX_MOOV_BYTES = 64L * 1024 * 1024;
    private static final int MAX_TOP_LEVEL_BOXES = 128;
    private static final int MAX_CHILD_BOXES = 1024;

    private Mp4DurationReader() {
    }

    public static long durationMs(byte[] data) {
        if (data == null || data.length < 8) return -1;
        long ms = durationFromBoxTree(data, 0, data.length);
        if (ms > 0) return ms;
        return durationFromScan(data);
    }

    /**
     * 通过区间读取定位顶层 moov 并解析时长，不假设 moov 在开头还是结尾。
     *
     * <p>先按 1KB 窗口连续解析顶层盒头，命中 moov 后只读 64KB 前缀找 mvhd；
     * 大 moov（最多 64MB）才补读完整内容，避免整段无谓加载。
     */
    public static long durationMs(long fileSize, RangeReader reader) {
        if (fileSize < 8 || reader == null) return -1;
        BoxSpan moov = findTopLevelBox(fileSize, reader, "moov");
        if (moov == null) return -1;
        return durationFromMoov(moov, reader);
    }

    /** 顶层盒头扫描：窗口内的连续盒子一次性解析，超出窗口才再请求。 */
    private static BoxSpan findTopLevelBox(long fileSize, RangeReader reader, String wanted) {
        long pos = 0;
        int parsed = 0;
        while (pos + 8L <= fileSize && parsed < MAX_TOP_LEVEL_BOXES) {
            long windowEnd = Math.min(fileSize - 1L, pos + WINDOW_BYTES - 1L);
            byte[] window = readSafe(reader, pos, windowEnd);
            if (window == null || window.length < 8) return null;
            long windowBase = pos;
            int local = 0;
            boolean moved = false;
            while (local + 8 <= window.length && parsed < MAX_TOP_LEVEL_BOXES) {
                long abs = windowBase + local;
                if (abs > fileSize - 8L) break;
                if (needsExtendedHeader(window, local)) {
                    if (local == 0) return null;
                    pos = abs;
                    moved = true;
                    break;
                }
                BoxSpan box = parseBoxAt(window, local, abs, fileSize);
                if (box == null) return null;
                if (wanted.equals(box.type)) return box;
                parsed++;
                long next = box.offset + box.size;
                if (next <= box.offset) return null;
                boolean fitsWithMore = next <= windowBase + window.length
                        && next - windowBase + 8L <= window.length;
                if (fitsWithMore) {
                    local = (int) (next - windowBase);
                } else {
                    pos = next;
                    moved = true;
                    break;
                }
            }
            if (!moved) {
                long nextPos = windowBase + local;
                if (nextPos <= windowBase) return null;
                pos = nextPos;
            }
        }
        return null;
    }

    private static boolean needsExtendedHeader(byte[] window, int local) {
        return u32(window, local) == 1L && local + 16 > window.length;
    }

    private static BoxSpan parseBoxAt(byte[] data, int local, long offset, long fileSize) {
        if (local < 0 || local + 8 > data.length || offset < 0 || offset > fileSize) return null;
        long size = u32(data, local);
        String type = ascii4(data, local + 4);
        long headerSize = 8;
        if (size == 1L) {
            if (local + 16 > data.length) return null;
            size = i64(data, local + 8);
            headerSize = 16;
        } else if (size == 0L) {
            size = fileSize - offset;
        }
        if (size < headerSize || size > fileSize - offset) return null;
        return new BoxSpan(offset, size, type, headerSize);
    }

    private static long durationFromMoov(BoxSpan moov, RangeReader reader) {
        long prefixBytes = Math.min(moov.size, MOOV_PREFIX_BYTES);
        byte[] prefix = readSafe(reader, moov.offset, moov.offset + prefixBytes - 1L);
        long ms = parseMoovBuffer(prefix, moov, prefixBytes);
        if (ms > 0) return ms;
        if (moov.size <= prefixBytes || moov.size > MAX_MOOV_BYTES) return -1;
        byte[] full = readSafe(reader, moov.offset, moov.offset + moov.size - 1L);
        return parseMoovBuffer(full, moov, moov.size);
    }

    private static long parseMoovBuffer(byte[] data, BoxSpan moov, long declaredBytes) {
        if (data == null || data.length < moov.headerSize || moov.headerSize > Integer.MAX_VALUE) {
            return -1;
        }
        int start = (int) moov.headerSize;
        long capped = Math.min(declaredBytes, moov.size);
        int end = (int) Math.min((long) data.length, capped);
        if (start >= end) return -1;
        return durationFromMoovBytes(data, start, end);
    }

    private static long durationFromMoovBytes(byte[] data, int payloadStart, int payloadEnd) {
        if (data == null || payloadStart < 0 || payloadEnd > data.length
                || payloadStart >= payloadEnd) {
            return -1;
        }
        MvhdInfo mvhd = readMvhdInfo(data, findDirectChild(data, payloadStart, payloadEnd, "mvhd"));
        if (mvhd != null) {
            long ms = mvhd.durationMs();
            if (ms > 0) return ms;
        }
        long movieTimescale = mvhd == null ? 0 : mvhd.timescale;
        int pos = payloadStart;
        int count = 0;
        while (pos + 8 <= payloadEnd && count++ < MAX_CHILD_BOXES) {
            BoxSpan child = parseChild(data, pos, payloadEnd);
            if (child == null) break;
            if ("trak".equals(child.type)) {
                long trackMs = durationFromTrack(data, child, movieTimescale);
                if (trackMs > 0) return trackMs;
            }
            int next = (int) (child.offset + child.size);
            if (next <= pos) break;
            pos = next;
        }
        return -1;
    }

    private static BoxSpan findDirectChild(byte[] data, int start, int end, String wanted) {
        int pos = start;
        int count = 0;
        while (pos + 8 <= end && count++ < MAX_CHILD_BOXES) {
            BoxSpan child = parseChild(data, pos, end);
            if (child == null) return null;
            if (wanted.equals(child.type)) return child;
            int next = (int) (child.offset + child.size);
            if (next <= pos) return null;
            pos = next;
        }
        return null;
    }

    private static MvhdInfo readMvhdInfo(byte[] data, BoxSpan box) {
        if (box == null) return null;
        int start = (int) (box.offset + box.headerSize);
        int end = Math.min(data.length, (int) (box.offset + box.size));
        if (start >= end) return null;
        int version = data[start] & 0xff;
        if (version == 0 && start + 20 <= end) {
            return new MvhdInfo(u32(data, start + 12), u32(data, start + 16));
        }
        if (version == 1 && start + 32 <= end) {
            return new MvhdInfo(u32(data, start + 20), i64(data, start + 24));
        }
        return null;
    }

    private static long durationFromTrack(byte[] data, BoxSpan trak, long movieTimescale) {
        TrackBoxes boxes = collectTrackBoxes(data, trak);
        if (!isVideoTrack(data, boxes.hdlr)) return -1;
        long mdhdMs = readMdhdMs(data, boxes.mdhd);
        if (mdhdMs > 0) return mdhdMs;
        return readTkhdMs(data, boxes.tkhd, movieTimescale);
    }

    private static TrackBoxes collectTrackBoxes(byte[] data, BoxSpan trak) {
        TrackBoxes boxes = new TrackBoxes();
        int pos = (int) (trak.offset + trak.headerSize);
        int end = Math.min(data.length, (int) (trak.offset + trak.size));
        int count = 0;
        while (pos + 8 <= end && count++ < MAX_CHILD_BOXES) {
            BoxSpan child = parseChild(data, pos, end);
            if (child == null) break;
            if ("tkhd".equals(child.type) && boxes.tkhd == null) {
                boxes.tkhd = child;
            } else if ("mdia".equals(child.type) && boxes.mdia == null) {
                boxes.mdia = child;
            }
            int next = (int) (child.offset + child.size);
            if (next <= pos) break;
            pos = next;
        }
        if (boxes.mdia != null) {
            boxes.mdhd = findDirectChild(data, (int) (boxes.mdia.offset + boxes.mdia.headerSize),
                    Math.min(data.length, (int) (boxes.mdia.offset + boxes.mdia.size)), "mdhd");
            boxes.hdlr = findDirectChild(data, (int) (boxes.mdia.offset + boxes.mdia.headerSize),
                    Math.min(data.length, (int) (boxes.mdia.offset + boxes.mdia.size)), "hdlr");
        }
        return boxes;
    }

    private static boolean isVideoTrack(byte[] data, BoxSpan hdlr) {
        if (hdlr == null) return true;
        int payload = (int) (hdlr.offset + hdlr.headerSize);
        int end = Math.min(data.length, (int) (hdlr.offset + hdlr.size));
        if (payload < 0 || payload + 12 > end) return false;
        return "vide".equals(ascii4(data, payload + 8));
    }

    private static long readMdhdMs(byte[] data, BoxSpan box) {
        if (box == null) return -1;
        int start = (int) (box.offset + box.headerSize);
        int end = Math.min(data.length, (int) (box.offset + box.size));
        if (start >= end) return -1;
        int version = data[start] & 0xff;
        if (version == 0 && start + 20 <= end) {
            return toMs(u32(data, start + 16), u32(data, start + 12));
        }
        if (version == 1 && start + 32 <= end) {
            return toMs(i64(data, start + 24), u32(data, start + 20));
        }
        return -1;
    }

    private static long readTkhdMs(byte[] data, BoxSpan box, long movieTimescale) {
        if (box == null || movieTimescale <= 0) return -1;
        int start = (int) (box.offset + box.headerSize);
        int end = Math.min(data.length, (int) (box.offset + box.size));
        if (start >= end) return -1;
        int version = data[start] & 0xff;
        if (version == 0 && start + 24 <= end) {
            return toMs(u32(data, start + 20), movieTimescale);
        }
        if (version == 1 && start + 36 <= end) {
            return toMs(i64(data, start + 28), movieTimescale);
        }
        return -1;
    }

    private static long durationFromBoxTree(byte[] data, int start, int end) {
        if (data == null || start < 0 || end > data.length || start >= end) return -1;
        int pos = start;
        int count = 0;
        while (pos + 8 <= end && count++ < MAX_TOP_LEVEL_BOXES) {
            BoxSpan box = parseChild(data, pos, end);
            if (box == null) return -1;
            if ("moov".equals(box.type)) {
                int payloadStart = (int) (box.offset + box.headerSize);
                int payloadEnd = (int) (box.offset + box.size);
                return durationFromMoovBytes(data, payloadStart, payloadEnd);
            }
            int next = (int) (box.offset + box.size);
            if (next <= pos) return -1;
            pos = next;
        }
        return -1;
    }

    private static long durationFromScan(byte[] data) {
        byte[] needle = "moov".getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 4; i + 4 <= data.length; i++) {
            if (data[i] == needle[0] && data[i + 1] == needle[1]
                    && data[i + 2] == needle[2] && data[i + 3] == needle[3]) {
                long ms = durationFromBoxTree(data, i - 4, data.length);
                if (ms > 0) return ms;
            }
        }
        return -1;
    }

    /** 解析 int 边界内的子盒；size 超出 end 视为截断返回 null。 */
    private static BoxSpan parseChild(byte[] data, int pos, int end) {
        if (data == null || pos < 0 || end > data.length || pos + 8 > end) return null;
        long size = u32(data, pos);
        String type = ascii4(data, pos + 4);
        long headerSize = 8;
        if (size == 1L) {
            if (pos + 16 > end) return null;
            size = i64(data, pos + 8);
            headerSize = 16;
        } else if (size == 0L) {
            size = end - pos;
        }
        if (size < headerSize || size > end - pos) return null;
        return new BoxSpan(pos, size, type, headerSize);
    }

    private static long toMs(long duration, long timescale) {
        if (duration <= 0 || timescale <= 0) return -1;
        long seconds = duration / timescale;
        long remainder = duration % timescale;
        if (seconds > Long.MAX_VALUE / 1000L) return Long.MAX_VALUE;
        return seconds * 1000L + (remainder * 1000L) / timescale;
    }

    private static byte[] readSafe(RangeReader reader, long start, long endInclusive) {
        if (endInclusive < start) return new byte[0];
        try {
            byte[] bytes = reader.read(start, endInclusive);
            return bytes == null ? new byte[0] : bytes;
        } catch (RuntimeException e) {
            // 读取异常按未知处理，交由调用方决定是否兜底
            return new byte[0];
        }
    }

    private static long u32(byte[] d, int o) {
        if (o < 0 || o + 4 > d.length) return -1;
        return ((long) (d[o] & 0xff) << 24) | ((long) (d[o + 1] & 0xff) << 16)
                | ((long) (d[o + 2] & 0xff) << 8) | (long) (d[o + 3] & 0xff);
    }

    private static long i64(byte[] d, int o) {
        if (o < 0 || o + 8 > d.length) return -1;
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (d[o + i] & 0xffL);
        return v;
    }

    private static String ascii4(byte[] d, int o) {
        if (o < 0 || o + 4 > d.length) return "";
        return new String(d, o, 4, StandardCharsets.ISO_8859_1);
    }

    private static final class BoxSpan {
        final long offset;
        final long size;
        final String type;
        final long headerSize;

        BoxSpan(long offset, long size, String type, long headerSize) {
            this.offset = offset;
            this.size = size;
            this.type = type;
            this.headerSize = headerSize;
        }
    }

    private static final class MvhdInfo {
        final long timescale;
        final long duration;

        MvhdInfo(long timescale, long duration) {
            this.timescale = timescale;
            this.duration = duration;
        }

        long durationMs() {
            return toMs(duration, timescale);
        }
    }

    private static final class TrackBoxes {
        BoxSpan tkhd;
        BoxSpan mdia;
        BoxSpan mdhd;
        BoxSpan hdlr;
    }
}
