package io.github.myapp;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 音频元信息（歌名 / 艺术家 / 专辑等）—— 会写进 mp3 的 ID3 文本帧。
 *
 * 为什么需要：
 *   导出的音频在系统播放器、华为音乐、AIMP 里都显示成一串文件名，
 *   艺术家 / 专辑是空的，看着不像正经音乐。把这些信息写进标准文本帧，
 *   各播放器就能正常显示了。
 *
 * 对应关系（全部是 ID3v2.3 标准帧，播放器都认）：
 *   TIT2 → 标题
 *   TPE1 → 艺术家
 *   TALB → 专辑
 *   TPE2 → 专辑艺术家
 *   TCOP → 版权方
 *   TCON → 流派
 *   TYER → 年份
 *
 * 存放位置：SharedPreferences。改一个字就存一次，导出时自动带上，
 * 不需要用户额外点保存。
 *
 * 编码说明：
 *   文本帧用 UTF-16 带 BOM（编码标识 1）。这是 ID3v2.3 规范里
 *   唯一能正确表示中文的写法，兼容性最好；用 UTF-8（标识 3）
 *   虽然多数播放器也认，但那是 v2.4 才正式定义的。
 */
public final class AudioMeta {

    private AudioMeta() {}

    private static final String PREFS = "audio_meta";

    private static final String K_TITLE = "title";
    private static final String K_TITLE_FROM_IMPORT = "title_from_import";
    private static final String K_ARTIST = "artist";
    private static final String K_ALBUM = "album";
    private static final String K_ALBUM_ARTIST = "album_artist";
    private static final String K_COPYRIGHT = "copyright";
    private static final String K_GENRE = "genre";
    private static final String K_YEAR = "year";
    private static final String K_WRITE_SYLT = "write_sylt";
    private static final String K_WRITE_PRIV = "write_priv";

    /** 专辑默认值：跟导出目录同名，看起来整齐。 */
    public static final String DEFAULT_ALBUM = "EdgeTTS";

    /** 字段值；空字符串表示不写该帧。 */
    public String title = "";
    /**
     * 标题是否是「跟随导入文档自动带出」的。
     * true 时，一旦文本不再对应任何导入文档，面板就会把标题清回空，留给手动填。
     * false（默认）表示标题是用户手动填的或从未设置，不受文档身份影响。
     */
    public boolean titleFromImport = false;
    public String artist = "";
    public String album = DEFAULT_ALBUM;
    public String albumArtist = "";
    public String copyright = "";
    public String genre = "";
    public String year = "";

    /**
     * 导出时是否写入 SYLT 标准同步歌词帧。
     *
     * 为什么给开关：SYLT 是给「华为音乐 / 系统播放器 / 车机」这类
     * 只认标准帧的播放器用的，写进去能直接显示滚动歌词；
     * 但也有人只想要一个干干净净的音频、不带任何歌词数据，所以允许关掉。
     */
    public boolean writeSylt = true;

    /**
     * 导出时是否写入 PRIV 私有歌词帧（本 App 的分词映射表）。
     *
     * 关掉的代价要说清楚：PRIV 是「单文件自包含」的基础，
     * 关掉后这个 mp3 发给别人，本 App 只能靠同名 .ttsmap 或云端查回原文。
     */
    public boolean writePriv = true;

    // ======================= 读取 / 保存 =======================

