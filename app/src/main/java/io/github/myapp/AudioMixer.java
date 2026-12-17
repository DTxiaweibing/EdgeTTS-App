package io.github.myapp;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 把人声和背景音乐混成一个 mp3 —— 导出时真正产出「人声 + 背景乐」的成品。
 *
 * 为什么要 FFmpeg：
 *   Android 系统只有解码器，没有 MP3 编码器。混音必须先解成 PCM、
 *   按样本相加、再编码回 mp3，这整套只有 FFmpeg 能可靠完成。
 *
 * 为什么用 executeWithArguments 而不是 execute(字符串)：
 *   拼字符串要靠「加引号」来区分参数，路径里有空格/中文、滤镜里有
 *   [ ] ; = 这些符号时很容易被拆错，导致 ffmpeg 报「No such filter」之类
 *   莫名其妙的错误。直接传 String[] 数组，参数边界由数组决定，
 *   完全不用转义。
 *
 * 混音策略：
 *   人声是主体，时长由它决定；背景音乐用 -stream_loop -1 无限循环铺满，
 *   amix 的 duration=first 保证到人声结束就收尾。
 *   2 分钟的背景乐配 12 分钟人声也不会中途静音。
 *
 * 音量处理：
 *   normalize=0 必须加 —— 默认 amix 会把两路各降一半，人声听起来发闷。
 */
public final class AudioMixer {

    private AudioMixer() {}

    /**
     * 混音末端限幅：amix 用了 normalize=0，两路是直接相加，峰值可能超过 0dBFS。
     * 这里把上限压到约 -1.5dBFS（0.841），并关掉 alimiter 默认的自动增益
     * （level=0，否则它会自己把输出再拉高）；latency=1 补偿限幅器的 lookahead 延迟。
     */
    private static final String FINAL_LIMITER =
        ",alimiter=limit=0.841:attack=5:release=50:level=0:latency=1";

    /** 混音结果。 */
    public static class Result {
        public boolean ok;
        /** 混音后的文件；失败时为 null。 */
        public File output;
        /** 混音后的字节；成功且 output 可用时它来自 output。 */
        public byte[] data;
        /** 失败原因 / 成功说明。 */
        public String message;
        /** 实际执行的参数（排查用）。 */
        public String command;
    }

    /**
     * 探测 FFmpeg 是否可用（原生库有没有打进 APK）。
     * 返回版本字符串或错误说明。
     */
    public static String probe() {
        try {
            FFmpegSession s = FFmpegKit.executeWithArguments(new String[]{"-version"});
            String out = null;
            try { out = s.getOutput(); } catch (Throwable ignored) {}
            if (ReturnCode.isSuccess(s.getReturnCode()) && out != null && out.length() > 0) {
                String first = out.trim();
                int nl = first.indexOf('\n');
                if (nl > 0) first = first.substring(0, nl);
                return first;
            }
            return "FFmpeg 返回失败" + (out != null ? "：" + tail(out, 200) : "");
        } catch (Throwable t) {
            return "FFmpeg 原生库加载失败："
                + (t.getMessage() == null ? t.toString() : t.getMessage());
        }
    }

