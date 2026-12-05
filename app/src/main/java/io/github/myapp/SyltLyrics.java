package io.github.myapp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * SYLT（Synchronised Lyrics/Text）帧生成器 —— ID3v2.3 标准同步歌词帧。
 *
 * 为什么要这个：
 *   PRIV 帧只有我们自己的 App 看得懂；换成华为音乐、系统播放器、车机，
 *   它们不认识私有帧，歌词区就是空的。SYLT 是 ID3 规范里的标准帧，
 *   这些播放器会直接把里面的「时间 + 文本」当歌词显示出来，
 *   所以额外塞一帧 SYLT，等于让音频自己带着一份通用歌词。
 *
 * 帧结构（ID3v2.3 规范）：
 *   帧头： "SYLT" + 4 字节大小（普通整数，**不是** synchsafe）+ 2 字节标志
 *   帧体： 编码(1) + 语言(3) + 时间戳格式(1) + 内容类型(1)
 *          + 内容描述(以编码对应的 0 结尾)
 *          + 若干条同步数据，每条 = 文本 + 0x00 + 4 字节大端毫秒时间戳
 *
 * 几个容易踩的点：
 *   1. v2.3 的帧大小是普通 32 位整数；v2.4 才是 synchsafe。
 *      我们的标签是 v2.3，所以这里用普通整数。
 *   2. 时间戳必须**严格不减**，否则部分播放器解析会乱。
 *      这里做了单调递增钳制，坏数据也不会写出非法帧。
 *   3. 编码用 3（UTF-8）：严格说 v2.3 只定义了 0/1 两种编码，
 *      但 Android 系的解析器（含华为）普遍接受 3，中文才能正常显示。
 *      若某台设备显示乱码，把 ENCODING 改成 1 走 UTF-16 即可，见下方注释。
 *
 * 本类纯内存计算，不做文件 IO，可在任意线程调用。
 */
public final class SyltLyrics {

    private SyltLyrics() {}

    // ======================= 常量 =======================

    /**
     * 文本编码标识。
     *   3 = UTF-8（本项目默认，中文正常，Android 系解析器普遍支持）
     *   0 = ISO-8859-1（标准 v2.3 写法，但中文会乱码，不推荐）
     *   1 = UTF-16 带 BOM（标准 v2.3 且中文安全，兼容性最稳的备选）
     * 如果个别播放器歌词乱码，把这里改成 1，并把 encode() 改成 UTF-16 即可。
     */
    private static final int ENCODING = 3;

    /** 语言码：chi = ISO 639-2/B 中文，兼容性比 zho 好。 */
    private static final byte[] LANG = new byte[]{0x63, 0x68, 0x69};   // "chi"

    /** 时间戳格式：2 = 毫秒。 */
    private static final byte TIMESTAMP_FORMAT_MS = 2;

    /** 内容类型：1 = 歌词。 */
    private static final byte CONTENT_TYPE_LYRICS = 1;

    /** 一行歌词最长的字符数，超过就在句子标点处再切。 */
    private static final int MAX_LINE_CHARS = 28;

    /**
     * 最多输出多少行，防止极端文本写出超大帧。
     * 3 万字上限的文本按每行 28 字算约 1100 行，这里留足余量；
     * 3000 行帧体积约 110 KB，对 mp3 来说可以忽略。
     */
    private static final int MAX_LINES = 3000;

    /** 句末标点：用来把长段落切成一行行。 */
    private static final String SENTENCE_END = "。！？；…!?;\n";

    // ======================= 对外接口 =======================

    /**
     * 根据原文和词级时间边界生成完整的 SYLT 帧（含 10 字节帧头）。
     *
     * @param fullText   原始文本（要和高亮用的是同一份）
     * @param boundaries 词边界列表，每项 = {startMs, endMs, charPos}；
     *                   允许为 null / 空数组，此时按长度比例分配时间
     * @param totalMs    音频总时长（毫秒），boundaries 为空时用来估算
     * @return 完整帧字节；文本为空返回 null
     */
    public static byte[] buildFrame(String fullText, List<long[]> boundaries, int totalMs) {
        if (fullText == null || fullText.isEmpty()) return null;
        try {
            // 分行和时间分配统一交给 LyricLines，保证 SYLT 与 LRC 两边完全一致
            List<LyricLines.Line> lines = LyricLines.split(fullText, boundaries, totalMs);
            if (lines.isEmpty()) return null;

            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(ENCODING);
            body.write(LANG);
            body.write(TIMESTAMP_FORMAT_MS);
            body.write(CONTENT_TYPE_LYRICS);
            // 内容描述：空字符串 + 终止符（UTF-8 下就是单个 0x00）
            body.write(0);

            long prevMs = -1;
            int written = 0;
            for (LyricLines.Line ln : lines) {
                if (written >= MAX_LINES) break;
                String t = ln.text;
                if (t == null || t.isEmpty()) continue;

                // 时间戳单调不减，防止播放器解析异常
                long ms = ln.startMs;
                if (ms < 0) ms = 0;
                // 不超过音频总时长：词边界异常时也不写出「歌放完才出现」的歌词
                if (totalMs > 0 && ms > totalMs) ms = totalMs;
                if (ms < prevMs) ms = prevMs;
                prevMs = ms;

                body.write(t.getBytes("UTF-8"));
                body.write(0);
                body.write((int) ((ms >> 24) & 0xFF));
                body.write((int) ((ms >> 16) & 0xFF));
                body.write((int) ((ms >> 8) & 0xFF));
                body.write((int) (ms & 0xFF));
                written++;
            }
            if (written == 0) return null;

            byte[] content = body.toByteArray();

            // 10 字节帧头：id + 大小（普通整数）+ 标志
            ByteArrayOutputStream frame = new ByteArrayOutputStream(10 + content.length);
            frame.write('S');
            frame.write('Y');
            frame.write('L');
            frame.write('T');
            frame.write((content.length >>> 24) & 0xFF);
            frame.write((content.length >>> 16) & 0xFF);
            frame.write((content.length >>> 8) & 0xFF);
            frame.write(content.length & 0xFF);
            frame.write(0);   // 标志高字节
            frame.write(0);   // 标志低字节
            frame.write(content);
            return frame.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

}
