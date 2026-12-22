package io.github.myapp.r2;

import java.nio.charset.StandardCharsets;

public final class Mp3TrackParser {

    private Mp3TrackParser() {
    }

    public static int extractTrack(byte[] id3Tag) {
        if (id3Tag == null || id3Tag.length < 10) return 9999;
        if (id3Tag[0] != 'I' || id3Tag[1] != 'D' || id3Tag[2] != '3') return 9999;
        int version = id3Tag[3] & 0xff;
        if (version == 2) return 9999;
        int end = Math.min(id3Tag.length, 10 + synchsafe(id3Tag, 6));
        int pos = frameStartPos(id3Tag, version, end);
        while (pos + 10 <= end) {
            String id = ascii(id3Tag, pos, 4);
            int size = version == 4 ? synchsafe(id3Tag, pos + 4) : bigEndian32(id3Tag, pos + 4);
            int frameStart = pos + 10;
            int frameEnd = frameStart + size;
            if (id.trim().isEmpty() || size <= 0 || frameEnd > end) break;
            if ("TRCK".equals(id)) return parseTrackNumber(id3Tag, frameStart, frameEnd);
            pos = frameEnd;
        }
        return 9999;
    }

    private static int frameStartPos(byte[] tag, int version, int end) {
        int pos = 10;
        int flags = tag[5] & 0xff;
        if (version >= 3 && (flags & 0x40) != 0 && pos + 4 <= end) {
            int extSize = version == 4 ? synchsafe(tag, pos) : bigEndian32(tag, pos);
            if (extSize > 0) pos += version == 4 ? extSize : 4 + extSize;
        }
        return pos;
    }

    private static int parseTrackNumber(byte[] data, int start, int end) {
        if (start >= end) return 9999;
        int enc = data[start] & 0xff;
        String text = decodeText(data, start, end, enc);
        text = text.replace("\u0000", "").trim();
        int slash = text.indexOf('/');
        if (slash >= 0) text = text.substring(0, slash);
        text = text.trim();
        if (text.isEmpty()) return 9999;
        try {
            int value = Integer.parseInt(text);
            return value >= 0 ? value : 9999;
        } catch (NumberFormatException e) {
            return 9999;
        }
    }

    private static String decodeText(byte[] data, int start, int end, int enc) {
        if (enc == 1 || enc == 2) return decodeUtf16(data, start + 1, end, enc);
        if (enc == 3) return new String(data, start + 1, Math.max(0, end - start - 1), StandardCharsets.UTF_8);
        return ascii(data, start + 1, Math.max(0, end - start - 1));
    }

    private static String decodeUtf16(byte[] data, int start, int end, int enc) {
        int p = start;
        boolean le = enc != 2;
        if (p + 2 <= end && (data[p] & 0xff) == 0xFF && (data[p + 1] & 0xff) == 0xFE) { p += 2; le = true; }
        else if (p + 2 <= end && (data[p] & 0xff) == 0xFE && (data[p + 1] & 0xff) == 0xFF) { p += 2; le = false; }
        int len = end - p;
        while (len >= 2 && data[p + len - 1] == 0 && data[p + len - 2] == 0) len -= 2;
        if (len <= 0) return "";
        return new String(data, p, len, le ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE);
    }

    private static int synchsafe(byte[] data, int offset) {
        if (offset + 4 > data.length) return -1;
        return ((data[offset] & 0x7f) << 21) | ((data[offset + 1] & 0x7f) << 14)
                | ((data[offset + 2] & 0x7f) << 7) | (data[offset + 3] & 0x7f);
    }

    private static int bigEndian32(byte[] data, int offset) {
        if (offset + 4 > data.length) return -1;
        return ((data[offset] & 0xff) << 24) | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
    }

    private static String ascii(byte[] data, int offset, int len) {
        if (offset < 0 || len <= 0 || offset + len > data.length) return "";
        return new String(data, offset, len, StandardCharsets.ISO_8859_1);
    }
}
