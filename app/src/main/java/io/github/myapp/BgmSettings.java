package io.github.myapp;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.File;

/**
 * 背景音乐设置（选中的曲子 + 混音音量）—— 存本地。
 *
 * 用途：导出 mp3 时，把人声和这首背景乐混合成一个文件。
 * 注意是「混进成品」，不是播放时叠加 —— 成品发给别人也能听到背景乐。
 *
 * 为什么和 AudioMeta 分开放：
 *   AudioMeta 里是会写进 mp3 文件头部的元信息（标题/艺术家），
 *   背景音乐是「导出时参与混音」的设置，两者用途不同，混在一起容易改错。
 *
 * 存的是文件的绝对路径（不是 content:// URI）：
 *   content URI 需要持久化权限，重启后可能失效；备份成真实路径更稳，
 *   且背景音乐本来就在本地文件里。
 */
public final class BgmSettings {

    private BgmSettings() {}

    private static final String PREFS = "bgm_settings";
    private static final String K_PATH = "music_path";
    private static final String K_VOLUME = "volume";
    private static final String K_DUCK = "duck_on";
    private static final String K_DUCK_LEVEL = "duck_level";

    /** 默认音量（0-100）：30% 正好压在人声下面，不抢。 */
    public static final int DEFAULT_VOLUME = 30;

    /** 闪避关闭时，背景音乐按原样混入，不做压减。 */
    public static final int DUCK_OFF = 0;
    /** 闪避档位：轻柔 / 标准 / 强力。 */
    public static final int DUCK_SOFT = 1;
    public static final int DUCK_NORMAL = 2;
    public static final int DUCK_STRONG = 3;
    /** 默认档位：标准，均衡自然，适合大多数配音场景。 */
    public static final int DEFAULT_DUCK_LEVEL = DUCK_NORMAL;

    private static String cachedPath = null;
    private static int cachedVolume = -1;
    private static Boolean cachedDuckOn = null;
    private static int cachedDuckLevel = -1;

    // ======================= 读取 =======================

    /** 背景音乐文件路径；未选择返回 null。 */
    public static String getMusicPath(Context ctx) {
        if (cachedPath != null) return cachedPath.isEmpty() ? null : cachedPath;
        String p = prefs(ctx).getString(K_PATH, "");
        cachedPath = p == null ? "" : p;
        return cachedPath.isEmpty() ? null : cachedPath;
    }

    /** 背景音乐音量百分比 0-100。 */
    public static int getVolume(Context ctx) {
        if (cachedVolume >= 0) return cachedVolume;
        int v = prefs(ctx).getInt(K_VOLUME, DEFAULT_VOLUME);
        if (v < 0) v = 0;
        if (v > 100) v = 100;
        cachedVolume = v;
        return v;
    }

    /** 闪避开关是否打开。默认关：走普通混音，不做压减。 */
    public static boolean isDuckOn(Context ctx) {
        if (cachedDuckOn != null) return cachedDuckOn.booleanValue();
        boolean on = prefs(ctx).getBoolean(K_DUCK, false);
        cachedDuckOn = Boolean.valueOf(on);
        return on;
    }

    /**
     * 当前闪避档位（DUCK_OFF / DUCK_SOFT / DUCK_NORMAL / DUCK_STRONG）。
     * 开关关着时返回 DUCK_OFF；档位值只存 1–3，读到非法值兜底为标准。
     */
    public static int getDuckLevel(Context ctx) {
        if (!isDuckOn(ctx)) return DUCK_OFF;
        if (cachedDuckLevel >= 0) return cachedDuckLevel;
        int v = prefs(ctx).getInt(K_DUCK_LEVEL, DEFAULT_DUCK_LEVEL);
        if (v < DUCK_SOFT || v > DUCK_STRONG) v = DEFAULT_DUCK_LEVEL;
        cachedDuckLevel = v;
        return v;
    }

    /** 档位默认值（即使开关没开，也记住上次选的档位，重新打开不必重选）。 */
    public static int getDuckLevelPref(Context ctx) {
        if (cachedDuckLevel >= 0) return cachedDuckLevel;
        int v = prefs(ctx).getInt(K_DUCK_LEVEL, DEFAULT_DUCK_LEVEL);
        if (v < DUCK_SOFT || v > DUCK_STRONG) v = DEFAULT_DUCK_LEVEL;
        cachedDuckLevel = v;
        return v;
    }

    // ======================= 保存 =======================

    public static void setMusicPath(Context ctx, String path) {
        cachedPath = path == null ? "" : path;
        prefs(ctx).edit().putString(K_PATH, cachedPath).apply();
    }

    public static void setVolume(Context ctx, int volume) {
        if (volume < 0) volume = 0;
        if (volume > 100) volume = 100;
        cachedVolume = volume;
        prefs(ctx).edit().putInt(K_VOLUME, volume).apply();
    }

    /** 打开 / 关闭闪避。 */
    public static void setDuckOn(Context ctx, boolean on) {
        cachedDuckOn = Boolean.valueOf(on);
        prefs(ctx).edit().putBoolean(K_DUCK, on).apply();
    }

    /** 记住闪避档位（1-3）。 */
    public static void setDuckLevel(Context ctx, int level) {
        if (level < DUCK_SOFT || level > DUCK_STRONG) level = DEFAULT_DUCK_LEVEL;
        cachedDuckLevel = level;
        prefs(ctx).edit().putInt(K_DUCK_LEVEL, level).apply();
    }

    // ======================= 工具 =======================

    /** 选中的文件是否还在。 */
    public static boolean hasMusic(Context ctx) {
        String p = getMusicPath(ctx);
        if (p == null) return false;
        try {
            File f = new File(p);
            return f.exists() && f.length() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 显示用的名字 + 文件大小，例如「我的BGM · 3.2 MB」；没选返回「未选择」。 */
    public static String displayNameWithSize(Context ctx) {
        String p = getMusicPath(ctx);
        if (p == null) return "未选择";
        String name = new File(p).getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        long bytes = 0;
        try {
            File f = new File(p);
            if (f.exists()) bytes = f.length();
        } catch (Throwable ignored) {}
        if (bytes <= 0) return name + "（文件已丢失）";
        return name + " · " + humanSize(bytes);
    }

    /** 字节数转成人类可读的大小。 */
    public static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    /** 显示用的简短文件名（去掉路径和扩展名）。 */
    public static String displayName(Context ctx) {
        String p = getMusicPath(ctx);
        if (p == null) return "未选择";
        String name = new File(p).getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name;
    }

    /** 转成播放器用的 Uri。 */
    public static Uri toUri(Context ctx) {
        String p = getMusicPath(ctx);
        return p == null ? null : Uri.fromFile(new File(p));
    }

    private static android.content.SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                  .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
