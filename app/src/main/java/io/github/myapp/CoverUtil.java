package io.github.myapp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 封面图片处理 —— 把用户选的任意大图压成几十 KB，用于嵌入 mp3 的 APIC 帧。
 *
 * 为什么必须压缩：
 *   手机相册原图动辄 3~8 MB、4000×3000。直接塞进 mp3 会让文件体积翻好几倍，
 *   而且播放器加载封面时可能卡顿。压到 400×400、JPEG q80 大约只有 15~20 KB，
 *   在手机上肉眼几乎看不出差别。
 *
 * 压缩策略（三级降级，保证一定能压到上限以内）：
 *   1. 400×400  q80  —— 首选，约 15~20 KB
 *   2. 300×300  q75  —— 超限时降一档，约 8~10 KB
 *   3. 200×200  q70  —— 再超限时用这个，约 4~6 KB
 *
 * 统一输出 JPEG：PNG 截图通常比 JPEG 大 3~5 倍，且 APIC 帧支持 JPEG 最广。
 * 透明的 PNG 会铺白底，避免出现黑块。
 */
public final class CoverUtil {

    private CoverUtil() {}

    /** 封面硬上限：超过这个字节数就继续降级压缩。 */
    public static final int MAX_BYTES = 30 * 1024;      // 30 KB

    /** 首选边长。 */
    private static final int PREFERRED_SIZE = 400;
    /** 首选 JPEG 质量。 */
    private static final int PREFERRED_QUALITY = 80;

    /** 降级档位：{边长, 质量}。 */
    private static final int[][] FALLBACKS = {
        { 400, 80 },
        { 300, 75 },
        { 200, 70 },
        { 160, 65 },
    };

    /** 压缩结果。 */
    public static class Result {
        /** JPEG 字节，失败为 null。 */
        public byte[] jpeg;
        /** 实际使用的边长。 */
        public int size;
        /** 实际使用的质量。 */
        public int quality;
        /** 原始尺寸描述，如 "2812x1760"。 */
        public String originalSize;
        /** 失败原因，成功为 null。 */
        public String error;

        public boolean ok() { return jpeg != null && jpeg.length > 0; }
        public int bytes() { return jpeg == null ? 0 : jpeg.length; }
    }

    /**
     * 从 Uri 读图并压缩。会在当前线程做解码，请放在子线程调用。
     */
    public static Result compressFromUri(Context ctx, Uri uri) {
        Result r = new Result();
        InputStream in = null;
        try {
            // 第一遍：只读尺寸，不解码整张图（避免大图 OOM）
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) { r.error = "打不开图片"; return r; }
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, probe);
            try { in.close(); } catch (Throwable ignored) {}
            in = null;

            if (probe.outWidth <= 0 || probe.outHeight <= 0) {
                r.error = "无法识别图片格式";
                return r;
            }
            r.originalSize = probe.outWidth + "x" + probe.outHeight;

            // 第二遍：按需降采样解码
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) { r.error = "打不开图片"; return r; }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = calcSampleSize(probe.outWidth, probe.outHeight, PREFERRED_SIZE);
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeStream(in, null, opts);
            try { in.close(); } catch (Throwable ignored) {}
            in = null;

            if (src == null) { r.error = "解码失败"; return r; }

            try {
                // 逐档降级，第一档能压进上限就用它
                for (int[] cfg : FALLBACKS) {
                    Bitmap scaled = scaleToSquare(src, cfg[0]);
                    byte[] jpg = toJpeg(scaled, cfg[1]);
                    if (scaled != src) scaled.recycle();
                    if (jpg == null) continue;
                    if (jpg.length <= MAX_BYTES) {
                        r.jpeg = jpg;
                        r.size = cfg[0];
                        r.quality = cfg[1];
                        return r;
                    }
                }
                // 全部档位都超限：用最后一档的结果（宁可略超也不失败）
                Bitmap scaled = scaleToSquare(src, FALLBACKS[FALLBACKS.length - 1][0]);
                byte[] jpg = toJpeg(scaled, FALLBACKS[FALLBACKS.length - 1][1]);
                if (scaled != src) scaled.recycle();
                if (jpg != null) {
                    r.jpeg = jpg;
                    r.size = FALLBACKS[FALLBACKS.length - 1][0];
                    r.quality = FALLBACKS[FALLBACKS.length - 1][1];
                    return r;
                }
                r.error = "压缩失败";
                return r;
            } finally {
                if (src != null && !src.isRecycled()) src.recycle();
            }
        } catch (Throwable t) {
            r.error = t.getMessage() == null ? "未知错误" : t.getMessage();
            return r;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 缩放到指定边长（短边裁成正方形居中），铺白底后返回 RGB 位图。
     *
     * 做成正方形是为了播放器显示统一，不会出现拉伸变形。
     */
    private static Bitmap scaleToSquare(Bitmap src, int targetSize) {
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.min(w, h);
        int left = (w - side) / 2;
        int top = (h - side) / 2;

        Bitmap out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        // 白底：透明 PNG 直接转 JPEG 会变黑块
        canvas.drawColor(Color.WHITE);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        android.graphics.Rect srcRect = new android.graphics.Rect(left, top, left + side, top + side);
        android.graphics.Rect dstRect = new android.graphics.Rect(0, 0, targetSize, targetSize);
        canvas.drawBitmap(src, srcRect, dstRect, paint);
        return out;
    }

    /** 位图转 JPEG 字节。 */
    private static byte[] toJpeg(Bitmap bmp, int quality) {
        if (bmp == null) return null;
        ByteArrayOutputStream bos = null;
        try {
            bos = new ByteArrayOutputStream();
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)) return null;
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (bos != null) try { bos.close(); } catch (Throwable ignored) {}
        }
    }

    /** 按目标边长算 inSampleSize，保证解码出来的图不会比需要的还小太多。 */
    private static int calcSampleSize(int w, int h, int target) {
        int sample = 1;
        int minSide = Math.min(w, h);
        while (minSide / (sample * 2) >= target) {
            sample *= 2;
        }
        return sample;
    }

    // ======================= 封面持久化 =======================

    /** 封面图在内部存储里的文件名。 */
    private static final String COVER_FILE = "cover.jpg";

    /** 封面图保存路径：{@code getFilesDir()/cover.jpg}。 */
    public static File coverFile(Context ctx) {
        return new File(ctx.getFilesDir(), COVER_FILE);
    }

    /** 是否已经设置过封面。 */
    public static boolean hasCover(Context ctx) {
        File f = coverFile(ctx);
        return f.exists() && f.length() > 0;
    }

    /** 读取已保存的封面字节（供嵌入 mp3 用），没有返回 null。 */
    public static byte[] readCover(Context ctx) {
        File f = coverFile(ctx);
        if (!f.exists() || f.length() <= 0) return null;
        InputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 保存封面到内部存储。 */
    public static boolean saveCover(Context ctx, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return false;
        FileOutputStream out = null;
        try {
            File f = coverFile(ctx);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            out = new FileOutputStream(f);
            out.write(jpeg);
            out.flush();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
        }
    }

    /** 删除已保存的封面。 */
    public static boolean clearCover(Context ctx) {
        try {
            File f = coverFile(ctx);
            return !f.exists() || f.delete();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 封面 MIME：本类统一输出 JPEG。 */
    public static String coverMime() {
        return "image/jpeg";
    }
}
