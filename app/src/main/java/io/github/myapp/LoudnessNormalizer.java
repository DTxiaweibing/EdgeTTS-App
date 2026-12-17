package io.github.myapp;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用 FFmpeg 的 EBU R128 loudnorm 对整段音频做两遍响度校准，同时限制 true peak。
 *
 * <p>为什么要两遍：
 *   第一遍只测量（print_format=json），拿到 input_i / input_tp / input_lra /
 *   input_thresh / target_offset；第二遍把这些实测值传回 loudnorm，并设
 *   linear=true。这样能纯增益时就是纯增益，只有增益会顶到 true-peak 上限时
 *   才转动态压缩/限幅。
 *
 * <p>为什么整篇一次而不是每段一次：
 *   EBU R128 的综合响度需要足够长的素材才稳定；每段单独校准既容易测不准，
 *   也会让相邻段的音量出现跳变。调用方应把所有 chunk 合并后再调用本类。
 *
 * <p>为什么输出要重新编码：
 *   MP3 的增益没法只改头信息实现，必须解码成 PCM、过滤、再编码回 MP3。
 *   24kHz 单声道用 64kbps 足够，避免在 Edge 的 48kbps 源上二次损失过大。
 */
public final class LoudnessNormalizer {

    private LoudnessNormalizer() {}

    /** 目标综合响度（LUFS）。手机朗读/播客常用 -16；更保真可用 -18。 */
    public static final double TARGET_I = -16.0;
    /** 目标 true peak 上限（dBTP）。留出 MP3 编码过冲和 BGM 混音的余量。 */
    public static final double TARGET_TP = -1.5;
    /** 响度范围目标（LU）。对朗读影响不大。 */
    public static final double TARGET_LRA = 7.0;

    public static final int OUTPUT_SAMPLE_RATE = 24000;
    public static final int OUTPUT_BITRATE_KBPS = 64;

    /**
     * 重新编码成 MP3 时 LAME 会带来约 529 样本（24kHz 下约 22ms）的编码器延迟。
     * 这会让重编码后的音频比原始 chunk 时间线晚 22ms，WordBoundary 高亮需要
     * 整体加上这个偏移（实测纯重编码与 loudnorm 重编码都是 22ms，和 loudnorm 无关）。
     */
    public static final int REENCODE_DELAY_MS = 22;

    /** 校准结果。ok=false 时调用方应回退到原始音频，不要阻断生成。 */
    public static class Result {
        public boolean ok;
        /** 校准后的文件；失败时为 null。 */
        public File output;
        public String message = "";
        /** 第二遍实际执行的参数（排查用）。 */
        public String command = "";
        public double inputI = Double.NaN;
        public double inputTp = Double.NaN;
        public double outputI = Double.NaN;
        public double outputTp = Double.NaN;
        /** Linear 或 Dynamic（loudnorm 自动选择）。 */
        public String normalizationType = "";
    }

