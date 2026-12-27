package io.github.myapp.r2;

public final class R2MediaMetaReader implements MediaSource {

    public interface RangeSource {
        byte[] read(String key, long start, long endInclusive);
    }

    private static final int MP3_HEAD_BYTES = 64 * 1024;
    private static final int MP4_HEAD_BYTES = 256 * 1024;
    private static final int MP4_TAIL_BYTES = 4 * 1024 * 1024;

    private final RangeSource source;

    public R2MediaMetaReader(RangeSource source) {
        this.source = source;
    }

    public MediaMeta readMp3(String key, long sizeBytes) {
        byte[] head = safeRead(key, 0, end(sizeBytes, MP3_HEAD_BYTES));
        int track = Mp3TrackParser.extractTrack(head);
        long durationMs = Id3CoverParser.extractDurationMs(head);
        if (durationMs <= 0) {
            return new MediaMeta(track, 0L, "duration<=0: " + key);
        }
        return new MediaMeta(track, durationMs, null);
    }

    public MediaMeta readMp4(String key, long sizeBytes) {
        long durationMs = -1;
        if (sizeBytes > 0) {
            durationMs = Mp4DurationReader.durationMs(sizeBytes, new Mp4DurationReader.RangeReader() {
                @Override
                public byte[] read(long start, long endInclusive) {
                    return safeRead(key, start, Math.min(endInclusive, sizeBytes - 1));
                }
            });
        }
        if (durationMs <= 0) {
            durationMs = durationFromHeadOrTail(key, sizeBytes);
        }
        if (durationMs <= 0) {
            return new MediaMeta(9999, 0L, "duration<=0: " + key);
        }
        return new MediaMeta(9999, durationMs, null);
    }

    private long durationFromHeadOrTail(String key, long sizeBytes) {
        byte[] head = safeRead(key, 0, end(sizeBytes, MP4_HEAD_BYTES));
        long durationMs = Mp4DurationReader.durationMs(head);
        if (durationMs > 0 || sizeBytes <= 0) return durationMs;
        long tailStart = Math.max(0L, sizeBytes - MP4_TAIL_BYTES);
        byte[] tail = safeRead(key, tailStart, sizeBytes - 1);
        return Mp4DurationReader.durationMs(tail);
    }

    private byte[] safeRead(String key, long start, long endInclusive) {
        if (endInclusive < start || sizeUnknown(endInclusive)) return new byte[0];
        try {
            byte[] bytes = source.read(key, start, endInclusive);
            return bytes == null ? new byte[0] : bytes;
        } catch (RuntimeException e) {
            // 读取失败按拿不到元数据处理，返回未知而不是让页面崩溃
            return new byte[0];
        }
    }

    private static long end(long sizeBytes, int maxBytes) {
        if (sizeBytes <= 0) return (long) maxBytes - 1;
        return Math.min(sizeBytes - 1, (long) maxBytes - 1);
    }

    private static boolean sizeUnknown(long endInclusive) {
        return endInclusive < 0;
    }
}
