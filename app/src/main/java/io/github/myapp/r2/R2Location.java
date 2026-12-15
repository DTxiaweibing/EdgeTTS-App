package io.github.myapp.r2;

/**
 * 浏览器当前所在的位置。
 *
 * <p>三级结构：账号根（列桶）→ 桶（列桶内内容）→ 桶内目录（列该目录内容）。
 */
public final class R2Location {

    private final String bucket;
    private final String prefix;

    private R2Location(String bucket, String prefix) {
        this.bucket = bucket;
        this.prefix = prefix;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof R2Location)) {
            return false;
        }
        R2Location that = (R2Location) other;
        return bucket.equals(that.bucket) && prefix.equals(that.prefix);
    }

    @Override
    public int hashCode() {
        return 31 * bucket.hashCode() + prefix.hashCode();
    }

    /** 账号根：尚未进入任何桶。 */
    public static R2Location root() {
        return new R2Location("", "");
    }

    /**
     * 桶内根目录。
     *
     * @param bucket 桶名
     */
    public static R2Location bucketRoot(String bucket) {
        return new R2Location(bucket, "");
    }

    /**
     * 桶内某个目录。
     *
     * @param bucket 桶名
     * @param prefix 目录前缀，形如 {@code videos/}；传 {@code videos} 会被补成 {@code videos/}
     */
    public static R2Location folder(String bucket, String prefix) {
        String normalized = prefix == null ? "" : prefix.trim();
        if (!normalized.isEmpty() && !normalized.endsWith("/")) {
            normalized = normalized + "/";
        }
        return new R2Location(bucket, normalized);
    }

    /** 桶名，账号根时为空串。 */
    public String getBucket() {
        return bucket;
    }

    /** 目录前缀，桶根和账号根时为空串。 */
    public String getPrefix() {
        return prefix;
    }

    /** 是否在账号根（还没进桶）。 */
    public boolean isRoot() {
        return bucket.isEmpty();
    }

    /** 是否在桶内根目录（还没进子目录）。 */
    public boolean isBucketRoot() {
        return !bucket.isEmpty() && prefix.isEmpty();
    }

    /** 显示在标题栏上的名字。 */
    public String getDisplayName() {
        if (isRoot()) {
            return "全部存储";
        }
        if (isBucketRoot()) {
            return bucket;
        }
        String trimmed = prefix.endsWith("/")
                ? prefix.substring(0, prefix.length() - 1)
                : prefix;
        int lastSlash = trimmed.lastIndexOf('/');
        String name = lastSlash < 0 ? trimmed : trimmed.substring(lastSlash + 1);
        return name.isEmpty() ? bucket : name;
    }

    /**
     * 上级位置。
     *
     * @return 账号根、桶根或上一级目录；已在根时返回 {@code null}
     */
    public R2Location getParent() {
        if (isRoot()) {
            return null;
        }
        if (isBucketRoot()) {
            return root();
        }
        int lastSlash = prefix.lastIndexOf('/', prefix.length() - 2);
        return new R2Location(bucket, prefix.substring(0, lastSlash + 1));
    }

    /** 当前位置的完整路径标识，用于区分不同目录。 */
    public String getPathId() {
        return bucket + "/" + prefix;
    }
}