    /**
     * 对 input 做两遍 loudnorm，输出到 output。
     * 任何失败（静音、过短测不到、FFmpeg 返回失败、原生库缺失）都只返回 ok=false，
     * 不抛异常，由调用方决定回退策略。
     */
    public static Result normalize(File input, File output) {
        Result r = new Result();
        if (input == null || !input.exists() || input.length() == 0) {
            r.message = "输入音频不存在或为空";
            return r;
        }
        if (output == null) {
            r.message = "输出路径为空";
            return r;
        }
        try {
            try {
                if (input.getCanonicalPath().equals(output.getCanonicalPath())) {
                    r.message = "输入和输出不能是同一个文件";
                    return r;
                }
            } catch (Throwable ignored) {}
            File parent = output.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            if (output.exists() && !output.delete()) {
                r.message = "无法覆盖已有输出文件";
                return r;
            }

            // ---- 第一遍：只测量，不产生输出文件 ----
            String measureFilter = String.format(Locale.US,
                "loudnorm=I=%.1f:TP=%.1f:LRA=%.1f:print_format=json",
                TARGET_I, TARGET_TP, TARGET_LRA);
            String[] args1 = new String[]{
                "-hide_banner", "-nostats",
                "-i", input.getAbsolutePath(),
                "-af", measureFilter,
                "-f", "null", "-"
            };
            FFmpegSession s1 = FFmpegKit.executeWithArguments(args1);
            String logs1 = null;
            try { logs1 = s1.getOutput(); } catch (Throwable ignored) {}
            if (!ReturnCode.isSuccess(s1.getReturnCode())) {
                r.message = "响度测量失败：" + tail(logs1, 300);
                return r;
            }

            String json = extractJson(logs1);
            if (json == null) {
                r.message = "响度测量输出里找不到 JSON";
                return r;
            }
            double inputI = parseJsonNumber(json, "input_i");
            double inputTp = parseJsonNumber(json, "input_tp");
            double inputLra = parseJsonNumber(json, "input_lra");
            double inputThresh = parseJsonNumber(json, "input_thresh");
            double targetOffset = parseJsonNumber(json, "target_offset");

            // 静音 / 极短音频：loudnorm 会给 -inf 或测不出来，直接跳过校准
            if (Double.isNaN(inputI) || Double.isInfinite(inputI) || inputI <= -70.0) {
                r.message = "音频过短或为静音（input_i=" + fmt(inputI) + "），跳过响度校准";
                return r;
            }
            if (Double.isNaN(inputTp)) inputTp = TARGET_TP;
            if (Double.isNaN(inputLra)) inputLra = TARGET_LRA;
            if (Double.isNaN(inputThresh)) inputThresh = -70.0;
            if (Double.isNaN(targetOffset)) targetOffset = 0.0;
            r.inputI = inputI;
            r.inputTp = inputTp;

            // ---- 第二遍：带实测参数应用，重新编码为 24kHz 单声道 MP3 ----
            String applyFilter = String.format(Locale.US,
                "loudnorm=I=%.1f:TP=%.1f:LRA=%.1f"
                    + ":measured_I=%.2f:measured_TP=%.2f:measured_LRA=%.2f"
                    + ":measured_thresh=%.2f:offset=%.2f"
                    + ":linear=true:print_format=summary",
                TARGET_I, TARGET_TP, TARGET_LRA,
                inputI, inputTp, inputLra, inputThresh, targetOffset);
            String[] args2 = new String[]{
                "-y", "-hide_banner", "-nostats",
                "-i", input.getAbsolutePath(),
                "-af", applyFilter,
                "-ar", String.valueOf(OUTPUT_SAMPLE_RATE),
                "-ac", "1",
                "-c:a", "libmp3lame",
                "-b:a", OUTPUT_BITRATE_KBPS + "k",
                "-map_metadata", "-1",
                output.getAbsolutePath()
            };
            r.command = join(args2);
            FFmpegSession s2 = FFmpegKit.executeWithArguments(args2);
            String logs2 = null;
            try { logs2 = s2.getOutput(); } catch (Throwable ignored) {}
            if (!ReturnCode.isSuccess(s2.getReturnCode())
                || !output.exists() || output.length() == 0) {
                r.message = "响度校准失败（返回码 " + s2.getReturnCode() + "）：" + tail(logs2, 300);
                try { if (output.exists()) output.delete(); } catch (Throwable ignored) {}
                return r;
            }

            r.ok = true;
            r.output = output;
            r.outputI = parseSummary(logs2, "Output Integrated");
            r.outputTp = parseSummary(logs2, "Output True Peak");
            Matcher mType = Pattern.compile("Normalization Type:\\s*(\\w+)").matcher(
                logs2 == null ? "" : logs2);
            if (mType.find()) r.normalizationType = mType.group(1);

            StringBuilder sb = new StringBuilder();
            sb.append(String.format(Locale.US, "%.1f→%.1f LUFS，TP %.1f→%.1f dBTP",
                inputI,
                Double.isNaN(r.outputI) ? TARGET_I : r.outputI,
                inputTp,
                Double.isNaN(r.outputTp) ? TARGET_TP : r.outputTp));
            if (r.normalizationType.length() > 0) sb.append("，").append(r.normalizationType);
            r.message = sb.toString();
            return r;
        } catch (Throwable t) {
            r.ok = false;
            r.message = "响度校准异常：" + (t.getMessage() == null ? t.toString() : t.getMessage());
            return r;
        }
    }

    /** 从 FFmpeg 日志中取最后一个扁平的 {...} JSON 块（loudnorm print_format=json）。 */
    private static String extractJson(String logs) {
        if (logs == null) return null;
        int end = logs.lastIndexOf('}');
        if (end < 0) return null;
        int start = logs.lastIndexOf('{', end);
        if (start < 0) return null;
        return logs.substring(start, end + 1);
    }

    private static double parseJsonNumber(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]+)\"")
            .matcher(json);
        if (!m.find()) return Double.NaN;
        try {
            return Double.parseDouble(m.group(1));
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    private static double parseSummary(String logs, String label) {
        if (logs == null) return Double.NaN;
        Matcher m = Pattern.compile(Pattern.quote(label) + ":\\s*([-+]?[0-9]*\\.?[0-9]+)")
            .matcher(logs);
        if (!m.find()) return Double.NaN;
        try {
            return Double.parseDouble(m.group(1));
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    private static String fmt(double v) {
        if (Double.isNaN(v)) return "NaN";
        if (Double.isInfinite(v)) return v > 0 ? "+inf" : "-inf";
        return String.format(Locale.US, "%.2f", v);
    }

    /** 取尾部 n 个字符，避免把几万行日志塞进错误信息。 */
    private static String tail(String s, int n) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= n) return t;
        return "…" + t.substring(t.length() - n);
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
}
