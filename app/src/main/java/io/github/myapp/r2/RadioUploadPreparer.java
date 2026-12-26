package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class RadioUploadPreparer {

    public interface RemoteSource {
        RemoteConfigState loadLatest() throws Exception;
    }

    public interface BucketSource {
        List<R2Item> listAll() throws Exception;
    }

    public static final class Request {
        private final RadioConfig baseConfig;
        private final boolean autoMainEnd;
        private final Set<String> selectedKeys;

        public Request(RadioConfig baseConfig, boolean autoMainEnd, Set<String> selectedKeys) {
            this.baseConfig = baseConfig;
            this.autoMainEnd = autoMainEnd;
            this.selectedKeys = selectedKeys == null
                    ? Collections.<String>emptySet()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(selectedKeys));
        }

        public RadioConfig getBaseConfig() { return baseConfig; }
        public boolean isAutoMainEnd() { return autoMainEnd; }
        public Set<String> getSelectedKeys() { return selectedKeys; }
    }

    public static final class Result {
        private final RemoteConfigState remote;
        private final RadioPlaylistSnapshot.Result snapshot;
        private final RadioConfig config;
        private final RadioJsonGenerator.Result generated;

        private Result(RemoteConfigState remote, RadioPlaylistSnapshot.Result snapshot,
                RadioConfig config, RadioJsonGenerator.Result generated) {
            this.remote = remote;
            this.snapshot = snapshot;
            this.config = config;
            this.generated = generated;
        }

        public RemoteConfigState getRemote() { return remote; }
        public RadioPlaylistSnapshot.Result getSnapshot() { return snapshot; }
        public RadioConfig getConfig() { return config; }
        public RadioJsonGenerator.Result getGenerated() { return generated; }
    }

    private RadioUploadPreparer() {
    }

    public static Result prepare(RemoteSource remoteSource, BucketSource bucketSource,
            Request request, MediaSource media, long uploadNowSec,
            String forceConfirmedFile) throws Exception {
        Sources sources = loadSources(remoteSource, bucketSource);
        Map<String, R2Item> mp3ByKey = new LinkedHashMap<>();
        Map<String, R2Item> mp4ByKey = new LinkedHashMap<>();
        classify(sources.items, mp3ByKey, mp4ByKey);
        RadioConfig base = request.getBaseConfig();
        PrefetchingMediaSource prefetch = media instanceof PrefetchingMediaSource
                ? (PrefetchingMediaSource) media : new PrefetchingMediaSource(media);
        String mp4Key = request.isAutoMainEnd() ? base.getMainVideoKey() : null;
        prefetch.prefetch(request.getSelectedKeys(), mp3ByKey, mp4Key, mp4ByKey);
        RadioPlaylistSnapshot.Result snapshot = RadioPlaylistSnapshot.build(
                request.getSelectedKeys(), mp3ByKey, prefetch);
        if (!snapshot.getMissingSelectedKeys().isEmpty()) {
            throw new IllegalStateException("R2 文件已不存在，请重新扫描: "
                    + snapshot.getMissingSelectedKeys());
        }
        long mainEndSec = resolveMainEnd(request.isAutoMainEnd(), base, mp4ByKey, prefetch);
        RadioConfig config = buildConfig(base, snapshot.getPlaylist(), mainEndSec);
        RadioJsonGenerator.Result generated = RadioJsonGenerator.build(
                config, sources.remote, uploadNowSec, forceConfirmedFile);
        return new Result(sources.remote, snapshot, config, generated);
    }

    private static Sources loadSources(RemoteSource remoteSource, BucketSource bucketSource)
            throws Exception {
        List<ParallelTasks.Task<Object>> tasks = new ArrayList<>();
        tasks.add(new ParallelTasks.Task<Object>() {
            @Override
            public Object call() throws Exception {
                return remoteSource.loadLatest();
            }
        });
        tasks.add(new ParallelTasks.Task<Object>() {
            @Override
            public Object call() throws Exception {
                return bucketSource.listAll();
            }
        });
        List<Object> loaded = ParallelTasks.runAll(tasks, 2);
        return new Sources((RemoteConfigState) loaded.get(0), castItems(loaded.get(1)));
    }

    @SuppressWarnings("unchecked")
    private static List<R2Item> castItems(Object value) {
        return (List<R2Item>) value;
    }

    private static final class Sources {
        final RemoteConfigState remote;
        final List<R2Item> items;

        Sources(RemoteConfigState remote, List<R2Item> items) {
            this.remote = remote;
            this.items = items;
        }
    }

    private static void classify(List<R2Item> items, Map<String, R2Item> mp3ByKey,
            Map<String, R2Item> mp4ByKey) {
        if (items == null) return;
        for (R2Item item : items) {
            if (item == null || item.getKey() == null) continue;
            String key = item.getKey();
            String lower = key.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".mp4")) {
                mp4ByKey.put(key, item);
            } else if (lower.endsWith(".mp3") || !hasExtension(lower)) {
                mp3ByKey.put(key, item);
            }
        }
    }

    private static boolean hasExtension(String lowerKey) {
        int slash = lowerKey.lastIndexOf('/');
        return lowerKey.lastIndexOf('.') > slash;
    }

    private static long resolveMainEnd(boolean autoMainEnd, RadioConfig base,
            Map<String, R2Item> mp4ByKey, MediaSource media) {
        if (!autoMainEnd) return base.getMainEndSec();
        String mainVideo = base.getMainVideoKey();
        R2Item item = mainVideo.isEmpty() ? null : mp4ByKey.get(mainVideo);
        if (item == null) {
            throw new IllegalArgumentException("请选择主视频以自动获取时长");
        }
        MediaMeta meta = media.readMp4(mainVideo, item.getSizeBytes());
        long durationSec = meta == null ? 0L : meta.getDurationMs() / 1000L;
        if (durationSec <= 0L) {
            throw new IllegalArgumentException("无法读取主视频时长: " + mainVideo);
        }
        return base.getMainStartSec() + durationSec;
    }

    private static RadioConfig buildConfig(RadioConfig base, List<PlaylistItem> playlist,
            long mainEndSec) {
        return new RadioConfig(base.getPublicDomain(), base.getMarqueeText(),
                base.getMarqueeStartSec(), base.getIntervalMin(), base.getIntervalMax(),
                base.getSessionId(), base.getSessionTitle(), base.getMainStartSec(), mainEndSec,
                base.getWarmupLeadSeconds(), playlist, base.getWarmupVideoKey(),
                base.getMainVideoKey(), base.getCooldownVideoKey());
    }
}
