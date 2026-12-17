package io.github.myapp;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * MP3 ID3v2.3 标签读写 —— 把映射表和封面直接塞进 mp3 文件里。
 *
 * 为什么要这么做：
 *   以前映射表存成同名 .ttsmap 伴生文件，问题很多——
 *   文件一改名/移动/复制就找不到；发给别人只发 mp3 就丢了原文；
 *   删除时容易留下孤儿文件。嵌进 mp3 之后单文件自包含，跟着文件走。
 *
 * 用到的三个帧：
 *   PRIV  ── 私有帧，owner="EdgeTTS"，内容是 GZIP(映射表纯文本)。
 *            普通播放器不会显示它的内容（不是文本帧），专业工具只能看到
 *            一段二进制，读不出原文。
 *   APIC  ── 图片帧，type=3 表示正面封面，用户自选的图会被嵌进去。
 *   SYLT  ── 标准同步歌词帧（ID3v2.3 规范帧）。华为音乐等系统播放器
 *            能直接识别它来显示歌词，这就是它的价值：不依赖我们的 App。
 *
 * 文件结构：
 *   [ID3 头 10 字节][APIC 帧（封面）][文本帧][PRIV 帧][SYLT 帧][USLT 帧][原始音频帧 0xFF 0xFB ...]
 *   封面故意放最前：列表页只读文件前 64K 就能拿到封面，
 *   不用把后面的映射表/歌词一起下载。音频数据一个字节都不动，
 *   MediaPlayer 自动跳过标签，播放不受影响。
 *
 * 重要约定：
 *   - 写入前会先剥离已有的 ID3v2 标签，避免叠加成「双层 ID3」。
 *   - 写入用「临时文件 + 原子改名」，中途失败不会把原文件写坏。
 *   - 本类不做任何 UI 操作，纯文件处理，可在子线程调用。
 */
public final class Mp3Tag {

    private Mp3Tag() {}

    // ===== 调试日志钩子：由 MainActivity 注入，定位导入 MP3 写坏/丢封面的问题 =====
    public interface Log {
        void log(String level, String msg);
    }
    private static volatile Log sLog = null;
    public static void setLogger(Log l) { sLog = l; }
    private static void d(String msg) {
        Log l = sLog;
        if (l != null) {
            try { l.log("MP3TAG", msg); } catch (Throwable ignored) {}
        }
    }

    // ======================= 常量 =======================

    /** PRIV 帧的 owner 标识。 */
    private static final String PRIV_OWNER = "EdgeTTS";
    /** ID3v2 头长度（不含标签体）。 */
    private static final int ID3_HEADER_SIZE = 10;
    /** ID3v2.3 标签体最大 256MB（synchsafe 4 字节 28 位）。 */
    private static final int ID3_MAX_TAG_SIZE = (1 << 28) - 1;

    // ======================= 解析结果 =======================

    /** 从 mp3 里读出来的标签内容。 */
    public static class Tags {
        /** 映射表纯文本（.ttsmap 格式），没有则为 null。 */
        public String mapData;
        /** 封面图片字节（JPEG/PNG），没有则为 null。 */
        public byte[] cover;
        /** 封面 MIME，如 image/jpeg。 */
        public String coverMime;
        /** ID3 标签占用的总字节数（含头），0 表示没有标签。 */
        public int tagLength;

        /**
         * 文本帧（歌名 / 艺术家 / 专辑等），键是帧 ID（TIT2、TPE1 …），
         * 值是解出来的字符串。没有的帧不会出现在里面。
         *
         * 用 Map 而不是一堆字段：以后要加新帧（比如 TCOM 作曲）不用改这里。
         */
        public final java.util.Map<String, String> texts =
            new java.util.LinkedHashMap<String, String>();

        /** 文件里有没有 SYLT 同步歌词帧。 */
        public boolean hasSylt;
        /** 文件里有没有 USLT 歌词帧（LRC 文本）。 */
        public boolean hasUslt;
        /** 文件里有没有 PRIV 私有帧（本 App 的映射表）。 */
        public boolean hasPriv;
        /**
         * 原样保留的 SYLT 帧（含 v2.3 帧头）。
         * 导入外部 MP3 只改歌名/封面时，文本框里没有新歌词，
         * 重新写标签不能把文件原有的歌词丢掉。
         */
        public byte[] syltFrame;
        /** 原样保留的 USLT 歌词文本。 */
        public String usltText;

        /** 取某个文本帧；没有返回空串（调用方不用判空）。 */
        public String text(String frameId) {
            if (frameId == null) return "";
            String v = texts.get(frameId);
            return v == null ? "" : v;
        }
    }

