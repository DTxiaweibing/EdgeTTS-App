package io.github.myapp.r2;

/**
 * 对象存储的连接参数：地址、Access Key、Secret Key。
 *
 * <p>地址只保存 host 部分（不含 http(s):// 前缀），与 S3 签名中使用的 host 头一致。
 */
public final class R2Credentials {

    private final String endpoint;
    private final String accessKey;
    private final String secretKey;

    private R2Credentials(String endpoint, String accessKey, String secretKey) {
        this.endpoint = endpoint;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
    }

    /**
     * 校验并构造连接参数。
     *
     * @param endpoint  存储地址，允许带或不带 http(s):// 前缀与结尾斜杠
     * @param accessKey Access Key
     * @param secretKey Secret Key
     * @return 校验通过的连接参数
     * @throws R2Exception 任一参数缺失或地址非法
     */
    public static R2Credentials of(String endpoint, String accessKey, String secretKey) {
        String host = normalizeEndpoint(endpoint);
        if (host.isEmpty()) {
            throw new R2Exception("请填写存储地址");
        }
        String access = accessKey == null ? "" : accessKey.trim();
        if (access.isEmpty()) {
            throw new R2Exception("请填写 Access Key");
        }
        String secret = secretKey == null ? "" : secretKey.trim();
        if (secret.isEmpty()) {
            throw new R2Exception("请填写 Secret Key");
        }
        return new R2Credentials(host, access, secret);
    }

    public String getEndpoint() {
        return endpoint;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public String getSecretKey() {
        return secretKey;
    }

    /** 去掉协议前缀与结尾斜杠，只留下 host。 */
    private static String normalizeEndpoint(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
