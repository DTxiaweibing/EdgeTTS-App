package io.github.myapp;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * SYLT（ID3 同步歌词帧）解析与帧头补齐工具。
 *
 * <p>SYLT 帧体结构：
 * 编码(1) + 语言(3) + 时间戳格式(1) + 内容类型(1) + 内容描述(以 0 结尾)
 * + 若干条 [歌词文本 + 0 终止符 + 4 字节时间戳]。
 *
 * <p>导入 MP3 时用它把 SYLT 里的歌词还原成纯文本，
 * 这样只带 SYLT、没有 USLT/PRIV 的文件也能导入歌词。
 */
final class SyltParser {

    private SyltParser() {}

    /** 给 SYLT 帧体补上 10 字节 ID3v2.3 帧头（id + 普通整数长度 + 标志）。 */
    static byte[] withFrameHeader(byte[] body) {
        if (body == null) return null;
        byte[] frame = new byte[10 + body.length];
        frame[0] = 'S';
        frame[1] = 'Y';
        frame[2] = 'L';
        frame[3] = 'T';
        frame[4] = (byte) ((body.length >>> 24) & 0xFF);
        frame[5] = (byte) ((body.length >>> 16) & 0xFF);
        frame[6] = (byte) ((body.length >>> 8) & 0xFF);
        frame[7] = (byte) (body.length & 0xFF);
        System.arraycopy(body, 0, frame, 10, body.length);
        return frame;
    }

    /**
     * 从 SYLT 帧体还原纯文本歌词（每行一条同步数据）。
     *
     * @param body SYLT 帧体（不含 10 字节帧头）
     * @return 纯文本歌词；没有可用歌词或解析失败返回 null
     */
    static String parseText(byte[] body) {
        try {
            if (body == null || body.length < 7) return null;
            int enc = body[0] & 0xFF;
            int[] cursor = new int[]{6};
            // 跳过内容描述
            if (readString(body, cursor, enc) == null) return null;
            StringBuilder sb = new StringBuilder();
            int p = cursor[0];
            while (p + 4 <= body.length) {
                cursor[0] = p;
                String line = readString(body, cursor, enc);
                if (line == null) break;
                int next = cursor[0] + 4;   // 跳过 4 字节时间戳
                if (next > body.length) break;
                p = next;
                String t = line.trim();
                if (t.length() > 0) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(t);
                }
            }
            return sb.length() == 0 ? null : sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 读取一个以编码终止符结束的字符串，并把 cursor 推进到终止符之后。 */
    private static String readString(byte[] body, int[] cursor, int enc) {
        int start = cursor[0];
        if (start < 0 || start >= body.length) return null;
        if (enc == 1 || enc == 2) {
            int p = start;
            while (p + 1 < body.length && !(body[p] == 0 && body[p + 1] == 0)) p += 2;
            if (p + 1 >= body.length) return null;
            cursor[0] = p + 2;
            return decodeUtf16(body, start, p - start, enc);
        }
        int p = start;
        while (p < body.length && body[p] != 0) p++;
        if (p >= body.length) return null;
        cursor[0] = p + 1;
        Charset cs = enc == 3 ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
        return new String(body, start, p - start, cs);
    }

    /** 解码 UTF-16（enc=1 可带 BOM，enc=2 默认大端）。 */
    private static String decodeUtf16(byte[] body, int start, int len, int enc) {
        if (len <= 0) return "";
        boolean le = enc != 2;
        int s = start;
        int n = len;
        if (n >= 2 && (body[s] & 0xFF) == 0xFF && (body[s + 1] & 0xFF) == 0xFE) {
            s += 2;
            n -= 2;
            le = true;
        } else if (n >= 2 && (body[s] & 0xFF) == 0xFE && (body[s + 1] & 0xFF) == 0xFF) {
            s += 2;
            n -= 2;
            le = false;
        } else if (enc == 2) {
            le = false;
        }
        if (n <= 0) return "";
        return new String(body, s, n, le ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE);
    }
}