    // ======================= 读取 =======================

    /**
     * 读取 mp3 里嵌的映射表和封面。
     * 读不到（没标签 / 格式不对 / 文件损坏）时返回的对象里字段为 null，不抛异常。
     */
    public static Tags read(File mp3) {
        Tags out = new Tags();
        if (mp3 == null || !mp3.exists() || mp3.length() < ID3_HEADER_SIZE) {
            d("read: 文件为空/不存在/过小，跳过 path=" + (mp3 == null ? "null" : mp3.getAbsolutePath()));
            return out;
        }

        InputStream in = null;
        try {
            in = new FileInputStream(mp3);
            byte[] header = new byte[ID3_HEADER_SIZE];
            if (readFully(in, header) < ID3_HEADER_SIZE) {
                d("read: 头不足10字节 " + mp3.getName());
                return out;
            }
            if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') {
                d("read: 没有ID3头(前3字节=" + (char) header[0] + (char) header[1] + (char) header[2]
                    + ") " + mp3.getName() + " 文件" + mp3.length() + "B");
                return out;
            }

            int version = header[3] & 0xFF;
            int flags = header[5] & 0xFF;
            int tagSize = synchsafeToInt(header, 6);
            if (tagSize <= 0 || tagSize > ID3_MAX_TAG_SIZE) return out;
            out.tagLength = ID3_HEADER_SIZE + tagSize;
            d("read: " + mp3.getName() + " ID3v2." + version + " flags=" + flags
                + " tagBody=" + tagSize + "B 总标签=" + out.tagLength + "B 文件=" + mp3.length() + "B");

            // 扩展头（v2.3 的 0x40 标志）先跳过
            if (version == 3 && (flags & 0x40) != 0) {
                byte[] ext = new byte[4];
                if (readFully(in, ext) < 4) return out;
                int extSize = readInt(ext, 0);
                if (extSize > 0) skipFully(in, extSize - 4);
            }

            // 逐帧读，只关心 PRIV 和 APIC
            long consumed = 0;
            byte[] fh = new byte[ID3_HEADER_SIZE];
            while (consumed + ID3_HEADER_SIZE <= tagSize) {
                int n = readFully(in, fh);
                if (n < ID3_HEADER_SIZE) break;
                consumed += ID3_HEADER_SIZE;

                // 帧 id 遇 0 表示进入填充区
                if (fh[0] == 0) break;

                String fid = new String(fh, 0, 4, "ISO-8859-1");
                // v2.3 的帧长度是普通整数；v2.4 改成了 synchsafe。
                // 不区分版本的话，任何被 v2.4 工具（AIMP、TagScanner 等）
                // 重写过的标签都会被算错大小，导致读不到我们的 PRIV 帧。
                int fsize = (version >= 4) ? synchsafeToInt(fh, 4) : readInt(fh, 4);
                if (fsize <= 0 || fsize > tagSize) break;
                if (consumed + fsize > tagSize) break;

                byte[] body = new byte[fsize];
                if (readFully(in, body) < fsize) break;
                consumed += fsize;

                if ("PRIV".equals(fid)) {
                    out.hasPriv = true;
                    parsePriv(body, out);
                } else if ("APIC".equals(fid)) {
                    parseApic(body, out);
                    d("read: 帧 APIC 封面 " + body.length + "B mime=" + out.coverMime
                        + " 图字节=" + (out.cover == null ? -1 : out.cover.length));
                } else if ("SYLT".equals(fid)) {
                    // 只记「有没有」并把帧体存下来：导入加工时如果用户没提供新歌词，
                    // 原歌词要原样写回去，不能被这次重写标签弄丢。
                    out.hasSylt = true;
                    if (out.syltFrame == null) {
                        try {
                            byte[] syltHeader = frameHeader("SYLT", body.length);
                            byte[] full = new byte[syltHeader.length + body.length];
                            System.arraycopy(syltHeader, 0, full, 0, syltHeader.length);
                            System.arraycopy(body, 0, full, syltHeader.length, body.length);
                            out.syltFrame = full;
                        } catch (Throwable ignored) {}
                    }
                } else if ("USLT".equals(fid)) {
                    out.hasUslt = true;
                    if (out.usltText == null) parseUslt(body, out);
                    d("read: 帧 USLT 歌词 " + body.length + "B text="
                        + (out.usltText == null ? "null" : out.usltText.length() + "字"));
                } else if (fid.charAt(0) == 'T') {
                    // TXXX 是「自定义键值」不是普通文本帧，单独跳过，
                    // 免得把键名当成值读出来
                    if (!"TXXX".equals(fid)) parseText(body, fid, out);
                    d("read: 帧 " + fid + " = " + out.text(fid));
                }
            }
            d("read: " + mp3.getName() + " 读完 共帧字节=" + consumed
                + " 封面=" + (out.cover == null ? "无" : out.cover.length + "B")
                + " mapData=" + (out.mapData == null ? "无" : out.mapData.length() + "字"));
        } catch (Throwable t) {
            d("read: 异常 " + t.getClass().getSimpleName() + " " + t.getMessage());
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    /**
     * 解析一个文本帧（TIT2 / TPE1 / TALB …）。
     *
     * 帧体结构：编码标识(1) + 文本。四种编码按 ID3 规范处理：
     *   0 = ISO-8859-1，1 = UTF-16（带 BOM），2 = UTF-16BE，3 = UTF-8。
     * 我们自己写的是 1（UTF-16 + BOM），但读的时候要能认全，
     * 否则被其它工具（AIMP、TagScanner）改过的文件会读成乱码或空。
     */
    private static void parseText(byte[] body, String frameId, Tags out) {
        try {
            if (body.length < 2) return;
            int enc = body[0] & 0xFF;
            String text;
            if (enc == 1 || enc == 2) {
                // UTF-16：跳过 BOM（如果有），按 BOM 决定字节序
                int start = 1;
                boolean le = true;
                if (body.length >= 3 && (body[1] & 0xFF) == 0xFF && (body[2] & 0xFF) == 0xFE) {
                    start = 3; le = true;
                } else if (body.length >= 3 && (body[1] & 0xFF) == 0xFE && (body[2] & 0xFF) == 0xFF) {
                    start = 3; le = false;
                } else if (enc == 2) {
                    le = false;   // UTF-16BE 没有 BOM
                }
                int len = body.length - start;
                // 去掉结尾的 0 终止符（UTF-16 是两字节对齐的 0）
                while (len >= 2 && body[start + len - 1] == 0 && body[start + len - 2] == 0) len -= 2;
                text = new String(body, start, len, le ? "UTF-16LE" : "UTF-16BE");
            } else if (enc == 3) {
                int len = body.length - 1;
                while (len > 0 && body[len] == 0) len--;
                text = new String(body, 1, len, "UTF-8");
            } else {
                int len = body.length - 1;
                while (len > 0 && body[len] == 0) len--;
                text = new String(body, 1, len, "ISO-8859-1");
            }
            text = text.replace("\u0000", "").trim();
            if (text.length() > 0) out.texts.put(frameId, text);
        } catch (Throwable ignored) {}
    }

    /**
     * 解析 USLT 帧体：编码(1) + 语言(3) + 内容描述(编码终止符) + 歌词文本。
     *
     * <p>只取歌词正文，用来在导入 MP3 加工时保留原歌词（LRC 文本原样暂存）。
     */
    private static void parseUslt(byte[] body, Tags out) {
        try {
            if (body.length < 5) return;
            int enc = body[0] & 0xFF;
            int p = 4;   // 跳过编码字节和 3 字节语言码
            if (enc == 1 || enc == 2) {
                while (p + 1 < body.length && !(body[p] == 0 && body[p + 1] == 0)) p += 2;
                p += 2;
            } else {
                while (p < body.length && body[p] != 0) p++;
                p++;
            }
            if (p >= body.length) return;
            String text = decodeText(body, p, body.length - p, enc);
            if (text != null && text.trim().length() > 0) out.usltText = text;
        } catch (Throwable ignored) {}
    }

    /** 按 ID3 编码标识解码一段文本（去掉结尾的 0 终止符）。 */
    private static String decodeText(byte[] body, int start, int len, int enc) {
        if (len <= 0) return "";
        if (enc == 1 || enc == 2) {
            boolean le = true;
            int s = start;
            int n = len;
            if (n >= 2 && (body[s] & 0xFF) == 0xFF && (body[s + 1] & 0xFF) == 0xFE) {
                s += 2; n -= 2; le = true;
            } else if (n >= 2 && (body[s] & 0xFF) == 0xFE && (body[s + 1] & 0xFF) == 0xFF) {
                s += 2; n -= 2; le = false;
            } else if (enc == 2) {
                le = false;
            }
            while (n >= 2 && body[s + n - 1] == 0 && body[s + n - 2] == 0) n -= 2;
            if (n <= 0) return "";
            java.nio.charset.Charset cs = le
                ? java.nio.charset.StandardCharsets.UTF_16LE
                : java.nio.charset.StandardCharsets.UTF_16BE;
            return new String(body, s, n, cs);
        }
        int n = len;
        while (n > 0 && body[start + n - 1] == 0) n--;
        java.nio.charset.Charset cs = (enc == 3)
            ? java.nio.charset.StandardCharsets.UTF_8
            : java.nio.charset.StandardCharsets.ISO_8859_1;
        return new String(body, start, n, cs);
    }

    /** 解析 PRIV 帧：owner\0 + GZIP(映射表文本)。 */
    private static void parsePriv(byte[] body, Tags out) {
        try {
            int zero = -1;
            for (int i = 0; i < body.length; i++) {
                if (body[i] == 0) { zero = i; break; }
            }
            if (zero <= 0) return;
            String owner = new String(body, 0, zero, "ISO-8859-1");
            if (!PRIV_OWNER.equals(owner)) return;

            byte[] payload = new byte[body.length - zero - 1];
            System.arraycopy(body, zero + 1, payload, 0, payload.length);
            if (payload.length == 0) return;

            out.mapData = gunzipToString(payload);
        } catch (Throwable ignored) {}
    }

    /** 解析 APIC 帧：编码(1) + MIME\0 + 图片类型(1) + 描述\0 + 图片数据。 */
    private static void parseApic(byte[] body, Tags out) {
        try {
            if (body.length < 4) return;
            int p = 0;
            int encoding = body[p++] & 0xFF;

            // MIME（latin-1，以 0 结尾）
            int mimeStart = p;
            while (p < body.length && body[p] != 0) p++;
            String mime = new String(body, mimeStart, p - mimeStart, "ISO-8859-1");
            p++;   // 跳过结尾 0

            if (p >= body.length) return;
            int picType = body[p++] & 0xFF;

            // 描述（按 encoding 决定 0 是 1 字节还是 2 字节）
            if (encoding == 1 || encoding == 2) {
                // UTF-16：描述以 0x00 0x00 结尾
                while (p + 1 < body.length && !(body[p] == 0 && body[p + 1] == 0)) p += 2;
                p += 2;
            } else {
                while (p < body.length && body[p] != 0) p++;
                p++;
            }

            if (p >= body.length) return;
            byte[] img = new byte[body.length - p];
            System.arraycopy(body, p, img, 0, img.length);
            if (img.length == 0) return;

            out.cover = img;
            out.coverMime = (mime == null || mime.isEmpty()) ? "image/jpeg" : mime;
            // picType 只做记录用途，这里不额外暴露
        } catch (Throwable ignored) {}
    }

    // ======================= 写入 =======================

    /**
     * 把映射表和封面嵌入 mp3。
     *
     * 会先剥离文件里已有的 ID3v2 标签再写新的，所以重复调用是安全的。
     * 写入过程：读原文件 → 新文件 = 新标签 + 原音频 → 原子替换。
     *
     * @param mp3      目标 mp3（会被原地替换）
     * @param mapData  映射表纯文本，null 或空表示不写映射表
     * @param cover    封面图片字节，null 或空表示不写封面
     * @param coverMime 封面 MIME，null 时按 JPEG 处理
     * @return 是否成功
     */
    public static boolean write(File mp3, String mapData, byte[] cover, String coverMime) {
        return write(mp3, mapData, cover, coverMime, null, null, null);
    }

    /**
     * 同上，额外写入一帧 SYLT 同步歌词（可为 null）。
     *
     * @param syltFrame 由 {@link SyltLyrics#buildFrame(String, List, int)} 生成的
     *                  完整帧（含 10 字节帧头）；null 表示不写歌词
     */
    public static boolean write(File mp3, String mapData, byte[] cover, String coverMime,
                                byte[] syltFrame) {
        return write(mp3, mapData, cover, coverMime, syltFrame, null, null);
    }

    /**
     * 同上，再加一帧 USLT（不带时间戳的歌词帧，内容放 LRC 文本）。
     *
     * 为什么需要 USLT：AIMP 官方开发者确认「AIMP 读的是 USLT，且要求
     * 里面是 LRC 兼容格式」，SYLT 目前几乎没有播放器支持。只写 SYLT
     * 就会出现「能看到整段文字但不滚动」的情况。
     *
     * @param usltText 写进 USLT 的歌词文本（通常是 LRC），null 表示不写
     */
    public static boolean write(File mp3, String mapData, byte[] cover, String coverMime,
                                byte[] syltFrame, String usltText) {
        return write(mp3, mapData, cover, coverMime, syltFrame, usltText, null);
    }

    /**
     * 同上，再写一组文本帧（歌名 / 艺术家 / 专辑等）。
     *
     * @param metaFrames 每项 = {帧ID, 文本}，例如 {"TIT2", "三体"}；
     *                   null 或空表示不写
     */
    public static boolean write(File mp3, String mapData, byte[] cover, String coverMime,
                                byte[] syltFrame, String usltText, List<String[]> metaFrames) {
        return write(mp3, mapData, cover, coverMime, syltFrame, usltText, metaFrames, true);
    }

    /**
     * 同上，外加一个「要不要写 PRIV 映射表」的总开关。
     *
     * 关掉时 mapData 会被完全忽略：既不写 PRIV 帧，也不影响其它帧。
     * 用于用户在歌曲信息面板里把「写入PRIV」设成否的情况——
     * 他想要的是一个不带私有数据的干净文件，这时不能偷偷塞回去。
     *
     * @param writePriv false = 跳过 PRIV 帧（其余照写）
     */
    public static boolean write(File mp3, String mapData, byte[] cover, String coverMime,
                                 byte[] syltFrame, String usltText, List<String[]> metaFrames,
                                 boolean writePriv) {
        d("write: === 开始 === file=" + (mp3 == null ? "null" : mp3.getAbsolutePath())
            + (mp3 == null ? "" : " 大小=" + mp3.length() + "B"));
        if (mp3 == null || !mp3.exists() || mp3.length() == 0) {
            d("write: 文件无效，直接返回 false");
            return false;
        }
        // 关掉 PRIV 就从这一层开始当它没有，后面所有判断都跟着走
        if (!writePriv) mapData = null;
        d("write: 入参 mapData=" + (mapData == null ? "null" : mapData.length() + "字")
            + " cover=" + (cover == null ? "null" : cover.length + "B/" + coverMime)
            + " sylt=" + (syltFrame == null ? "null" : syltFrame.length + "B")
            + " uslt=" + (usltText == null ? "null" : usltText.length() + "字")
            + " meta帧=" + (metaFrames == null ? 0 : metaFrames.size())
            + " writePriv=" + writePriv);
        if (isEmpty(mapData) && (cover == null || cover.length == 0)
            && (syltFrame == null || syltFrame.length == 0) && isEmpty(usltText)
            && (metaFrames == null || metaFrames.isEmpty())) {
            d("write: 所有内容为空，直接返回 false（不会写文件！）");
            return false;
        }

        File tmp = new File(mp3.getParentFile(), mp3.getName() + ".tagtmp");
        d("write: 临时文件=" + tmp.getAbsolutePath());
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            // 1. 组装新标签
            byte[] tag = buildTag(mapData, cover, coverMime, syltFrame, usltText, metaFrames);
            d("write: buildTag 结果=" + (tag == null ? "null" : tag.length + "B"));
            if (tag == null || tag.length == 0) return false;

            // 2. 计算原文件里音频数据的起始位置（跳过已有 ID3）
            int audioStart = probeId3Length(mp3);
            d("write: 原标签长度 audioStart=" + audioStart + "B，原文件=" + mp3.length() + "B，"
                + "预计新文件=" + (audioStart + (mp3.length() - audioStart) + tag.length) + "B");

            // 3. 写临时文件：新标签 + 原音频
            in = new FileInputStream(mp3);
            out = new FileOutputStream(tmp);
            out.write(tag);

            long skipped = in.skip(audioStart);
            if (skipped != audioStart) {
                // skip 不可靠时退回逐字节丢弃
                long left = audioStart;
                byte[] junk = new byte[8192];
                while (left > 0) {
                    int n = in.read(junk, 0, (int) Math.min(junk.length, left));
                    if (n <= 0) break;
                    left -= n;
                }
            }

            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            d("write: 临时文件写完 大小=" + tmp.length() + "B");

            // 4. 原子替换
            if (!tmp.renameTo(mp3)) {
                d("write: renameTo 失败，退回 copyOver 覆盖");
                // 某些文件系统 renameTo 会失败，退回拷贝覆盖
                copyOver(tmp, mp3);
                if (!tmp.delete()) tmp.deleteOnExit();
                d("write: copyOver 完成 最终大小=" + mp3.length() + "B");
            } else {
                d("write: renameTo 成功 最终大小=" + mp3.length() + "B");
            }
            return true;
        } catch (Throwable t) {
            d("write: ★异常★ " + t.getClass().getName() + " " + t.getMessage()
                + " 临时文件大小=" + (tmp.exists() ? tmp.length() : "不存在"));
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
            try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    // ======================= 只补时长 =======================

    /**
     * 只给 MP3 补/更新 TLEN（时长，毫秒）帧，**其余原始标签一律原样保留**：
     * 歌名、艺术家、专辑、封面、歌词（USLT/SYLT/PRIV）以及其它不认识的帧都不动。
     *
     * <p>用于「导入 MP3 → 读取本来信息 → 把时间长度写进去」这个最小流程。
     * 支持普通 ID3v2.3 / v2.4 标签（flags=0）；遇到扩展头 / 整体 unsync / footer
     * 这类少见的复杂标签返回 false，交给调用方走完整重写。
     * 没有 ID3 标签时新建一个只含 TLEN 的 v2.3 标签。
     *
     * @return true 表示已写回成功
     */
    public static boolean writeDurationOnly(File mp3, long durationMs) {
        d("writeDur: === 开始 === file=" + (mp3 == null ? "null" : mp3.getAbsolutePath())
            + " size=" + (mp3 == null ? -1 : mp3.length()) + "B duration=" + durationMs + "ms");
        if (mp3 == null || !mp3.exists() || mp3.length() == 0 || durationMs <= 0) {
            d("writeDur: 入参无效，返回 false");
            return false;
        }
        File tmp = new File(mp3.getParentFile(), mp3.getName() + ".dur_tmp");
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            int version = 3;
            boolean hadTag = false;
            int audioStart = 0;
            int tagSize = 0;
            byte[] body = null;
            in = new FileInputStream(mp3);
            byte[] h = new byte[10];
            if (readFully(in, h) == 10 && h[0] == 'I' && h[1] == 'D' && h[2] == '3') {
                version = h[3] & 0xFF;
                int flags = h[5] & 0xFF;
                tagSize = synchsafeToInt(h, 6);
                d("writeDur: 原标签 ID3v2." + version + " flags=" + flags + " tagBody=" + tagSize + "B");
                if (version < 3 || version > 4 || tagSize <= 0 || tagSize > ID3_MAX_TAG_SIZE) {
                    d("writeDur: 版本/大小不支持，返回 false");
                    return false;
                }
                if (flags != 0 || tagSize > mp3.length()) {
                    d("writeDur: flags!=0 或 tagSize>文件，返回 false（复杂标签，交给完整重写）");
                    return false;
                }
                body = new byte[tagSize];
                if (readFully(in, body) < tagSize) {
                    d("writeDur: 标签体读取不足，返回 false");
                    return false;
                }
                hadTag = true;
                audioStart = 10 + tagSize;
            } else {
                d("writeDur: 原文件没有ID3标签，将新建仅含TLEN的v2.3标签");
            }
            in.close();
            in = null;

            // 逐帧抄原标签，只跳过旧的 TLEN
            ByteArrayOutputStream frames = new ByteArrayOutputStream();
            if (hadTag && body != null) {
                int p = 0;
                while (p + 10 <= body.length) {
                    if (body[p] == 0) break;                         // padding
                    String fid = new String(body, p, 4, "ISO-8859-1");
                    int fsize = (version >= 4) ? synchsafeToInt(body, p + 4) : readInt(body, p + 4);
                    if (fsize < 0 || p + 10 + fsize > body.length) {
                        d("writeDur: ★帧错位★ fid=" + fid + " fsize=" + fsize
                            + " 但剩余=" + (body.length - p - 10) + "B，返回 false（不冒险写，保护原封面）");
                        return false;
                    }
                    d("writeDur: 保留原帧 " + fid + " " + fsize + "B"
                        + ("TLEN".equals(fid) ? "（旧时长帧，将替换）" : ""));
                    if (!"TLEN".equals(fid)) frames.write(body, p, 10 + fsize);
                    p += 10 + fsize;
                }
            }
            // 新 TLEN：ISO-8859-1 纯数字
            byte[] num = String.valueOf(durationMs).getBytes("ISO-8859-1");
            byte[] fb = new byte[10 + 1 + num.length];
            System.arraycopy("TLEN".getBytes("ISO-8859-1"), 0, fb, 0, 4);
            int fsize = 1 + num.length;
            if (version >= 4) {
                byte[] ss = intToSynchsafe(fsize);
                System.arraycopy(ss, 0, fb, 4, 4);
            } else {
                fb[4] = (byte) ((fsize >>> 24) & 0xFF);
                fb[5] = (byte) ((fsize >>> 16) & 0xFF);
                fb[6] = (byte) ((fsize >>> 8) & 0xFF);
                fb[7] = (byte) (fsize & 0xFF);
            }
            fb[10] = 0;                                               // 编码 0
            System.arraycopy(num, 0, fb, 11, num.length);
            frames.write(fb);
            byte[] all = frames.toByteArray();

            ByteArrayOutputStream tag = new ByteArrayOutputStream();
            tag.write('I'); tag.write('D'); tag.write('3');
            tag.write(version);
            tag.write(0);
            tag.write(0);                                             // flags=0
            tag.write(intToSynchsafe(all.length));
            tag.write(all);
            byte[] newTag = tag.toByteArray();
            d("writeDur: 新标签=" + newTag.length + "B（原标签体=" + tagSize + "B），音频起点=" + audioStart + "B");

            in = new FileInputStream(mp3);
            out = new FileOutputStream(tmp);
            out.write(newTag);
            skipFully(in, audioStart);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            d("writeDur: 临时文件写完=" + tmp.length() + "B");
            if (!tmp.renameTo(mp3)) {
                d("writeDur: renameTo 失败，退回 copyOver 覆盖");
                copyOver(tmp, mp3);
                if (!tmp.delete()) tmp.deleteOnExit();
                d("writeDur: copyOver 完成 最终=" + mp3.length() + "B");
            } else {
                d("writeDur: renameTo 成功 最终=" + mp3.length() + "B");
            }
            return true;
        } catch (Throwable t) {
            d("writeDur: ★异常★ " + t.getClass().getName() + " " + t.getMessage()
                + " 临时文件=" + (tmp.exists() ? tmp.length() : "不存在"));
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
            try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    /** 组装完整的 ID3v2.3 标签（含 10 字节头）。 */
    private static byte[] buildTag(String mapData, byte[] cover, String coverMime,
                                   byte[] syltFrame, String usltText,
                                   List<String[]> metaFrames) throws IOException {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();

        // --- APIC 帧：封面放最前面 ---
        // 为什么放最前：列表页只读文件前 64K 就能拿到封面。
        // 封面只有 30KB 左右，放开头则 10 + 10 + 30K 就能读全；
        // 放到最后（原顺序）前面还有 PRIV/SYLT/USLT，长文本能到 400KB+，
        // 64K 根本够不着。ID3 规范不要求帧顺序，播放器照常识别。
        if (cover != null && cover.length > 0) {
            String mime = (coverMime == null || coverMime.isEmpty()) ? "image/jpeg" : coverMime;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(0);                                   // 编码：ISO-8859-1
            body.write(mime.getBytes("ISO-8859-1"));         // MIME
            body.write(0);
            body.write(3);                                   // 图片类型：正面封面
            body.write("Cover".getBytes("ISO-8859-1"));      // 描述
            body.write(0);
            body.write(cover);                               // 图片数据
            byte[] b = body.toByteArray();
            frames.write(frameHeader("APIC", b.length));
            frames.write(b);
        }

        // --- 文本帧：歌名 / 艺术家 / 专辑等 ---
        // 用 UTF-16 带 BOM（编码标识 1）：ID3v2.3 规范里中文唯一稳妥的写法
        if (metaFrames != null) {
            for (String[] mf : metaFrames) {
                if (mf == null || mf.length < 2) continue;
                String id = mf[0];
                String val = mf[1];
                if (id == null || id.length() != 4 || val == null || val.isEmpty()) continue;
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                // TLEN 是纯数字时长（毫秒），外部工具/播放器常按 ASCII 直接解析；
                // 用编码 0（ISO-8859-1）写，避免 UTF-16 带 BOM 让它们读不出数字。
                if ("TLEN".equals(id)) {
                    body.write(0);                                // 编码：ISO-8859-1
                    body.write(val.getBytes("ISO-8859-1"));
                } else {
                    body.write(1);                                // 编码：UTF-16 带 BOM
                    body.write(0xFF);
                    body.write(0xFE);                             // 小端 BOM
                    body.write(val.getBytes("UTF-16LE"));
                }
                byte[] b = body.toByteArray();
                frames.write(frameHeader(id, b.length));
                frames.write(b);
            }
        }

        // --- PRIV 帧：映射表 ---
        if (!isEmpty(mapData)) {
            byte[] gz = gzip(mapData.getBytes("UTF-8"));
            byte[] owner = PRIV_OWNER.getBytes("ISO-8859-1");
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(owner);
            body.write(0);
            body.write(gz);
            byte[] b = body.toByteArray();
            frames.write(frameHeader("PRIV", b.length));
            frames.write(b);
        }

        // --- SYLT 帧：标准同步歌词（外部播放器可直接识别）---
        if (syltFrame != null && syltFrame.length > 10) {
            frames.write(syltFrame);
        }

        // --- USLT 帧：LRC 歌词（AIMP 等播放器真正读的就是这个）---
        if (!isEmpty(usltText)) {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(3);                                   // 编码：UTF-8
            body.write("chi".getBytes("ISO-8859-1"));        // 语言
            body.write(0);                                   // 内容描述：空
            body.write(usltText.getBytes("UTF-8"));          // 歌词正文（LRC）
            byte[] b = body.toByteArray();
            frames.write(frameHeader("USLT", b.length));
            frames.write(b);
        }

        byte[] frameBytes = frames.toByteArray();
        if (frameBytes.length == 0) return null;
        if (frameBytes.length > ID3_MAX_TAG_SIZE) {
            throw new IOException("标签过大：" + frameBytes.length + " 字节");
        }

        ByteArrayOutputStream tag = new ByteArrayOutputStream();
        tag.write('I'); tag.write('D'); tag.write('3');
        tag.write(3);                    // 版本 2.3
        tag.write(0);                    // 修订号
        tag.write(0);                    // 标志位：不用扩展头/不实验
        tag.write(intToSynchsafe(frameBytes.length));
        tag.write(frameBytes);
        return tag.toByteArray();
    }

    /** 构造 10 字节帧头：id(4) + 大小(4) + 标志(2)。 */
    private static byte[] frameHeader(String id, int size) throws IOException {
        byte[] h = new byte[10];
        byte[] idb = id.getBytes("ISO-8859-1");
        System.arraycopy(idb, 0, h, 0, 4);
        h[4] = (byte) ((size >>> 24) & 0xFF);
        h[5] = (byte) ((size >>> 16) & 0xFF);
        h[6] = (byte) ((size >>> 8) & 0xFF);
        h[7] = (byte) (size & 0xFF);
        h[8] = 0;
        h[9] = 0;
        return h;
    }

    // ======================= 工具 =======================

    /** 探测文件开头 ID3v2 标签总长度；没有标签返回 0。 */
    public static int probeId3Length(File mp3) {
        if (mp3 == null || !mp3.exists() || mp3.length() < ID3_HEADER_SIZE) return 0;
        InputStream in = null;
        try {
            in = new FileInputStream(mp3);
            byte[] h = new byte[ID3_HEADER_SIZE];
            if (readFully(in, h) < ID3_HEADER_SIZE) return 0;
            if (h[0] != 'I' || h[1] != 'D' || h[2] != '3') return 0;
            int size = synchsafeToInt(h, 6);
            if (size <= 0) return 0;
            // 末尾可能还有 ID3v1（128 字节），与开头无关，不用管
            return ID3_HEADER_SIZE + size;
        } catch (Throwable t) {
            return 0;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /** synchsafe 整数 → int（每字节只用低 7 位）。 */
    private static int synchsafeToInt(byte[] b, int off) {
        return ((b[off] & 0x7F) << 21)
             | ((b[off + 1] & 0x7F) << 14)
             | ((b[off + 2] & 0x7F) << 7)
             | (b[off + 3] & 0x7F);
    }

    /** int → synchsafe 4 字节。 */
    private static byte[] intToSynchsafe(int v) {
        return new byte[]{
            (byte) ((v >>> 21) & 0x7F),
            (byte) ((v >>> 14) & 0x7F),
            (byte) ((v >>> 7) & 0x7F),
            (byte) (v & 0x7F)
        };
    }

    /** 大端 int。 */
    private static int readInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
             | ((b[off + 1] & 0xFF) << 16)
             | ((b[off + 2] & 0xFF) << 8)
             | (b[off + 3] & 0xFF);
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int n = in.read(buf, total, buf.length - total);
            if (n <= 0) break;
            total += n;
        }
        return total;
    }

    private static void skipFully(InputStream in, long n) {
        try {
            long left = n;
            byte[] junk = new byte[8192];
            while (left > 0) {
                int got = in.read(junk, 0, (int) Math.min(junk.length, left));
                if (got <= 0) break;
                left -= got;
            }
        } catch (Throwable ignored) {}
    }

    private static void copyOver(File src, File dst) throws IOException {
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { out.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bos);
        gz.write(raw);
        gz.finish();
        gz.close();
        return bos.toByteArray();
    }

    private static String gunzipToString(byte[] gz) throws IOException {
        GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz));
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }
}
