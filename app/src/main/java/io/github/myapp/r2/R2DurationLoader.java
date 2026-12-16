package io.github.myapp.r2;

import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MP3 时长加载器：从桶里对象的 ID3 标签读取 TLEN 帧，结果缓存在内存里。
 *
 * <p>同目录里同一个对象可能被反复渲染（进出目录、刷新），缓存避免重复下载前缀。
 * 读取失败也缓存成 -1（没有 TLEN），不在每次渲染时反复请求。
 */
public final class R2DurationLoader {

    /** 时长加载回调，主线程执行。 */
    public interface Callback {
        /**
         * 时长加载完成。
         *
         * @param durationMs 毫秒；没有 TLEN 或失败时为 -1
         */
        void onDuration(long durationMs);
    }

    private final R2Client client;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Object lock = new Object();
    private final Map<String, Long> cache = new HashMap<>();
    private final java.util.Set<String> inFlight = new java.util.HashSet<>();

    public R2DurationLoader(R2Client client) {
        this.client = client;
    }

    /**
     * 是否是可读时长的 MP3 文件。
     *
     * @param fileName 文件名
     * @return 以 .mp3 结尾（忽略大小写）时为 true
     */
    public static boolean isMp3(String fileName) {
        return R2CoverLoader.isMp3(fileName);
    }

    /** 从缓存取时长；没加载过返回 null。 */
    public Long getCached(String bucket, String objectKey) {
        synchronized (lock) {
            return cache.get(bucket + "|" + objectKey);
        }
    }

    /**
     * 异步加载时长（带缓存）。
     *
     * @param bucket    桶名
     * @param objectKey 对象键
     * @param callback  回调，主线程执行；失败时为 -1
     */
    public void load(final String bucket, final String objectKey, final Callback callback) {
        final String cacheKey = bucket + "|" + objectKey;
        Long cached;
        synchronized (lock) {
            cached = cache.get(cacheKey);
        }
        if (cached != null) {
            callback.onDuration(cached);
            return;
        }
        synchronized (lock) {
            if (inFlight.contains(cacheKey)) {
                // 已有一个请求在路上：稍后再查缓存，避免重复请求
                callback.onDuration(-1);
                return;
            }
            inFlight.add(cacheKey);
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                long duration = -1;
                try {
                    duration = client.fetchId3Duration(bucket, objectKey);
                } catch (RuntimeException e) {
                    duration = -1;   // 单条失败不影响列表
                }
                final long result = duration;
                synchronized (lock) {
                    cache.put(cacheKey, result);
                    inFlight.remove(cacheKey);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onDuration(result);
                    }
                });
            }
        });
    }
}
