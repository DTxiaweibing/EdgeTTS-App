package io.github.myapp.r2;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 秒级时间戳与可读时间文本（yyyy-MM-dd HH:mm:ss）互转。 */
final class TimeText {

    private static final String PATTERN = "yyyy-MM-dd HH:mm:ss";
    private static final String[] ACCEPTED = {
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm",
            "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm"
    };

    private TimeText() {
    }

    static String format(long epochSec) {
        return new SimpleDateFormat(PATTERN, Locale.CHINA).format(new Date(epochSec * 1000L));
    }

    /** 支持可读时间或纯数字时间戳；解析不了返回 null。 */
    static Long parse(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        if (text.matches("\\d{9,}")) {
            try {
                return Long.valueOf(Long.parseLong(text));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        for (String pattern : ACCEPTED) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.CHINA);
                format.setLenient(false);
                return Long.valueOf(format.parse(text).getTime() / 1000L);
            } catch (ParseException e) {
                // 这个格式不匹配，继续尝试下一个格式
            }
        }
        return null;
    }
}
