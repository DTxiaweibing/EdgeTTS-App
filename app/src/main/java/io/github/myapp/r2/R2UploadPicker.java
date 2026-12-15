package io.github.myapp.r2;

import android.app.Activity;
import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 本地文件选择辅助：把选择器返回的 URI 落成缓存文件，供上传使用。
 *
 * <p>不直接用 URI 上传：部分提供方的流只能读一次，且签名需要先算出内容摘要。
 */
final class R2UploadPicker {

    private static final String CACHE_FILE_NAME = "r2_upload_pending";
    private static final int COPY_BUFFER_SIZE = 8192;

    private R2UploadPicker() {
    }

    /** 取所选内容的显示文件名，取不到时用兜底名。 */
    static String resolveDisplayName(Activity activity, Uri uri) {
        Cursor cursor = null;
        try {
            ContentResolver resolver = activity.getContentResolver();
            cursor = resolver.query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index != -1) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (RuntimeException e) {
            // 部分提供方不支持查询，退回兜底名，不影响上传
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                    // 关闭失败忽略
                }
            }
        }
        return "upload.bin";
    }

    /** 把 URI 内容复制到缓存目录，得到可重复读取的本地文件；失败返回 null。 */
    static File copyToCache(Activity activity, Uri uri) {
        File target = new File(activity.getCacheDir(), CACHE_FILE_NAME);
        InputStream input = null;
        OutputStream output = null;
        try {
            input = activity.getContentResolver().openInputStream(uri);
            if (input == null) {
                return null;
            }
            output = new FileOutputStream(target);
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return target;
        } catch (Exception e) {
            return null;
        } finally {
            if (input != null) try { input.close(); } catch (Throwable ignored) {}
            if (output != null) try { output.close(); } catch (Throwable ignored) {}
        }
    }
}
