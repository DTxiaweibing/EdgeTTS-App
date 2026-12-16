package io.github.myapp.r2;

/**
 * 解析 MP3 文件开头的 ID3v2 标签，提取内嵌封面（APIC / PIC 帧）。
 *
 * <p>只依赖字节数组，便于单测；不支持 ID3v1（ID3v1 没有封面字段）。
 */
final class Id3CoverParser {

    /** 允许解析的最大标签长度，防止异常文件导致超大读取。 */
    private static final int MAX_TAG_BYTES = 4 * 1024 * 1024;

    private Id3CoverParser() {
    }

    /**
     * 返回 ID3v2 标签总长度（含 10 字节头）。
     *
     * @param head 文件开头的若干字节，至少 10 字节
     * @return 标签总长度；不是 ID3v2 或超过上限时返回 -1
     */
    static int tagTotalLength(byte[] head) {
        if (head == null || head.length < 10) {
            return -1;
        }
        if (head[0] != 'I' || head[1] != 'D' || head[2] != '3') {
            return -1;
        }
        int version = head[3] & 0xff;
        if (version < 2 || version > 4) {
            return -1;
        }
        int size = synchsafe(head, 6);
        if (size < 0) {
            return -1;
        }
        long total = 10L + size;
        return total > MAX_TAG_BYTES ? -1 : (int) total;
    }

    /**
     * 从 ID3v2 标签字节中提取第一张内嵌封面。
     *
     * <p>调用方可能只传了标签开头一段（Range 读取前缀），所以每帧都先检查
     * 它是否完整落在已有字节里；不完整就放弃，而不是把残缺数据当图片返回。
     *
     * @param tag 从文件偏移 0 开始的 ID3v2 标签字节（可以是前缀）
     * @return 图片字节（JPEG/PNG/GIF/BMP/WEBP），没有封面时返回 null
     */
    static byte[] extractCover(byte[] tag) {
        if (tag == null || tag.length < 10) {
            return null;
        }
        if (tag[0] != 'I' || tag[1] != 'D' || tag[2] != '3') {
            return null;
        }
        int version = tag[3] & 0xff;
        int flags = tag[5] & 0xff;
        int tagSize = synchsafe(tag, 6);
        int end = Math.min(tag.length, 10 + tagSize);
        int pos = 10;
        if (version >= 3 && (flags & 0x40) != 0) {
            int extSize = version == 4 ? synchsafe(tag, pos) : bigEndian32(tag, pos);
            if (extSize < 0) {
                return null;
            }
            pos += version == 4 ? extSize : 4 + extSize;
        }
        while (pos < end) {
            if (version == 2) {
                if (pos + 6 > end) {
                    break;
                }
                String id = ascii(tag, pos, 3);
                int size = bigEndian24(tag, pos + 3);
                int frameStart = pos + 6;
                int frameEnd = frameStart + size;
                if (id.trim().isEmpty() || size <= 0 || frameEnd > end) {
                    break;
                }
                if ("PIC".equals(id)) {
                    return parseFrame(tag, frameStart, frameEnd, true);
                }
                pos = frameEnd;
            } else {
                if (pos + 10 > end) {
                    break;
                }
                String id = ascii(tag, pos, 4);
                int size = version == 4 ? synchsafe(tag, pos + 4) : bigEndian32(tag, pos + 4);
                int frameStart = pos + 10;
                int frameEnd = frameStart + size;
                if (id.trim().isEmpty() || size <= 0 || frameEnd > end) {
                    break;
                }
                if ("APIC".equals(id)) {
                    return parseFrame(tag, frameStart, frameEnd, false);
                }
                pos = frameEnd;
            }
        }
        return null;
    }

    /**
     * 从 ID3v2 标签字节中读取 TLEN（时长，毫秒）。
     *
     * <p>只认 TLEN 文本帧：编码 0（ISO-8859-1）直接按数字解析，
     * 编码 1/2/3 也做解码，以防外部工具用别的编码改写。
     * 标签里没有 TLEN 或前缀不含该帧时返回 -1。
     *
     * @param tag 从文件偏移 0 开始的 ID3v2 标签字节（可以是前缀）
     * @return 时长毫秒数；没有时返回 -1
     */
    static long extractDurationMs(byte[] tag) {
        if (tag == null || tag.length < 10) {
            return -1;
        }
        if (tag[0] != 'I' || tag[1] != 'D' || tag[2] != '3') {
            return -1;
        }
        int version = tag[3] & 0xff;
        int flags = tag[5] & 0xff;
        int tagSize = synchsafe(tag, 6);
        int end = Math.min(tag.length, 10 + tagSize);
        int pos = 10;
        if (version >= 3 && (flags & 0x40) != 0) {
            int extSize = version == 4 ? synchsafe(tag, pos) : bigEndian32(tag, pos);
            if (extSize < 0) {
                return -1;
            }
            pos += version == 4 ? extSize : 4 + extSize;
        }
        if (version == 2) {
            return -1;   // v2.2 没有 TLEN
        }
        while (pos + 10 <= end) {
            String id = ascii(tag, pos, 4);
            int size = version == 4 ? synchsafe(tag, pos + 4) : bigEndian32(tag, pos + 4);
            int frameStart = pos + 10;
            int frameEnd = frameStart + size;
            if (id.trim().isEmpty() || size <= 0 || frameEnd > end) {
                break;
            }
            if ("TLEN".equals(id)) {
                long ms = parseTlen(tag, frameStart, frameEnd);
                if (ms > 0) {
                    return ms;
                }
            }
            pos = frameEnd;
        }
        return -1;
    }

