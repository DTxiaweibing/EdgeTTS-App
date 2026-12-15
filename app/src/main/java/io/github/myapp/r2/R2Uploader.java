package io.github.myapp.r2;

import java.io.File;

/**
 * 上传流程：先在后台统计桶容量并做 9 GB 上限检查，再执行真正的上传。
 *
 * <p>统计与上传放在同一个后台任务里：两者都要读网络，分开做只会多一次等待。
 */
public final class R2Uploader {

    /** 上传结果回调，主线程执行。 */
    public interface Listener {
        void onUploadFinished(String objectKey);

        void onUploadError(String message);
    }

    private R2Uploader() {
    }

    /**
     * 上传文件到指定桶的对象键；超出容量上限时不执行上传并回报错误。
     *
     * @param client    存储客户端
     * @param bucket    桶名
     * @param objectKey 目标对象键
     * @param source    本地文件
     * @param listener  结果回调
     */
    public static void upload(final R2Client client, final String bucket,
                              final String objectKey, final File source,
                              final Listener listener) {
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        R2Quota.requireRoomFor(client, bucket, objectKey, source.length());
                        client.uploadFile(bucket, objectKey, source);
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        listener.onUploadFinished(objectKey);
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        listener.onUploadError(describe(error));
                    }
                });
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "上传失败，请稍后重试";
        }
        return message;
    }
}
