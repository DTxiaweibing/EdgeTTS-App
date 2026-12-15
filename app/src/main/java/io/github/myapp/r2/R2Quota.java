package io.github.myapp.r2;

/**
 * 桶容量统计与上传前检查：整个账号下所有桶的对象合计不得超过 9 GB。
 *
 * <p>统计按「递归列举全部对象」累加，而不是只看当前目录 ——
 * 否则在不同目录分别上传一堆文件，每个目录看起来都不大，合起来就超了。
 * 跨桶一起算同理：同一个 R2 账号的免费额度是按账号算的，不是按桶算的。
 */
public final class R2Quota {

    /** 账号容量上限：9 GiB。 */
    public static final long LIMIT_BYTES = 9L * 1024 * 1024 * 1024;

    /** 上限的显示文本。 */
    public static final String LIMIT_LABEL = "9 GB";

    private R2Quota() {
    }

    /** 一次统计的结果：总占用 + 目标对象已有大小（覆盖上传时用来算净增量）。 */
    public static final class Usage {
        /** 账号下所有桶所有对象的总字节数。 */
        public final long totalBytes;
        /** 目标 key 已存在时的大小；不存在为 0。 */
        public final long existingBytes;

        Usage(long totalBytes, long existingBytes) {
            this.totalBytes = totalBytes;
            this.existingBytes = existingBytes;
        }
    }

    /**
     * 只统计单个桶的总占用（递归列举全部对象）。
     *
     * @param client    存储客户端
     * @param bucket    桶名
     * @param objectKey 要找已有大小的对象键；为空表示不关心
     * @return 统计结果
     */
    public static Usage scanBucket(R2Client client, String bucket, String objectKey) {
        long total = 0L;
        long existing = 0L;
        String token = "";
        String key = objectKey == null ? "" : objectKey;
        while (true) {
            // 不按层级折叠：只有递归列举才能拿到子目录里的全部对象
            R2Listing listing = client.listObjects(bucket, "", token, false);
            for (R2Item item : listing.getItems()) {
                if (item.isFolder()) {
                    continue;
                }
                total += item.getSizeBytes();
                if (!key.isEmpty() && key.equals(item.getKey())) {
                    existing = item.getSizeBytes();
                }
            }
            if (!listing.hasMore()) {
                return new Usage(total, existing);
            }
            token = listing.getNextContinuationToken();
        }
    }

    /**
     * 统计账号下所有桶的总占用；同时找出「目标桶 + 对象键」对应的已有大小。
     *
     * @param client    存储客户端
     * @param bucket    即将上传到的桶
     * @param objectKey 即将上传的对象键
     * @return 统计结果
     */
    public static Usage scanAccount(R2Client client, String bucket, String objectKey) {
        long total = 0L;
        long existing = 0L;
        String targetBucket = bucket == null ? "" : bucket;
        String targetKey = objectKey == null ? "" : objectKey;
        java.util.List<R2Item> buckets = client.listBuckets();
        for (R2Item bucketItem : buckets) {
            String name = bucketItem.getName();
            boolean isTarget = name.equals(targetBucket);
            Usage one = scanBucket(client, name, isTarget ? targetKey : "");
            total += one.totalBytes;
            if (isTarget) {
                existing = one.existingBytes;
            }
        }
        return new Usage(total, existing);
    }

    /**
     * 纯计算：已用总量扣除将被覆盖的同名对象后，再加上本次文件是否超上限。
     *
     * @param totalBytes    当前总占用
     * @param existingBytes 同名旧对象大小（覆盖上传时会被替换掉）
     * @param newBytes      本次要上传的大小
     * @return true 表示会超过上限
     */
    public static boolean wouldExceed(long totalBytes, long existingBytes, long newBytes) {
        long projected = totalBytes - Math.max(0L, existingBytes) + Math.max(0L, newBytes);
        return projected > LIMIT_BYTES;
    }

    /**
     * 上传前检查容量：账号下总占用（扣除同名旧对象）加本次文件不得超过上限。
     *
     * @throws R2Exception 超过上限时抛出，消息直接面向用户
     */
    public static Usage requireRoomFor(R2Client client, String bucket, String objectKey,
                                       long newBytes) {
        Usage usage = scanAccount(client, bucket, objectKey);
        if (wouldExceed(usage.totalBytes, usage.existingBytes, newBytes)) {
            throw new R2Exception("存储空间不足：已用 " + R2Format.size(usage.totalBytes)
                    + "，本次上传 " + R2Format.size(newBytes)
                    + "，合计超过上限 " + LIMIT_LABEL + "，已取消上传");
        }
        return usage;
    }
}
