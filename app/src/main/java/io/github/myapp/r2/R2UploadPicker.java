package io.github.myapp.r2;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地文件选择辅助：把选择器返回的 URI 落成缓存文件，供上传使用。
 *
 * <p>不直接用 URI 上传：部分提供方的流只能读一次，且签名需要先算出内容摘要。
 * 多选时逐个懒复制，每个临时文件用唯一名字，并在上传结束后删除。
 */
final class R2UploadPicker {

    private static final int COPY_BUFFER_SIZE = 8192;
    private static final int MAX_SAFE_NAME = 48;

    private R2UploadPicker() {
    }

    /** 从选择结果中取出单张或多张 Uri（ClipData 优先）。 */
    static List<Uri> extractUris(Intent data) {
        List<Uri> uris = new ArrayList<Uri>();
        if (data == null) {
            return uris;
        }
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                ClipData.Item item = clip.getItemAt(i);
                Uri uri = item == null ? null : item.getUri();
                if (uri != null) {
                    uris.add(uri);
                }
            }
        }
        if (uris.isEmpty() && data.getData() != null) {
            uris.add(data.getData());
        }
        return uris;
    }

    /** 唯一临时文件名：批次 nonce + 序号 + 去掉路径危险字符的显示名。 */
    static String uniqueCacheName(long nonce, int sequence, String displayName) {
        String base = displayName == null ? "" : displayName.trim();
        StringBuilder safe = new StringBuilder();
        for (int i = 0; i < base.length() && safe.length() < MAX_SAFE_NAME; i++) {
            char c = base.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            safe.append(allowed ? c : '_');
        }
        if (safe.length() == 0) {
            safe.append("upload.bin");
        }
        return "r2_upload_" + nonce + "_" + sequence + "_" + safe;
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

    /** 把 URI 内容复制到缓存目录中的唯一临时文件；失败返回 null 并清理半成品。 */
    static File copyToCache(Activity activity, Uri uri, String cacheFileName) {
        File target = new File(activity.getCacheDir(), cacheFileName);
        InputStream input = null;
        OutputStream output = null;
        boolean success = false;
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
            output.flush();
            success = true;
            return target;
        } catch (Exception e) {
            android.util.Log.w("EdgeTTSLog", "WARN: 复制待上传文件失败: " + cacheFileName, e);
            return null;
        } finally {
            if (input != null) try { input.close(); } catch (Throwable ignored) {}
            if (output != null) try { output.close(); } catch (Throwable ignored) {}
            if (!success) {
                deleteTempFile(target);
            }
        }
    }

    /** 清理上传产生的临时文件；删不掉时留一条日志，不影响结果。 */
    static void deleteTempFile(File file) {
        if (file != null && file.exists() && !file.delete()) {
            android.util.Log.w("EdgeTTSLog", "WARN: 临时上传文件清理失败: " + file.getName());
        }
    }
}
