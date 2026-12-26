package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * 带缓存的媒体元数据读取器：同一对象（key + size）只向远端读取一次，
 * 并发读取同一对象时合并为在途请求，并支持预取选中音频与主视频的元数据。
 */
public final class PrefetchingMediaSource implements MediaSource {

    static final int DEFAULT_THREADS = 6;

    private final MediaSource delegate;
    private final Map<String, FutureTask<MediaMeta>> cache = new ConcurrentHashMap<>();

    public PrefetchingMediaSource(MediaSource delegate) {
        this.delegate = delegate;
    }

    @Override
    public MediaMeta readMp3(String key, long sizeBytes) {
        return readCached(cacheKey("mp3", key, sizeBytes), key, sizeBytes, true);
    }

    @Override
    public MediaMeta readMp4(String key, long sizeBytes) {
        return readCached(cacheKey("mp4", key, sizeBytes), key, sizeBytes, false);
    }

    /** 并发预取选中且存在于桶里的 MP3，以及可选的 MP4 主视频。 */
    public void prefetch(Collection<String> mp3Keys, Map<String, R2Item> mp3ByKey,
            String mp4Key, Map<String, R2Item> mp4ByKey) throws Exception {
        List<ParallelTasks.Task<Void>> tasks = new ArrayList<>();
        addMp3Tasks(tasks, mp3Keys, mp3ByKey);
        addMp4Task(tasks, mp4Key, mp4ByKey);
        ParallelTasks.runAll(tasks, DEFAULT_THREADS);
    }

    private void addMp3Tasks(List<ParallelTasks.Task<Void>> tasks, Collection<String> keys,
            Map<String, R2Item> filesByKey) {
        if (keys == null || filesByKey == null) return;
        for (final String key : keys) {
            final R2Item item = key == null ? null : filesByKey.get(key);
            if (item == null) continue;
            final long size = item.getSizeBytes();
            if (cache.containsKey(cacheKey("mp3", key, size))) continue;
            tasks.add(new ParallelTasks.Task<Void>() {
                @Override
                public Void call() {
                    readMp3(key, size);
                    return null;
                }
            });
        }
    }

    private void addMp4Task(List<ParallelTasks.Task<Void>> tasks, final String key,
            Map<String, R2Item> filesByKey) {
        if (key == null || key.isEmpty() || filesByKey == null) return;
        final R2Item item = filesByKey.get(key);
        if (item == null) return;
        final long size = item.getSizeBytes();
        if (cache.containsKey(cacheKey("mp4", key, size))) return;
        tasks.add(new ParallelTasks.Task<Void>() {
            @Override
            public Void call() {
                readMp4(key, size);
                return null;
            }
        });
    }

    private MediaMeta readCached(final String cacheKey, final String key, final long sizeBytes,
            final boolean mp3) {
        FutureTask<MediaMeta> task = cache.get(cacheKey);
        if (task == null) {
            FutureTask<MediaMeta> created = new FutureTask<>(new Callable<MediaMeta>() {
                @Override
                public MediaMeta call() {
                    return mp3 ? delegate.readMp3(key, sizeBytes)
                            : delegate.readMp4(key, sizeBytes);
                }
            });
            FutureTask<MediaMeta> existing = cache.putIfAbsent(cacheKey, created);
            if (existing == null) {
                created.run();
                task = created;
            } else {
                task = existing;
            }
        }
        return await(cacheKey, task);
    }

    private MediaMeta await(String cacheKey, FutureTask<MediaMeta> task) {
        try {
            MediaMeta meta = task.get();
            if (meta == null) cache.remove(cacheKey, task);
            return meta;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("媒体元数据读取被中断", e);
        } catch (ExecutionException e) {
            cache.remove(cacheKey, task);
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException(cause);
        }
    }

    private static String cacheKey(String kind, String key, long sizeBytes) {
        return kind + "|" + key + "|" + sizeBytes;
    }
}