    /**
     * 混合人声与背景音乐（字节输入版：人声直接给内存字节）。
     *
     * @param voiceData 人声 mp3 字节（时长基准）
     * @param bgm       背景音乐（循环铺满人声长度）
     * @param volumePct 背景音乐音量 0-100
     * @param out       输出文件（已存在会被覆盖）
     */
    public static Result mix(byte[] voiceData, File bgm, int volumePct, File out,
                             int duckLevel) {
        Result r = new Result();
        if (voiceData == null || voiceData.length == 0) {
            r.message = "人声数据为空";
            return r;
        }
        if (bgm == null || !bgm.exists() || bgm.length() == 0) {
            r.message = "背景音乐文件不存在：" + (bgm == null ? "未设置" : bgm.getAbsolutePath());
            return r;
        }
        File voiceTmp = null;
        try {
            // 人声写临时文件喂给 ffmpeg（它要读文件路径）
            File parent = out.getParentFile();
            voiceTmp = File.createTempFile("mix_voice_", ".mp3",
                parent != null ? parent : new File("."));
            FileOutputStream fos = new FileOutputStream(voiceTmp);
            fos.write(voiceData);
            fos.close();
            Result base = mix(voiceTmp, bgm, volumePct, duckLevel, out);
            // 把字节也带上，调用方可以直接拿内存数据
            if (base.ok && base.output != null && base.output.exists()) {
                try {
                    java.io.FileInputStream fis = new java.io.FileInputStream(base.output);
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream(
                        (int) Math.min(base.output.length(), Integer.MAX_VALUE));
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = fis.read(buf)) > 0) baos.write(buf, 0, n);
                    fis.close();
                    base.data = baos.toByteArray();
                } catch (Throwable ignored) {}
            }
            return base;
        } catch (Throwable t) {
            r.message = "混音异常：" + (t.getMessage() == null ? t.toString() : t.getMessage());
            return r;
        } finally {
            try { if (voiceTmp != null && voiceTmp.exists()) voiceTmp.delete(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 混合人声与背景音乐。
     *
     * @param voice     人声 mp3（时长基准）
     * @param bgm       背景音乐（循环铺满人声长度）
     * @param volumePct 背景音乐音量 0-100
     * @param duckLevel 闪避档位：DUCK_OFF 不压减，DUCK_SOFT 轻柔，
     *                  DUCK_NORMAL 标准，DUCK_STRONG 强力
     * @param out       输出文件（已存在会被覆盖）
     */
    public static Result mix(File voice, File bgm, int volumePct, int duckLevel, File out) {
        Result r = new Result();
        if (voice == null || !voice.exists() || voice.length() == 0) {
            r.message = "人声文件不存在";
            return r;
        }
        if (bgm == null || !bgm.exists() || bgm.length() == 0) {
            r.message = "背景音乐文件不存在：" + (bgm == null ? "未设置" : bgm.getAbsolutePath());
            return r;
        }
        if (out == null) {
            r.message = "输出路径为空";
            return r;
        }
        if (volumePct < 0) volumePct = 0;
        if (volumePct > 100) volumePct = 100;
        float vol = volumePct / 100f;

        try {
            if (out.exists() && !out.delete()) {
                r.message = "无法覆盖已有输出文件";
                return r;
            }

            String[] args = buildArguments(voice, bgm, vol, duckLevel, out);
            r.command = join(args);

            FFmpegSession session = FFmpegKit.executeWithArguments(args);
            ReturnCode rc = session.getReturnCode();

            if (ReturnCode.isSuccess(rc) && out.exists() && out.length() > 0) {
                r.ok = true;
                r.output = out;
                r.message = "混音完成：" + (out.length() / 1024) + " KB";
                return r;
            }

            // 失败：尽量把 ffmpeg 自己说的话带回去
            String logs = null;
            String fail = null;
            try { logs = session.getOutput(); } catch (Throwable ignored) {}
            try { fail = session.getFailStackTrace(); } catch (Throwable ignored) {}
            StringBuilder sb = new StringBuilder("FFmpeg 混音失败（返回码 ")
                .append(rc == null ? "null" : rc.toString()).append("）");
            if (logs != null && logs.trim().length() > 0) {
                sb.append(" 输出：").append(tail(logs, 300));
            }
            if (fail != null && fail.trim().length() > 0) {
                sb.append(" 堆栈：").append(tail(fail, 200));
            }
            r.message = sb.toString();
            return r;
        } catch (Throwable t) {
            // 典型情况：libffmpegkit.so 没打包进 APK
            r.message = "混音异常：" + (t.getMessage() == null ? t.toString() : t.getMessage());
            return r;
        }
    }

    /**
     * 组装参数数组（不含 "ffmpeg" 本身）。
     *
     *   -y                    覆盖输出
     *   -i voice              第 0 路：人声
     *   -stream_loop -1       第 1 路无限循环
     *   -i bgm
     *   -filter_complex ...   [1:a]volume=X[bg] → [0:a][bg]amix
     *   -c:a libmp3lame       编码 mp3（audio 包自带 lame）
     */
    private static String[] buildArguments(File voice, File bgm, float vol,
                                           int duckLevel, File out) {
        String filter = buildFilter(vol, duckLevel);

        List<String> a = new ArrayList<String>();
        a.add("-y");
        a.add("-i");
        a.add(voice.getAbsolutePath());
        a.add("-stream_loop");
        a.add("-1");
        a.add("-i");
        a.add(bgm.getAbsolutePath());
        a.add("-filter_complex");
        a.add(filter);
        a.add("-map");
        a.add("[a]");
        a.add("-c:a");
        a.add("libmp3lame");
        a.add("-b:a");
        a.add("128k");
        a.add("-map_metadata");
        a.add("-1");
        a.add(out.getAbsolutePath());
        return a.toArray(new String[0]);
    }

    /**
     * 构建混音滤镜。
     *
     * 普通混音：BGM 按设定音量后和人声直接相加。
     * 闪避：人声分一路作 sidechaincompress 的侧链，人声响起时把 BGM
     * 压低对应 dB，停顿后按 release 平滑恢复。
     *
     * 闪避原理：让压缩器的阈值远低于人声门限，ratio 按档位目标压减
     * 比例保守设置（轻柔 2:1、标准 4:1、强力 8:1），人声电平越超
     * 阈值，BGM 被压得越低；level_sc 适度放大侧链以保证人声能稳
     * 定触发、停顿后能回升。attack/release 直接使用档位毫秒值。
     * 注：makeup 区间为 1–64，不能用于衰减，因此这里不设 makeup。
     *
     * @param vol BGM 基础音量线形值（0-1），由 volume= 实现
     * @param duckLevel BgmSettings 的 DUCK_OFF/SOFT/NORMAL/STRONG
     */
    private static String buildFilter(float vol, int duckLevel) {
        String baseBg = "[1:a]volume=" + vol;
        if (duckLevel == BgmSettings.DUCK_OFF) {
            return baseBg + "[bg];"
                 + "[0:a][bg]amix=inputs=2:duration=first:dropout_transition=0:normalize=0"
                 + FINAL_LIMITER + "[a]";
        }

        int ratio;
        int attackMs;
        int releaseMs;
        // 压减目标：轻柔约 4dB、标准约 6dB、强力约 8dB（实际量随电平浮动）。
        switch (duckLevel) {
            case BgmSettings.DUCK_SOFT:
                ratio = 2; attackMs = 20; releaseMs = 500;
                break;
            case BgmSettings.DUCK_STRONG:
                ratio = 8; attackMs = 5; releaseMs = 200;
                break;
            case BgmSettings.DUCK_NORMAL:
            default:
                ratio = 4; attackMs = 10; releaseMs = 300;
                break;
        }

        // threshold 下限约 0.001（-60dB），取门限值让弱人声也能触发；
        // knee 设到下限避免在阈值附近出现平滑过渡区。
        return "[1:a]volume=" + vol + "[bgRaw];"
             + "[0:a]asplit=2[voice][voiceSC];"
             + "[bgRaw][voiceSC]sidechaincompress=threshold=0.01:ratio=" + ratio
             + ":attack=" + attackMs + ":release=" + releaseMs + ":knee=1[ducked];"
             + "[voice][ducked]amix=inputs=2:duration=first:dropout_transition=0:normalize=0"
             + FINAL_LIMITER + "[a]";
    }

    /** 把参数拼成一行给人看（仅日志用，不用于执行）。 */
    private static String join(String[] args) {
        StringBuilder sb = new StringBuilder();
        for (String s : args) {
            if (sb.length() > 0) sb.append(' ');
            if (s.indexOf(' ') >= 0) sb.append('"').append(s).append('"');
            else sb.append(s);
        }
        return sb.toString();
    }

    /** 取尾部 n 个字符，避免把几万行塞进日志。 */
    private static String tail(String s, int n) {
        if (s == null) return null;
        String t = s.trim();
        if (t.length() <= n) return t;
        return "…" + t.substring(t.length() - n);
    }
}
