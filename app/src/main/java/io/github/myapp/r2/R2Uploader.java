package io.github.myapp.r2;

import java.io.File;

/**
 * 上传流程：先在后台统计桶容量并做 9 GB 上限检查，再执行真正的上传。
 *
 * <p>统计与上传放在同一个后台任务里：两者都要读网络，分开做只会多一次等待。
 */
public final class R2Uploader {

    /** 上传进度回调，主线程执行，百分比 0..100。 */
    public interface ProgressListener {
        void onProgress(int percent);
    }

    /** 上传结果回调，主线程执行。 */
    public interface Listener {
        void onUploadFinished(String objectKey);

        void onUploadError(String message);
    }

    private R2Uploader() {
    }

    /**
     * 上传文件到指定桶的对象键；超出容量上限时不执行上传并回报错误。
     */
    public static void upload(final R2Client client, final String bucket,
                              final String objectKey, final File source,
                              final Listener listener) {
        upload(client, bucket, objectKey, source, null, listener);
    }

    /**
     * 上传文件并汇报进度；进度从后台线程切回主线程后再回调。
     */
    public static void upload(final R2Client client, final String bucket,
                              final String objectKey, final File source,
                              final ProgressListener progress, final Listener listener) {
        final R2Client.ProgressListener bridge = progress == null ? null
                : new R2Client.ProgressListener() {
                    @Override
                    public void onProgress(long bytesDone, long bytesTotal) {
                        final int percent = bytesTotal > 0L
                                ? (int) Math.min(100L, bytesDone * 100L / bytesTotal)
                                : 0;
                        BackgroundExecutor.post(new Runnable() {
                            @Override
                            public void run() {
                                progress.onProgress(percent);
                            }
                        });
                    }
                };
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        R2Quota.requireRoomFor(client, bucket, objectKey, source.length());
                        client.uploadFile(bucket, objectKey, source, bridge);
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        if (progress != null) {
                            progress.onProgress(100);
                        }
                        if (listener != null) {
                            listener.onUploadFinished(objectKey);
                        }
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        if (listener != null) {
                            listener.onUploadError(describe(error));
                        }
                    }
                });
    }

    private static String describe(Exception error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "上传失败，请稍后重试";
        }
        return message;
    }
}
