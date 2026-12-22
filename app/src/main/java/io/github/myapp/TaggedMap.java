package io.github.myapp;

import java.io.File;

/**
 * 从 mp3 内嵌标签里取映射表 —— 给加载音频时做「三级兜底」用。
 *
 * 查找顺序（{@link #resolve}）：
 *   1. mp3 内嵌的 PRIV 帧（新方案，单文件自包含，首选）
 *   2. 同名 .ttsmap 伴生文件（老文件兼容）
 *   3. null（都没有，交给调用方去查云端）
 *
 * 为什么不直接改 loadWordMap()：
 *   它读的是 .ttsmap 文件路径，而内嵌标签的内容是字符串，
 *   两者格式完全一致（都是同一种纯文本），所以这里取出来之后
 *   仍然可以走原来的解析逻辑，改动面最小。
 */
public final class TaggedMap {

    private TaggedMap() {}

    /** 解析结果。 */
    public static class Resolved {
        /** 映射表纯文本；null 表示两个来源都没有。 */
        public String mapText;
        /** 来源描述，用于日志。 */
        public String source;
        /** mp3 标签占用的字节数（没标签为 0）。 */
        public int tagLength;

        public boolean found() {
            return mapText != null && mapText.trim().length() > 0;
        }
    }

    /**
     * 按优先级取映射表：内嵌标签 → .ttsmap 伴生文件。
     *
     * @param mp3Path mp3 绝对路径
     * @return 解析结果（不会返回 null）
     */
    public static Resolved resolve(String mp3Path) {
        Resolved r = new Resolved();
        if (mp3Path == null) return r;

        File mp3 = new File(mp3Path);
        if (mp3.exists() && mp3.length() > 0) {
            try {
                Mp3Tag.Tags tags = Mp3Tag.read(mp3);
                r.tagLength = tags.tagLength;
                if (tags.mapData != null && tags.mapData.trim().length() > 0) {
                    r.mapText = tags.mapData;
                    r.source = "内嵌标签";
                    return r;
                }
            } catch (Throwable ignored) {}
        }

        // 退回伴生文件：优先隐藏式（.三体.ttsmap），其次旧格式（三体.mp3.ttsmap）
        File side = findSidecar(mp3Path);
        if (side != null && side.exists() && side.length() > 0) {
            try {
                String text = MapCloud.readFile(side);
                if (text != null && text.trim().length() > 0) {
                    r.mapText = text;
                    r.source = "伴生文件";
                    return r;
                }
            } catch (Throwable ignored) {}
        }

        r.source = "无";
        return r;
    }

    /**
     * 把内嵌标签里的映射表另存成 .ttsmap 伴生文件。
     *
     * 用途：老代码路径仍然按文件读映射表（比如保存时的处理），
     * 从音频库加载一个「只有内嵌标签、没有 .ttsmap」的 mp3 时，
     * 把它补出来就能让老逻辑正常工作，不用改一大片。
     *
     * @return 是否写成功（已存在则不覆盖）
     */
    public static boolean materializeSidecar(String mp3Path) {
        if (mp3Path == null) return false;
        File side = hiddenSidecarPath(mp3Path);
        if (side == null) return false;
        // 已有任意一种格式的伴生文件就不重复写
        File existing = findSidecar(mp3Path);
        if (existing != null && existing.exists() && existing.length() > 0) return true;

        File mp3 = new File(mp3Path);
        if (!mp3.exists() || mp3.length() == 0) return false;
        try {
            Mp3Tag.Tags tags = Mp3Tag.read(mp3);
            if (tags.mapData == null || tags.mapData.trim().isEmpty()) return false;
            return MapCloud.writeFile(side, tags.mapData);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 删除 mp3 旁边的 .ttsmap 伴生文件（隐藏式 + 旧格式）。
     * 复用同一个缓存文件名时用它清掉上一份音频残留的映射表。
     */
    public static void deleteSidecars(String mp3Path) {
        if (mp3Path == null) return;
        try {
            File hidden = hiddenSidecarPath(mp3Path);
            if (hidden != null && hidden.exists()) hidden.delete();
        } catch (Throwable ignored) {}
        try {
            File legacy = new File(mp3Path + ".ttsmap");
            if (legacy.exists()) legacy.delete();
        } catch (Throwable ignored) {}
    }

    /** mp3 里是否已经嵌了映射表。 */
    public static boolean hasEmbeddedMap(String mp3Path) {
        if (mp3Path == null) return false;
        File mp3 = new File(mp3Path);
        if (!mp3.exists() || mp3.length() == 0) return false;
        try {
            Mp3Tag.Tags tags = Mp3Tag.read(mp3);
            return tags.mapData != null && tags.mapData.trim().length() > 0;
        } catch (Throwable t) {
            return false;
        }
    }
    // ======================= 伴生文件路径 =======================

    /**
     * 隐藏式映射表路径：三体.mp3 → 同目录/.三体.ttsmap
     * 以点开头，文件管理器默认不显示，目录更干净。
     */
    private static File hiddenSidecarPath(String mp3Path) {
        if (mp3Path == null) return null;
        File mp3 = new File(mp3Path);
        String name = mp3.getName();
        int dot = name.toLowerCase(java.util.Locale.US).lastIndexOf(".mp3");
        if (dot > 0) name = name.substring(0, dot);
        File parent = mp3.getParentFile();
        String hidden = "." + name + ".ttsmap";
        return parent == null ? new File(hidden) : new File(parent, hidden);
    }

    /**
     * 找到实际存在的伴生文件：先找隐藏式，再找旧格式。
     * 都没有时返回隐藏式路径（供新建用）。
     */
    private static File findSidecar(String mp3Path) {
        File hidden = hiddenSidecarPath(mp3Path);
        if (hidden != null && hidden.exists() && hidden.length() > 0) return hidden;
        File legacy = new File(mp3Path + ".ttsmap");
        if (legacy.exists() && legacy.length() > 0) return legacy;
        return hidden;
    }
}
