package io.github.myapp;

/**
 * 文本大小限制 —— 防止大文件把 App 拖垮。
 *
 * 背景：用户导入几十万字的 txt 后，会连锁触发多个崩溃点：
 *   1. EditText 的 freezesText 会把全文塞进 Bundle，
 *      超出 Binder 1MB 事务限制 → TransactionTooLargeException 崩溃
 *   2. logBuffer 累积日志、SharedPreferences 写整段文本 → 内存和 IO 双爆
 *   3. 分段合成时 chunks 数量暴涨
 *
 * 这里集中定义阈值，并提供统一检查，避免各处各写一个数字。
 */
public final class TextLimits {

    private TextLimits() {}

    /**
     * 单次可导入的最大字数。
     *
     * 按中文 TTS 约 250 字/分钟估算：
     *   30,000 字 → 约 2 小时音频 → 生成耗时 2~4 分钟
     * 这是「用户愿意等」的合理上限。
     *
     * 为什么不设更大：20 万字虽然技术上能跑，但会生成 13 小时音频、
     * 花 13~27 分钟合成，用户早就失去耐心了，还白占几十 MB 存储。
     */
    public static final int MAX_IMPORT_CHARS = 30_000;

    /** 超过这个字数就提示用户（不阻止，只是警告）。约 1 小时音频。 */
    public static final int WARN_CHARS = 15_000;

    /** 会话持久化时最多保存多少字（只存开头，避免 SharedPreferences 过大）。 */
    public static final int MAX_SESSION_CHARS = 30_000;

    /** 日志缓冲区最大字符数，超出后截断前半部分。 */
    public static final int MAX_LOG_CHARS = 64_000;

    /**
     * 估算音频时长（分钟），按 250 字/分钟。
     * 用于提示用户「这段文本大概会生成多长的音频」。
     */
    public static int estimateAudioMinutes(int charCount) {
        return Math.max(1, charCount / 250);
    }

    /** 把分钟数格式化成「X 小时 Y 分钟」或「Y 分钟」。 */
    public static String fmtMinutes(int minutes) {
        if (minutes < 60) return minutes + " 分钟";
        int h = minutes / 60;
        int m = minutes % 60;
        return m == 0 ? (h + " 小时") : (h + " 小时 " + m + " 分钟");
    }

    /** 是否超出硬上限。 */
    public static boolean exceedsHardLimit(int charCount) {
        return charCount > MAX_IMPORT_CHARS;
    }

    /** 是否需要警告。 */
    public static boolean needsWarning(int charCount) {
        return charCount > WARN_CHARS;
    }

    /** 生成超限提示文案。 */
    public static String overLimitMessage(int actual) {
        return "文本太长（" + fmt(actual) + " 字），超过上限 "
            + fmt(MAX_IMPORT_CHARS) + " 字。\n"
            + "请拆分后再导入，否则容易内存不足。";
    }

    /** 生成接近上限的提示文案。 */
    public static String warningMessage(int actual) {
        return "文本较长（" + fmt(actual) + " 字），合成会比较慢，"
            + "建议确认设备内存充足";
    }

    /** 千分位格式化。 */
    public static String fmt(int n) {
        return String.format(java.util.Locale.US, "%,d", n);
    }
}
