package io.github.myapp;

import io.github.whitemagic2014.tts.TTSVoice;
import io.github.whitemagic2014.tts.bean.Voice;
import io.github.whitemagic2014.tts.bean.VoiceTag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 播报人员（音色）数据源。
 *
 * 设计目标：
 *   1. 默认给出常用的中文音色（带中文昵称），打开 App 就能选；
 *   2. 同时支持加载库内置 voicesList.json 里的全部 318 个音色；
 *   3. 提供按语言/性别筛选，方便在手机上挑。
 */
public final class VoiceCatalog {

    /** 一条可选音色记录。 */
    public static class Entry {
        public final String shortName;   // 传给 Edge 的 name，如 zh-CN-XiaoxiaoNeural
        public final String displayName; // 界面上显示的中文名
        public final String gender;      // Male / Female
        public final String locale;      // zh-CN
        public final String tagLine;     // 例如 "女声 · 中文 · 温暖"

        Entry(String shortName, String displayName, String gender, String locale, String tagLine) {
            this.shortName = shortName;
            this.displayName = displayName;
            this.gender = gender;
            this.locale = locale;
            this.tagLine = tagLine;
        }

        /** Spinner 用的短标签。 */
        public String label() {
            return displayName + " · " + genderCn(gender);
        }

        @Override
        public String toString() {
            return label();
        }
    }

    private static final Map<String, String> NICKNAMES = new LinkedHashMap<String, String>();

    static {
        // ===== 中文（普通话）=====
        NICKNAMES.put("zh-CN-XiaoxiaoNeural", "晓晓");
        NICKNAMES.put("zh-CN-YunxiNeural", "云希");
        NICKNAMES.put("zh-CN-XiaoyiNeural", "晓伊");
        NICKNAMES.put("zh-CN-YunjianNeural", "云健");
        NICKNAMES.put("zh-CN-YunxiaNeural", "云夏");
        NICKNAMES.put("zh-CN-YunyangNeural", "云扬");
        NICKNAMES.put("zh-CN-liaoning-XiaobeiNeural", "晓北（辽宁）");
        NICKNAMES.put("zh-CN-shaanxi-XiaoniNeural", "晓妮（陕西）");

        // ===== 中文（其他）=====
        NICKNAMES.put("zh-TW-HsiaoChenNeural", "晓辰（台湾）");
        NICKNAMES.put("zh-TW-YunJheNeural", "云哲（台湾）");
        NICKNAMES.put("zh-TW-HsiaoYuNeural", "晓雨（台湾）");
        NICKNAMES.put("zh-HK-HiuMaanNeural", "曉曼（粤语）");
        NICKNAMES.put("zh-HK-WanLungNeural", "雲龍（粤语）");
        NICKNAMES.put("zh-HK-HiuGaaiNeural", "曉佳（粤语）");

        // ===== 英语 =====
        NICKNAMES.put("en-US-AriaNeural", "Aria");
        NICKNAMES.put("en-US-GuyNeural", "Guy");
        NICKNAMES.put("en-US-JennyNeural", "Jenny");
        NICKNAMES.put("en-US-ChristopherNeural", "Christopher");
        NICKNAMES.put("en-US-EricNeural", "Eric");
        NICKNAMES.put("en-US-AvaMultilingualNeural", "Ava（多语言）");
        NICKNAMES.put("en-US-MichelleNeural", "Michelle");
        NICKNAMES.put("en-US-RogerNeural", "Roger");
        NICKNAMES.put("en-US-SteffanNeural", "Steffan");
        NICKNAMES.put("en-GB-SoniaNeural", "Sonia");
        NICKNAMES.put("en-GB-RyanNeural", "Ryan");
        NICKNAMES.put("en-GB-LibbyNeural", "Libby");

        // ===== 日语 / 韩语 =====
        NICKNAMES.put("ja-JP-NanamiNeural", "七海");
        NICKNAMES.put("ja-JP-KeitaNeural", "圭太");
        NICKNAMES.put("ko-KR-SunHiNeural", "善熙");
        NICKNAMES.put("ko-KR-InJoonNeural", "仁俊");
    }

    /** 常用中文音色（顺序即默认下拉顺序）。 */
    private static final String[] DEFAULT_ORDER = {
            "zh-CN-XiaoxiaoNeural",
            "zh-CN-YunxiNeural",
            "zh-CN-XiaoyiNeural",
            "zh-CN-YunjianNeural",
            "zh-CN-YunyangNeural",
            "zh-CN-YunxiaNeural",
            "zh-CN-liaoning-XiaobeiNeural",
            "zh-CN-shaanxi-XiaoniNeural",
            "zh-TW-HsiaoChenNeural",
            "zh-HK-HiuMaanNeural",
            "en-US-AriaNeural",
            "en-US-AvaMultilingualNeural",
            "en-US-GuyNeural",
            "ja-JP-NanamiNeural",
            "ko-KR-SunHiNeural"
    };

