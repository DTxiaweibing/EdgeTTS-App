package io.github.myapp.r2;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Date;
import java.util.List;

/**
 * 新建文件夹：S3/R2 没有真正的空目录，用上传零字节的 {@code prefix + name + "/"} 对象表示。
 *
 * <p>独立成类，避免继续增长已超限的 {@link R2Client}；签名复用 {@link S3Signer}。
 */
final class R2FolderCreator {

    /** 创建结果回调，主线程执行。 */
    interface Listener {
        void onCreated(String folderKey);

        void onError(String message);
    }

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private R2FolderCreator() {
    }

    /**
     * 校验文件夹名：非空、不能含路径分隔符、不能是 . / ..，且当前目录不能有同名条目。
     *
     * @param rawName  用户输入的名字（允许首尾空白，会先 trim）
     * @param existing 当前目录已有条目，可为 null
     * @return 错误提示；合法返回 null
     */
    static String validateName(String rawName, List<R2Item> existing) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            return "文件夹名不能为空";
        }
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            return "文件夹名不能包含 / 或 \\";
        }
        if (".".equals(name) || "..".equals(name)) {
            return "文件夹名不能是 . 或 ..";
        }
        if (existing != null) {
            for (R2Item item : existing) {
                if (item != null && !item.isDisk() && name.equals(item.getName())) {
                    return "当前目录已存在同名文件夹或文件";
                }
            }
        }
        return null;
    }

    /** 目录前缀 + 文件夹名 + 斜杠；prefix 为空时是桶根下的文件夹。 */
    static String folderKey(String prefix, String name) {
        String safePrefix = prefix == null ? "" : prefix;
        return safePrefix + name + "/";
    }

    /** 后台创建零字节文件夹对象，成功/失败都在主线程回调。 */
    static void createFolder(final R2Client client, final String bucket,
                             final String folderKey, final Listener listener) {
        if (client == null || bucket == null || bucket.trim().isEmpty()
                || folderKey == null || folderKey.trim().isEmpty()) {
            if (listener != null) {
                listener.onError("无法新建文件夹");
            }
            return;
        }
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        putEmptyFolder(client.getCredentials(), bucket, folderKey);
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        if (listener != null) {
                            listener.onCreated(folderKey);
                        }
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        if (listener != null) {
                            listener.onError(describe(error));
                        }
                    }
                });
    }

    /** 上传一个零字节对象到 folderKey，签名与 R2Client 的 PUT 保持一致。 */
    static void putEmptyFolder(R2Credentials credentials, String bucket, String folderKey) {
        String encodedPath = "/" + bucket + "/" + R2Client.encodePath(folderKey);
        String host = credentials.getEndpoint();
        String amzDate = S3Signer.currentAmzDate(new Date());
        String payloadHash = S3Signer.emptyPayloadHash();
        S3Signer signer = new S3Signer(credentials.getAccessKey(), credentials.getSecretKey());
        String authorization = signer.sign("PUT", host, encodedPath, "", payloadHash, amzDate);
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://" + host + encodedPath);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("PUT");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("x-amz-date", amzDate);
            conn.setRequestProperty("x-amz-content-sha256", payloadHash);
            conn.setRequestProperty("Authorization", authorization);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(0);
            conn.getOutputStream().close();
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new R2Exception("新建文件夹失败（HTTP " + code + "）");
            }
        } catch (IOException e) {
            throw new R2Exception("新建文件夹失败，请检查网络与地址", e);
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                    // 断开失败不影响结果
                }
            }
        }
    }

    private static String describe(Exception error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "新建文件夹失败，请稍后重试";
        }
        return message;
    }
}
