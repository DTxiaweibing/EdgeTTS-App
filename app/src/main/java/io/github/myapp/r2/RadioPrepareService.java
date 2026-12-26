package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 生成预览与上传准备共用的远端、桶与媒体读取装配，长期缓存媒体元数据。 */
final class RadioPrepareService {

    interface StatusCallback {
        void show(String message);
    }

    private final String ownerRepo;
    private final String listPath;
    private final String branch;
    private final Map<String, PrefetchingMediaSource> mediaByBucket = new HashMap<>();
    private R2Credentials lastCredentials;

    RadioPrepareService(String ownerRepo, String listPath, String branch) {
        this.ownerRepo = ownerRepo;
        this.listPath = listPath;
        this.branch = branch;
    }

    /** 扫描完成后在后台预读整桶 MP3 元数据，供生成预览与上传准备直接复用。 */
    void prefetchAsync(final String bucket, List<R2Item> mp3Items, final R2Credentials creds,
            final StatusCallback callback) {
        if (mp3Items == null || mp3Items.isEmpty()) return;
        final List<R2Item> items = new ArrayList<>(mp3Items);
        callback.show("扫描完成，正在后台预读 " + items.size() + " 首时长...");
        BackgroundExecutor.run(
                () -> {
                    prefetchMp3(bucket, items, creds);
                    return Boolean.TRUE;
                },
                ignored -> callback.show("扫描完成 bucket=" + bucket + "，mp3=" + items.size()
                        + "，时长已预读"),
                e -> callback.show("扫描完成，时长预读失败: " + errorMessage(e)));
    }

    void prefetchMp3(String bucket, List<R2Item> items, R2Credentials creds) throws Exception {
        Map<String, R2Item> byKey = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>();
        for (R2Item item : items) {
            if (item == null || item.getKey() == null || byKey.containsKey(item.getKey())) continue;
            byKey.put(item.getKey(), item);
            keys.add(item.getKey());
        }
        mediaFor(bucket, creds).prefetch(keys, byKey, null, Collections.<String, R2Item>emptyMap());
    }

    private static String errorMessage(Exception error) {
        return error == null || error.getMessage() == null ? "未知错误" : error.getMessage();
    }

    RadioUploadPreparer.Result prepare(RadioUploadPreparer.Request request, String bucket,
            String token, String forceFile, R2Credentials creds) throws Exception {
        RadioUploadPreparer.RemoteSource remote = () -> new GitHubJsonClient(
                new JdkHttpTransport(), ownerRepo).load(listPath, branch, token, nowSec());
        RadioUploadPreparer.BucketSource bucketSource = () -> RadioBucketScanner.listMedia(
                new R2Client(creds), bucket);
        MediaSource media = mediaFor(bucket, creds);
        return RadioUploadPreparer.prepare(remote, bucketSource, request, media, nowSec(), forceFile);
    }

    private synchronized PrefetchingMediaSource mediaFor(String bucket, final R2Credentials creds) {
        if (creds != lastCredentials) {
            mediaByBucket.clear();
            lastCredentials = creds;
        }
        PrefetchingMediaSource cached = mediaByBucket.get(bucket);
        if (cached != null) return cached;
        final R2RangeReader range = new R2RangeReader(creds);
        PrefetchingMediaSource created = new PrefetchingMediaSource(
                new R2MediaMetaReader((key, start, end) -> range.read(bucket, key, start, end)));
        mediaByBucket.put(bucket, created);
        return created;
    }

    private static long nowSec() {
        return System.currentTimeMillis() / 1000L;
    }
}
