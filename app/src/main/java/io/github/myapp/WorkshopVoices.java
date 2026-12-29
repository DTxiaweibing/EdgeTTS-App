package io.github.myapp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 老夏语音工坊额外提供的 15 个中文音色。
 *
 * <p>微软 voices/list 只返回 14 个中文音色，这 15 个音色不在列表里，
 * 但老夏语音工坊后端可以正常合成。这里作为工坊专属音色补进播报人员列表，
 * 并在选中时自动走老夏线路。
 */
public final class WorkshopVoices {

    /** 工坊专属音色条目。 */
    public static final class Voice {
        public final String shortName;
        public final String displayName;
        public final boolean female;
        public final String trait;

        Voice(String shortName, String displayName, boolean female, String trait) {
            this.shortName = shortName;
            this.displayName = displayName;
            this.female = female;
            this.trait = trait;
        }
    }

    private static final Voice[] VOICES = {
        new Voice("zh-CN-XiaochenNeural", "晓辰", true, "知性"),
        new Voice("zh-CN-XiaohanNeural", "晓涵", true, "优雅"),
        new Voice("zh-CN-XiaomengNeural", "晓梦", true, "梦幻"),
        new Voice("zh-CN-XiaomoNeural", "晓墨", true, "文艺"),
        new Voice("zh-CN-XiaoqiuNeural", "晓秋", true, "成熟"),
        new Voice("zh-CN-XiaoruiNeural", "晓睿", true, "智慧"),
        new Voice("zh-CN-XiaoshuangNeural", "晓双", true, "活泼"),
        new Voice("zh-CN-XiaoxuanNeural", "晓萱", true, "清新"),
        new Voice("zh-CN-XiaoyanNeural", "晓颜", true, "柔美"),
        new Voice("zh-CN-XiaoyouNeural", "晓悠", true, "悠扬"),
        new Voice("zh-CN-XiaozhenNeural", "晓甄", true, "端庄"),
        new Voice("zh-CN-YunfengNeural", "云枫", false, "磁性"),
        new Voice("zh-CN-YunhaoNeural", "云皓", false, "豪迈"),
        new Voice("zh-CN-YunyeNeural", "云野", false, "野性"),
        new Voice("zh-CN-YunzeNeural", "云泽", false, "深沉"),
    };

    private static final Map<String, Voice> BY_NAME = new LinkedHashMap<String, Voice>();

    static {
        for (Voice v : VOICES) BY_NAME.put(v.shortName, v);
    }

    private WorkshopVoices() {
    }

    public static List<Voice> all() {
        return Collections.unmodifiableList(java.util.Arrays.asList(VOICES));
    }

    public static boolean isWorkshopVoice(String shortName) {
        return shortName != null && BY_NAME.containsKey(shortName);
    }

    /**
     * 是否走老夏线路：用户选了老夏线路，或选中的是工坊专属音色（微软直连没有这些音色）。
     */
    public static boolean shouldUseLaoxia(boolean routeSettingLaoxia, String shortName) {
        return routeSettingLaoxia || isWorkshopVoice(shortName);
    }

    /** 返回界面显示名（不含性别/标签）；不是工坊音色返回 null。 */
    public static String displayNameFor(String shortName) {
        Voice v = shortName == null ? null : BY_NAME.get(shortName);
        return v == null ? null : v.displayName;
    }

    /** 返回列表标签；不是工坊音色返回 null。 */
    public static String labelFor(String shortName) {
        Voice v = shortName == null ? null : BY_NAME.get(shortName);
        return v == null ? null : label(v);
    }

    private static String label(Voice v) {
        return v.displayName + " · 大陆" + (v.female ? "女声" : "男声")
            + "（" + v.trait + "·工坊）";
    }

    /**
     * 把 15 个工坊音色插到 anchor 之后；已有同名工坊项先移除，避免重复。
     */
    public static void insertAfterAnchor(List<String> names, List<String> labels, String anchor) {
        if (names == null || labels == null) return;
        if (names.size() != labels.size()) {
            throw new IllegalArgumentException("names/labels size mismatch");
        }
        for (int i = names.size() - 1; i >= 0; i--) {
            if (isWorkshopVoice(names.get(i))) {
                names.remove(i);
                labels.remove(i);
            }
        }
        int anchorIdx = anchor == null ? -1 : names.indexOf(anchor);
        int insertAt = anchorIdx >= 0 ? anchorIdx + 1 : names.size();
        for (int i = 0; i < VOICES.length; i++) {
            Voice v = VOICES[i];
            names.add(insertAt + i, v.shortName);
            labels.add(insertAt + i, label(v));
        }
    }
}
