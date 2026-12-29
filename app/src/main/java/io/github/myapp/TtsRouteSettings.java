package io.github.myapp;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 语音合成线路设置：微软直连 / 老夏语音工坊。
 *
 * <p>老夏线路额外的音调、风格也存这里；全部立即写盘，下次启动继续生效。
 * 微软直连只用线路值，音调/风格只在老夏线路下发送给接口。
 */
public final class TtsRouteSettings {

    private TtsRouteSettings() {}

    public static final int ROUTE_DIRECT = 0;
    public static final int ROUTE_LAOXIA = 1;

    /** 老夏线路单段上限：接口单次最多 1500 字最稳，同时减少请求数。 */
    public static final int LAOXIA_CHUNK_SIZE = 1500;

    public static final int PITCH_MIN = -50;
    public static final int PITCH_MAX = 50;

    public static final String[] STYLE_IDS = {
        "general", "assistant", "chat", "customerservice", "newscast",
        "affectionate", "calm", "cheerful", "gentle", "lyrical", "serious"
    };

    public static final String[] STYLE_LABELS = {
        "通用", "智能助手", "聊天对话", "客服专业", "新闻播报",
        "亲切温暖", "平静舒缓", "愉快欢乐", "温和柔美", "抒情诗意", "严肃正式"
    };

    private static final String PREFS = "tts_route_settings";
    private static final String K_ROUTE = "route";
    private static final String K_PITCH = "pitch_hz";
    private static final String K_STYLE = "style";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int getRoute(Context ctx) {
        int v = prefs(ctx).getInt(K_ROUTE, ROUTE_DIRECT);
        return v == ROUTE_LAOXIA ? ROUTE_LAOXIA : ROUTE_DIRECT;
    }

    public static boolean isLaoxia(Context ctx) {
        return getRoute(ctx) == ROUTE_LAOXIA;
    }

    public static void setRoute(Context ctx, int route) {
        int v = route == ROUTE_LAOXIA ? ROUTE_LAOXIA : ROUTE_DIRECT;
        prefs(ctx).edit().putInt(K_ROUTE, v).apply();
    }

    public static int getPitchHz(Context ctx) {
        return clampPitch(prefs(ctx).getInt(K_PITCH, 0));
    }

    public static void setPitchHz(Context ctx, int hz) {
        prefs(ctx).edit().putInt(K_PITCH, clampPitch(hz)).apply();
    }

    public static String getStyle(Context ctx) {
        String s = prefs(ctx).getString(K_STYLE, "general");
        return isValidStyle(s) ? s : "general";
    }

    public static void setStyle(Context ctx, String style) {
        prefs(ctx).edit().putString(K_STYLE, isValidStyle(style) ? style : "general").apply();
    }

    public static int clampPitch(int hz) {
        if (hz < PITCH_MIN) return PITCH_MIN;
        if (hz > PITCH_MAX) return PITCH_MAX;
        return hz;
    }

    public static boolean isValidStyle(String style) {
        return indexOfStyle(style) >= 0;
    }

    public static int indexOfStyle(String style) {
        if (style == null) return -1;
        for (int i = 0; i < STYLE_IDS.length; i++) {
            if (STYLE_IDS[i].equals(style)) return i;
        }
        return -1;
    }

    public static String styleLabel(String style) {
        int idx = indexOfStyle(style);
        return idx >= 0 ? STYLE_LABELS[idx] : STYLE_LABELS[0];
    }

    /** 界面显示用音调：+10Hz / 0Hz / -10Hz。 */
    public static String formatPitch(int hz) {
        int v = clampPitch(hz);
        return (v > 0 ? "+" : "") + v + "Hz";
    }

    public static String routeName(Context ctx) {
        return isLaoxia(ctx) ? "老夏语音工坊" : "微软直连";
    }

    /** 日志/状态栏用的一行摘要。 */
    public static String describe(Context ctx) {
        if (!isLaoxia(ctx)) return "微软直连（精确逐词时间戳）";
        return "老夏语音工坊 · 音调 " + formatPitch(getPitchHz(ctx))
            + " · 风格 " + styleLabel(getStyle(ctx));
    }
}
