package io.github.myapp.r2;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MP3 封面加载器：联网读 ID3 封面，内存 + 磁盘两级缓存，回调在主线程。
 *
 * <p>只在需要显示时加载，失败静默回退文件图标，不干扰列表浏览。
 */
public final class R2CoverLoader {

    /** 封面加载回调，主线程执行。 */
    public interface Callback {
        /**
         * 封面加载完成。
         *
         * @param bitmap 封面位图；没有封面或加载失败时为 null
         */
        void onCover(Bitmap bitmap);
    }

    private static final int MAX_MEMORY_BYTES = 8 * 1024 * 1024;
    private static final int MAX_DECODE_SIZE = 256;
    private static final int MAX_CONCURRENT = 2;
    private static final String CACHE_DIR_NAME = "r2_mp3_covers";

    private final R2Client client;
    private final File cacheDir;
    private final LruCache<String, Bitmap> memoryCache;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(MAX_CONCURRENT);
    private final Object lock = new Object();
    private final Set<String> inFlight = new HashSet<>();
    private final Set<String> noCoverKeys = new HashSet<>();
    private final Map<String, List<Callback>> waiters = new HashMap<>();

    public R2CoverLoader(Context context, R2Client client) {
        this.client = client;
        this.cacheDir = new File(context.getApplicationContext().getCacheDir(), CACHE_DIR_NAME);
        this.memoryCache = new LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount();
            }
        };
    }

    /**
     * 是否是可读取封面的 MP3 文件。
     *
     * @param fileName 文件名
     * @return 以 .mp3 结尾（忽略大小写）时为 true
     */
    public static boolean isMp3(String fileName) {
        return fileName != null && fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".mp3");
    }

    /** 从内存缓存取封面，没有则返回 null。 */
    public Bitmap getFromMemory(String bucket, String objectKey) {
        return memoryCache.get(cacheKey(bucket, objectKey));
    }

    /**
     * 异步加载封面。
     *
     * @param bucket    桶名
     * @param objectKey 对象键
     * @param callback  回调，主线程执行；封面不可用时收到 null
     */
    public void load(final String bucket, final String objectKey, final Callback callback) {
        final String cacheKey = cacheKey(bucket, objectKey);
        Bitmap cached = memoryCache.get(cacheKey);
        if (cached != null) {
            callback.onCover(cached);
            return;
        }
        synchronized (lock) {
            if (noCoverKeys.contains(cacheKey)) {
                callback.onCover(null);
                return;
            }
            List<Callback> list = waiters.get(cacheKey);
            if (list == null) {
                list = new ArrayList<>();
                waiters.put(cacheKey, list);
            }
            list.add(callback);
            if (inFlight.contains(cacheKey)) {
                return;
            }
            inFlight.add(cacheKey);
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                loadInBackground(cacheKey, bucket, objectKey);
            }
        });
    }

    /** 后台加载：磁盘缓存 → 网络读取 → 解码 → 缓存。 */
    private void loadInBackground(String cacheKey, String bucket, String objectKey) {
        Bitmap bitmap = null;
        try {
            File cacheFile = diskFile(cacheKey);
            if (cacheFile.exists()) {
                bitmap = decodeFile(cacheFile);
                if (bitmap == null && !cacheFile.delete()) {
                    // 缓存损坏且删不掉时忽略，下次覆写
                }
            }
            if (bitmap == null) {
                byte[] bytes = client.fetchId3Cover(bucket, objectKey);
                if (bytes != null && bytes.length > 0) {
                    saveToDisk(cacheFile, bytes);
                    bitmap = decode(bytes);
                } else {
                    synchronized (lock) {
                        noCoverKeys.add(cacheKey);
                    }
                }
            }
            if (bitmap != null) {
                memoryCache.put(cacheKey, bitmap);
            }
        } catch (RuntimeException e) {
            // 单张封面失败不影响列表，下次进入目录再试
            bitmap = null;
        }
        List<Callback> callbacks;
        synchronized (lock) {
            inFlight.remove(cacheKey);
            callbacks = waiters.remove(cacheKey);
        }
        final Bitmap result = bitmap;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                deliver(callbacks, result);
            }
        });
    }

    private static void deliver(List<Callback> callbacks, Bitmap result) {
        if (callbacks == null) {
            return;
        }
        for (Callback callback : callbacks) {
            callback.onCover(result);
        }
    }

    private String cacheKey(String bucket, String objectKey) {
        return bucket + "|" + objectKey;
    }

    private File diskFile(String cacheKey) {
        return new File(cacheDir, S3Signer.sha256Hex(cacheKey) + ".img");
    }

    private static void saveToDisk(File file, byte[] bytes) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(bytes);
        } catch (IOException e) {
            // 写缓存失败不影响展示，下次重新下载
        }
    }

    private static Bitmap decodeFile(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = computeSampleSize(bounds);
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private static Bitmap decode(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = computeSampleSize(bounds);
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    /** 按最长边缩到 256px 以内，避免原图分辨率过大占内存。 */
    private static int computeSampleSize(BitmapFactory.Options bounds) {
        int sample = 1;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        while (longest / sample > MAX_DECODE_SIZE) {
            sample *= 2;
        }
        return sample;
    }
}