    private static List<Voice> allVoicesCache;

    private VoiceCatalog() {
    }

    /** 全部音色（318 个），失败时返回空表。 */
    public static synchronized List<Voice> allVoices() {
        if (allVoicesCache == null) {
            List<Voice> list = null;
            try {
                list = TTSVoice.provides();
            } catch (Throwable ignored) {
                list = null;
            }
            allVoicesCache = (list == null) ? new ArrayList<Voice>() : list;
        }
        return allVoicesCache;
    }

    public static String genderCn(String gender) {
        if ("Female".equalsIgnoreCase(gender)) return "女声";
        if ("Male".equalsIgnoreCase(gender)) return "男声";
        return gender == null ? "未知" : gender;
    }

    private static String nicknameOf(String shortName) {
        String n = NICKNAMES.get(shortName);
        if (n != null) return n;
        // 没登记昵称时，取名字最后一段 Neural 前的部分
        int idx = shortName.indexOf('-');
        String tail = (idx > 0 && idx + 1 < shortName.length()) ? shortName.substring(idx + 1) : shortName;
        if (tail.endsWith("Neural")) tail = tail.substring(0, tail.length() - 6);
        return tail;
    }

    /**
     * 默认列表：常用音色优先，其余中文音色补齐。
     * 找不到对应 Voice 的项会被跳过。
     */
    public static List<Entry> defaultEntries() {
        List<Voice> voices = allVoices();
        Map<String, Voice> byName = new LinkedHashMap<String, Voice>();
        for (Voice v : voices) {
            if (v != null && v.getShortName() != null) byName.put(v.getShortName(), v);
        }

        List<Entry> out = new ArrayList<Entry>();
        for (String name : DEFAULT_ORDER) {
            Voice v = byName.get(name);
            if (v != null) out.add(toEntry(v));
        }
        // 其余中文音色补在后面
        for (Voice v : voices) {
            if (v == null || v.getShortName() == null) continue;
            if (!v.getShortName().startsWith("zh-")) continue;
            boolean dup = false;
            for (Entry e : out) {
                if (e.shortName.equals(v.getShortName())) { dup = true; break; }
            }
            if (!dup) out.add(toEntry(v));
        }
        return out;
    }

    /** 全部音色，按语言/名称排序。 */
    public static List<Entry> allEntries() {
        List<Entry> out = new ArrayList<Entry>();
        for (Voice v : allVoices()) {
            if (v == null || v.getShortName() == null) continue;
            out.add(toEntry(v));
        }
        return out;
    }

    private static Entry toEntry(Voice v) {
        String shortName = v.getShortName();
        String nick = nicknameOf(shortName);
        String gender = v.getGender();
        String locale = v.getLocale();
        StringBuilder sb = new StringBuilder();
        sb.append(genderCn(gender));
        if (locale != null && locale.length() > 0) sb.append(" · ").append(locale);
        String personality = firstPersonality(v);
        if (personality != null) sb.append(" · ").append(personality);
        return new Entry(shortName, nick, gender, locale, sb.toString());
    }

    private static String firstPersonality(Voice v) {
        try {
            VoiceTag tag = v.getVoiceTag();
            if (tag == null) return null;
            List<String> list = tag.getVoicePersonalities();
            if (list == null || list.isEmpty()) return null;
            return list.get(0);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 在列表里按 shortName 找。 */
    public static Entry find(List<Entry> list, String shortName) {
        if (list == null || shortName == null) return null;
        for (Entry e : list) {
            if (e != null && shortName.equals(e.shortName)) return e;
        }
        return null;
    }

    /** 在全部音色里找 Voice 对象。 */
    public static Voice findVoice(String shortName) {
        if (shortName == null) return null;
        for (Voice v : allVoices()) {
            if (v != null && shortName.equals(v.getShortName())) return v;
        }
        return null;
    }

    /** 语言筛选用：把 locale 变成 "中文 / English / 日本語 …" 的粗分类。 */
    public static String languageCn(String locale) {
        if (locale == null || locale.length() < 2) return "其他";
        String lang = locale.substring(0, 2).toLowerCase();
        if ("zh".equals(lang)) return "中文";
        if ("en".equals(lang)) return "英语";
        if ("ja".equals(lang)) return "日语";
        if ("ko".equals(lang)) return "韩语";
        if ("fr".equals(lang)) return "法语";
        if ("de".equals(lang)) return "德语";
        if ("es".equals(lang)) return "西班牙语";
        if ("ru".equals(lang)) return "俄语";
        if ("pt".equals(lang)) return "葡萄牙语";
        if ("it".equals(lang)) return "意大利语";
        if ("ar".equals(lang)) return "阿拉伯语";
        return locale;
    }
}