    /** 从本地配置读出当前元信息（带默认值）。 */
    public static AudioMeta load(Context ctx) {
        AudioMeta m = new AudioMeta();
        if (ctx == null) return m;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            m.title = sp.getString(K_TITLE, "");
            m.titleFromImport = sp.getBoolean(K_TITLE_FROM_IMPORT, false);
            m.artist = sp.getString(K_ARTIST, "");
            m.album = sp.getString(K_ALBUM, DEFAULT_ALBUM);
            m.albumArtist = sp.getString(K_ALBUM_ARTIST, "");
            m.copyright = sp.getString(K_COPYRIGHT, "");
            m.genre = sp.getString(K_GENRE, "");
            m.year = sp.getString(K_YEAR, "");
            // 默认 true：老版本没有这两个键，行为要和以前一致（照写不误）
            m.writeSylt = sp.getBoolean(K_WRITE_SYLT, true);
            m.writePriv = sp.getBoolean(K_WRITE_PRIV, true);
        } catch (Throwable ignored) {}
        return m;
    }

    /** 立刻写盘（用 apply，不阻塞界面）。 */
    public void save(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit()
                .putString(K_TITLE, nz(title))
                .putBoolean(K_TITLE_FROM_IMPORT, titleFromImport)
                .putString(K_ARTIST, nz(artist))
                .putString(K_ALBUM, nz(album))
                .putString(K_ALBUM_ARTIST, nz(albumArtist))
                .putString(K_COPYRIGHT, nz(copyright))
                .putString(K_GENRE, nz(genre))
                .putString(K_YEAR, nz(year))
                .putBoolean(K_WRITE_SYLT, writeSylt)
                .putBoolean(K_WRITE_PRIV, writePriv)
                .apply();
        } catch (Throwable ignored) {}
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    // ======================= 给 mp3 写入用 =======================

    /**
     * 这一组信息里有没有实际要写的字段。
     * 全空时就不往 mp3 里塞任何文本帧，避免无意义地撑大文件。
     */
    public boolean hasAny() {
        return !isBlank(title) || !isBlank(artist) || !isBlank(album)
            || !isBlank(albumArtist) || !isBlank(copyright) || !isBlank(genre) || !isBlank(year);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /**
     * 把字段收集成「帧 ID + 文本」的列表，交给 Mp3Tag 写。
     * 顺序固定，方便排查；空字段直接跳过。
     *
     * @param durationMs 整首音频的时长（毫秒）；>0 时额外写一帧 TLEN（ID3 标准时长帧），
     *                   外部播放器/文件管理器读标签就能知道时长，不必解码整个文件
     */
    public java.util.List<String[]> toFrames(long durationMs) {
        java.util.List<String[]> out = new java.util.ArrayList<String[]>();
        add(out, "TIT2", title);
        add(out, "TPE1", artist);
        add(out, "TALB", album);
        add(out, "TPE2", albumArtist);
        add(out, "TCOP", copyright);
        add(out, "TCON", genre);
        add(out, "TYER", year);
        // TLEN：ID3v2.3 标准帧，内容为时长毫秒数（十进制文本）。
        // 用 ASCII 写（不是中文），避免外部工具解析数字时遇到编码问题。
        if (durationMs > 0) {
            out.add(new String[]{"TLEN", String.valueOf(durationMs)});
        }
        return out;
    }

    private static void add(java.util.List<String[]> out, String id, String value) {
        if (isBlank(value)) return;
        out.add(new String[]{id, value.trim()});
    }

    /**
     * 用 mp3 标签填充面板用的全部信息（加载音频时调用）。
     *
     * 恢复的内容：
     *   · 艺术家 / 专辑 / 专辑艺术家 / 版权方 / 流派 / 年份（有值才覆盖）
     *   · 标题（有值才覆盖，并复位 titleFromImport）
     *   · 写入SYLT / 写入PRIV 两个开关 —— 按文件里实际有没有这两帧来定，
     *     等于把「这份音频当初是怎么导出的」原样呈现出来
     *
     * 不动 BGM 和 BGM 音量：那是下次导出的偏好，跟具体某份音频无关。
     *
     * 只覆盖「标签里确实有值」的字段，没有的保持原样，不会清空用户刚填的内容。
     *
     * @param tags 从 mp3 读出的标签；null 直接返回 false
     * @return 是否填充了任何字段
     */
    public boolean fillFromTags(Mp3Tag.Tags tags) {
        return fillFromTags(tags, false);
    }

    /**
     * 同上，但可以指定是否「完全按文件来」。
     *
     * <p>导入 MP3 重新加工时必须用 replaceAll=true：面板代表的就是这份文件，
     * 文件里没有的字段要清空，否则上一份音频残留的艺术家/专辑会被写进新文件。
     *
     * @param tags       从 mp3 读出的标签；null 直接返回 false
     * @param replaceAll true = 文件缺失的字段也清空；false = 只覆盖有值的字段
     * @return 是否填充/清点了任何内容
     */
    public boolean fillFromTags(Mp3Tag.Tags tags, boolean replaceAll) {
        if (tags == null) {
            if (!replaceAll) return false;
            title = ""; titleFromImport = false; artist = ""; album = "";
            albumArtist = ""; copyright = ""; genre = ""; year = "";
            writeSylt = true; writePriv = true;
            return true;
        }
        boolean any = false;
        String v;
        v = tags.text("TIT2");
        if (v.length() > 0) { title = v; titleFromImport = false; any = true; }
        else if (replaceAll) { title = ""; titleFromImport = false; }
        v = tags.text("TPE1");
        if (v.length() > 0) { artist = v; any = true; } else if (replaceAll) artist = "";
        v = tags.text("TALB");
        if (v.length() > 0) { album = v; any = true; } else if (replaceAll) album = "";
        v = tags.text("TPE2");
        if (v.length() > 0) { albumArtist = v; any = true; } else if (replaceAll) albumArtist = "";
        v = tags.text("TCOP");
        if (v.length() > 0) { copyright = v; any = true; } else if (replaceAll) copyright = "";
        v = tags.text("TCON");
        if (v.length() > 0) { genre = v; any = true; } else if (replaceAll) genre = "";
        // 年份：新版工具（ID3v2.4）多写 TDRC，老文件用 TYER，两个都认
        v = tags.text("TYER");
        if (v.length() == 0) v = tags.text("TDRC");
        if (v.length() > 0) { year = v; any = true; } else if (replaceAll) year = "";
        // 导入现成 MP3 时默认都写：有文本框内容就写歌词，
        // 不能被「原文件恰好没有这两帧」默认成否，否则用户填了歌词也写不进去。
        // 用户仍可在面板里手动关掉。
        if (replaceAll) {
            writeSylt = true;
            writePriv = true;
        } else {
            // 恢复旧音频时按文件实际内容还原：有 SYLT 帧就是「是」，没有就是「否」。
            writeSylt = tags.hasSylt;
            writePriv = tags.hasPriv;
        }
        return any || replaceAll;
    }

    /**
     * 从 mp3 读歌曲信息并落盘（后台线程读文件，回主线程写配置）。
     *
     * 恢复面板里除了 BGM / BGM 音量之外的全部内容：
     * 标题、艺术家、专辑、专辑艺术家、版权方、流派、年份，
     * 以及「写入SYLT / 写入PRIV」两个开关（按文件里有没有这两帧来定）。
     *
     * 读不到标签或标签为空就什么都不做，不会把面板清空。
     *
     * @param ctx      上下文，用来读写配置
     * @param mp3Path  音频路径
     * @param onDone   完成后在主线程回调（可为 null），用于打日志
     */
    public static void loadFromAudioAsync(final Context ctx, final String mp3Path,
                                          final Runnable onDone) {
        if (ctx == null || mp3Path == null) return;
        final Context app = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                Mp3Tag.Tags tags = null;
                try {
                    java.io.File f = new java.io.File(mp3Path);
                    if (f.exists() && f.length() > 0) tags = Mp3Tag.read(f);
                } catch (Throwable ignored) {}
                if (tags == null) return;
                final Mp3Tag.Tags got = tags;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        AudioMeta m = load(app);
                        if (!m.fillFromTags(got)) return;
                        m.save(app);
                        if (onDone != null) onDone.run();
                    }
                });
            }
        }, "tts-meta-read").start();
    }
}
