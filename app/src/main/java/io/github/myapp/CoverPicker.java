package io.github.myapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/**
 * 封面选择流程 —— 选图、压缩、保存、提示。
 *
 * 从 MainActivity 里抽出来的原因：MainActivity 已经 5200 多行了，
 * 图片选择/压缩/落盘这套逻辑跟 UI 主流程关系不大，独立成文件更清楚。
 *
 * 压缩交给 {@link CoverUtil}，真正嵌进 mp3 的时机由调用方决定
 * （导出音频时统一写 Mp3Tag）。
 */
public final class CoverPicker {

    private CoverPicker() {}

    /** 结果回调。 */
    public interface Callback {
        /**
         * @param ok      是否设置成功
         * @param message 给用户看的一句话说明
         */
        void onCoverApplied(boolean ok, String message);
    }

    /**
     * 打开系统图片选择器。
     *
     * @return true 表示已成功发起选择；false 表示发起失败（调用方可提示）
     */
    public static boolean launch(Activity activity, int requestCode) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
            activity.startActivityForResult(intent, requestCode);
            return true;
        } catch (Throwable t) {
            // 个别机型没有文档选择器，退回相册
            try {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                activity.startActivityForResult(intent, requestCode);
                return true;
            } catch (Throwable t2) {
                return false;
            }
        }
    }

    /**
     * 处理选择结果：压缩并保存到内部存储。
     *
     * 必须在子线程调用（解码大图会阻塞）。
     */
    public static void handleResult(Context ctx, Uri uri, Callback cb) {
        if (uri == null) {
            if (cb != null) cb.onCoverApplied(false, "没有选中图片");
            return;
        }
        CoverUtil.Result r = CoverUtil.compressFromUri(ctx, uri);
        if (!r.ok()) {
            if (cb != null) cb.onCoverApplied(false, "图片处理失败：" + (r.error == null ? "未知" : r.error));
            return;
        }
        if (!CoverUtil.saveCover(ctx, r.jpeg)) {
            if (cb != null) cb.onCoverApplied(false, "封面保存失败");
            return;
        }
        String msg = "封面已设置：" + r.size + "×" + r.size
            + "，" + (r.bytes() / 1024) + " KB"
            + (r.originalSize != null ? "（原图 " + r.originalSize + "）" : "");
        if (cb != null) cb.onCoverApplied(true, msg);
    }

    /** 弹出系统图片选择器并说明尺寸会被压缩（供首次使用时提示）。 */
    public static void promptCompression(Activity activity) {
        try {
            // 走统一入口，位置和其他提示保持一致（这里没有输入框基准，用默认位置）
            ToastUtil.show(activity, null,
                "图片会自动压到 " + CoverUtil.MAX_BYTES / 1024 + " KB 以内再嵌入 mp3",
                Toast.LENGTH_SHORT);
        } catch (Throwable ignored) {}
    }
}
