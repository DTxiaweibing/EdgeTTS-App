package io.github.myapp.r2;

import java.nio.charset.StandardCharsets;

public final class Mp4DurationReader {

    private Mp4DurationReader() {
    }

    public static long durationMs(byte[] data) {
        if (data == null || data.length < 8) return -1;
        long ms = durationFromBoxTree(data, 0, data.length);
        if (ms > 0) return ms;
        return durationFromScan(data);
    }

    private static long durationFromBoxTree(byte[] data, int start, int end) {
        int pos = start;
        while (pos + 8 <= end) {
            long size = u32(data, pos);
            String type = ascii4(data, pos + 4);
            long header = 8;
            if (size == 1) {
                if (pos + 16 > end) return -1;
                size = i64(data, pos + 8);
                header = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < header || pos + size > end) return -1;
            int boxStart = pos + (int) header;
            int boxEnd = pos + (int) size;
            if ("moov".equals(type)) return findMvhdDuration(data, boxStart, boxEnd);
            pos = boxEnd;
        }
        return -1;
    }

    private static long durationFromScan(byte[] data) {
        byte[] needle = "moov".getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 4; i + 4 <= data.length; i++) {
            if (data[i] == needle[0] && data[i + 1] == needle[1]
                    && data[i + 2] == needle[2] && data[i + 3] == needle[3]) {
                int boxPos = i - 4;
                long ms = durationFromBoxTree(data, boxPos, data.length);
                if (ms > 0) return ms;
            }
        }
        return -1;
    }

    private static long findMvhdDuration(byte[] data, int start, int end) {
        int pos = start;
        while (pos + 8 <= end) {
            long size = u32(data, pos);
            String type = ascii4(data, pos + 4);
            long header = 8;
            if (size == 1) {
                if (pos + 16 > end) return -1;
                size = i64(data, pos + 8);
                header = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < header || pos + size > end) return -1;
            int boxStart = pos + (int) header;
            int boxEnd = pos + (int) size;
            if ("mvhd".equals(type)) return readMvhd(data, boxStart, boxEnd);
            pos = boxEnd;
        }
        return -1;
    }

    private static long readMvhd(byte[] data, int start, int end) {
        if (start >= end) return -1;
        int version = data[start] & 0xff;
        if (version == 0) {
            if (start + 20 > end) return -1;
            long timescale = u32(data, start + 12);
            long duration = u32(data, start + 16);
            return toMs(duration, timescale);
        }
        if (version == 1) {
            if (start + 32 > end) return -1;
            long timescale = u32(data, start + 20);
            long duration = i64(data, start + 24);
            return toMs(duration, timescale);
        }
        return -1;
    }

    private static long toMs(long duration, long timescale) {
        if (duration <= 0 || timescale <= 0) return -1;
        return (duration * 1000L) / timescale;
    }

    private static long u32(byte[] d, int o) {
        if (o + 4 > d.length) return -1;
        return ((long) (d[o] & 0xff) << 24) | ((long) (d[o + 1] & 0xff) << 16)
                | ((long) (d[o + 2] & 0xff) << 8) | ((long) (d[o + 3] & 0xff));
    }

    private static long i64(byte[] d, int o) {
        if (o + 8 > d.length) return -1;
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (d[o + i] & 0xffL);
        return v;
    }

    private static String ascii4(byte[] d, int o) {
        if (o + 4 > d.length) return "";
        return new String(d, o, 4, StandardCharsets.ISO_8859_1);
    }
}