    /** 解析 TLEN 帧体：编码标识 + 数字文本；解析失败返回 -1。 */
    private static long parseTlen(byte[] data, int start, int end) {
        if (start >= end) {
            return -1;
        }
        int enc = data[start] & 0xff;
        String text;
        if (enc == 1 || enc == 2) {
            int p = start + 1;
            boolean le = true;
            if (p + 2 <= end && (data[p] & 0xff) == 0xFF && (data[p + 1] & 0xff) == 0xFE) {
                p += 2;
            } else if (p + 2 <= end && (data[p] & 0xff) == 0xFE && (data[p + 1] & 0xff) == 0xFF) {
                p += 2;
                le = false;
            } else if (enc == 2) {
                le = false;
            }
            text = decodeUtf16(data, p, end, le);
        } else if (enc == 3) {
            text = new String(data, start + 1, end - start - 1, java.nio.charset.StandardCharsets.UTF_8);
        } else {
            text = ascii(data, start + 1, end - start - 1);
        }
        text = text.replace("\u0000", "").trim();
        if (text.isEmpty()) {
            return -1;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 解码一段 UTF-16 字节（可能含结尾的 0 终止符）。 */
    private static String decodeUtf16(byte[] data, int start, int end, boolean le) {
        int len = end - start;
        while (len >= 2 && data[start + len - 1] == 0 && data[start + len - 2] == 0) {
            len -= 2;
        }
        if (len <= 0) {
            return "";
        }
        return new String(data, start, len,
                le ? java.nio.charset.StandardCharsets.UTF_16LE
                   : java.nio.charset.StandardCharsets.UTF_16BE);
    }

    /** 解析 APIC/PIC 帧体：编码、MIME（或格式）、类型、描述，之后是图片数据。 */
    private static byte[] parseFrame(byte[] data, int start, int end, boolean isV22) {
        int pos = start;
        if (pos >= end) {
            return null;
        }
        int encoding = data[pos++] & 0xff;
        if (isV22) {
            if (pos + 4 > end) {
                return null;
            }
            pos += 3; // 3 字节图片格式（JPG/PNG）
            pos += 1; // 图片类型
        } else {
            while (pos < end && data[pos] != 0) {
                pos++;
            }
            if (pos >= end) {
                return null;
            }
            pos++; // MIME 结束符
            if (pos >= end) {
                return null;
            }
            pos++; // 图片类型
        }
        pos = skipDescription(data, pos, end, encoding);
        if (pos < 0 || pos >= end) {
            return null;
        }
        int length = end - pos;
        if (length < 8 || !looksLikeImage(data, pos, length)) {
            return null;
        }
        byte[] image = new byte[length];
        System.arraycopy(data, pos, image, 0, length);
        return image;
    }

    /** 跳过描述字段，返回图片数据起点。 */
    private static int skipDescription(byte[] data, int start, int end, int encoding) {
        int pos = start;
        if (encoding == 1 || encoding == 2) {
            while (pos + 1 < end) {
                if (data[pos] == 0 && data[pos + 1] == 0) {
                    return pos + 2;
                }
                pos += 2;
            }
            return -1;
        }
        while (pos < end) {
            if (data[pos] == 0) {
                return pos + 1;
            }
            pos++;
        }
        return -1;
    }

    /** 按常见图片魔数判断是否是可显示的图片。 */
    private static boolean looksLikeImage(byte[] data, int start, int length) {
        int b0 = data[start] & 0xff;
        int b1 = data[start + 1] & 0xff;
        if (length >= 3 && b0 == 0xff && b1 == 0xd8) {
            return true;
        }
        if (length >= 8 && b0 == 0x89 && data[start + 1] == 'P'
                && data[start + 2] == 'N' && data[start + 3] == 'G') {
            return true;
        }
        if (length >= 6 && data[start] == 'G' && data[start + 1] == 'I' && data[start + 2] == 'F') {
            return true;
        }
        if (length >= 2 && data[start] == 'B' && data[start + 1] == 'M') {
            return true;
        }
        return length >= 12 && data[start] == 'R' && data[start + 1] == 'I'
                && data[start + 2] == 'F' && data[start + 3] == 'F';
    }

    private static int synchsafe(byte[] data, int offset) {
        if (offset + 4 > data.length) {
            return -1;
        }
        int b0 = data[offset] & 0xff;
        int b1 = data[offset + 1] & 0xff;
        int b2 = data[offset + 2] & 0xff;
        int b3 = data[offset + 3] & 0xff;
        if ((b0 & 0x80) != 0 || (b1 & 0x80) != 0 || (b2 & 0x80) != 0 || (b3 & 0x80) != 0) {
            return -1;
        }
        return (b0 << 21) | (b1 << 14) | (b2 << 7) | b3;
    }

    private static int bigEndian32(byte[] data, int offset) {
        if (offset + 4 > data.length) {
            return -1;
        }
        return ((data[offset] & 0xff) << 24) | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
    }

    private static int bigEndian24(byte[] data, int offset) {
        if (offset + 3 > data.length) {
            return -1;
        }
        return ((data[offset] & 0xff) << 16) | ((data[offset + 1] & 0xff) << 8)
                | (data[offset + 2] & 0xff);
    }

    private static String ascii(byte[] data, int offset, int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append((char) (data[offset + i] & 0xff));
        }
        return builder.toString();
    }
}
