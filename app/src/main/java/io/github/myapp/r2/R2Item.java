package io.github.myapp.r2;

/**
 * 桶内的一个目录项：存储桶、文件夹或文件。
 */
public final class R2Item {

    /** 目录项种类。 */
    public enum Kind {
        /** 存储桶，在账号根显示为一块硬盘。 */
        DISK,
        /** 文件夹。 */
        FOLDER,
        /** 普通文件。 */
        FILE
    }

    private final String name;
    private final String key;
    private final Kind kind;
    private final long sizeBytes;
    private final String lastModified;

    public R2Item(String name, String key, Kind kind, long sizeBytes, String lastModified) {
        this.name = name;
        this.key = key;
        this.kind = kind;
        this.sizeBytes = sizeBytes;
        this.lastModified = lastModified;
    }

    public String getName() {
        return name;
    }

    /** 完整对象键（相对桶根），用于导航与上传路径。 */
    public String getKey() {
        return key;
    }

    public Kind getKind() {
        return kind;
    }

    public boolean isFolder() {
        return kind == Kind.FOLDER;
    }

    /** 是否是存储桶（可点击进入）。 */
    public boolean isDisk() {
        return kind == Kind.DISK;
    }

    /** 是否可以进入（磁盘或文件夹）。 */
    public boolean isEnterable() {
        return kind == Kind.DISK || kind == Kind.FOLDER;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    /** 最后修改时间（原始字符串），可能为空。 */
    public String getLastModified() {
        return lastModified;
    }
}
