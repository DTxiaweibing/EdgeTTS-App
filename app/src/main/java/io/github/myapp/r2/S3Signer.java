package io.github.myapp.r2;

import java.io.UnsupportedEncodingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * AWS Signature Version 4 签名器（Region 固定为 auto，服务为 s3）。
 *
 * <p>只负责签名计算，不发网络请求，便于用已知向量做单元测试。
 */
public final class S3Signer {

    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String REGION = "auto";
    private static final String SERVICE = "s3";
    private static final String EMPTY_PAYLOAD_HASH =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private final String accessKey;
    private final String secretKey;

    public S3Signer(String accessKey, String secretKey) {
        this.accessKey = accessKey;
        this.secretKey = secretKey;
    }

    /**
     * 计算一次请求的签名头。
     *
     * @param method       HTTP 方法，如 GET / PUT
     * @param host         请求 host（不含协议），与 Host 头一致
     * @param canonicalUri 参与签名的路径，必须与实际请求 URL 里的编码结果一致
     * @param query        规范化后的查询串
     * @param payloadHash  请求体的 SHA-256 十六进制值；空体用 {@link #emptyPayloadHash()}
     * @param amzDate      {@code yyyyMMdd'T'HHmmss'Z'} 格式的 UTC 时间
     * @return 可直接放进 Authorization 头的值
     */
    public String sign(String method, String host, String canonicalUri, String query,
                        String payloadHash, String amzDate) {
        return sign(method, host, canonicalUri, query, payloadHash, amzDate, null);
    }

    /**
     * 同上，可附加额外的待签名请求头（例如 CopyObject 的 {@code x-amz-copy-source}）。
     *
     * <p>额外头会被并入 canonical headers 与 signedHeaders，并按名字排序 ——
     * AWS SigV4 要求 canonical 头按字典序排列，漏签或乱序都会 SignatureDoesNotMatch。
     *
     * @param extraHeaders 名字 → 值；null 或空表示没有额外头
     */
    public String sign(String method, String host, String canonicalUri, String query,
                        String payloadHash, String amzDate,
                        java.util.Map<String, String> extraHeaders) {
        String dateStamp = amzDate.substring(0, 8);
        java.util.TreeMap<String, String> headers = new java.util.TreeMap<>();
        headers.put("host", host);
        headers.put("x-amz-content-sha256", payloadHash);
        headers.put("x-amz-date", amzDate);
        if (extraHeaders != null) {
            for (java.util.Map.Entry<String, String> e : extraHeaders.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    headers.put(e.getKey().toLowerCase(Locale.US), e.getValue());
                }
            }
        }
        StringBuilder canonicalHeaders = new StringBuilder();
        StringBuilder signedHeaders = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
            canonicalHeaders.append(e.getKey()).append(':').append(e.getValue()).append('\n');
            if (signedHeaders.length() > 0) {
                signedHeaders.append(';');
            }
            signedHeaders.append(e.getKey());
        }

        String canonicalRequest = method + "\n"
                + canonicalUri + "\n"
                + query + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadHash;

        String credentialScope = dateStamp + "/" + REGION + "/" + SERVICE + "/aws4_request";
        String stringToSign = ALGORITHM + "\n"
                + amzDate + "\n"
                + credentialScope + "\n"
                + sha256Hex(toUtf8(canonicalRequest));

        byte[] signingKey = deriveSigningKey(dateStamp);
        String signature = toHex(hmacSha256(signingKey, stringToSign));

        return ALGORITHM + " Credential=" + accessKey + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;
    }

    /** 派生的签名密钥：日期 → 区域 → 服务 → aws4_request。 */
    private byte[] deriveSigningKey(String dateStamp) {
        byte[] kDate = hmacSha256(("AWS4" + secretKey).getBytes(java.nio.charset.StandardCharsets.UTF_8), dateStamp);
        byte[] kRegion = hmacSha256(kDate, REGION);
        byte[] kService = hmacSha256(kRegion, SERVICE);
        return hmacSha256(kService, "aws4_request");
    }

    /** 当前 UTC 时间的 {@code yyyyMMdd'T'HHmmss'Z'} 表示。 */
    public static String currentAmzDate(Date date) {
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(date);
    }

    /** 空请求体的 SHA-256 值。 */
    public static String emptyPayloadHash() {
        return EMPTY_PAYLOAD_HASH;
    }

    /** 计算内容的 SHA-256 十六进制值。 */
    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 是 JDK 必备算法，走到这里说明运行环境异常，不做降级。
            throw new R2Exception("当前环境不支持 SHA-256", e);
        }
    }

    /** 计算内容的 SHA-256 十六进制值。 */
    public static String sha256Hex(String data) {
        return sha256Hex(toUtf8(data));
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(toUtf8(data));
        } catch (Exception e) {
            throw new R2Exception("签名计算失败", e);
        }
    }

    private static byte[] toUtf8(String value) {
        try {
            return value.getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new R2Exception("UTF-8 编码不可用", e);
        }
    }

    /** 把原始字节转成小写十六进制串（供文件摘要等流式计算复用）。 */
    static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            String hex = Integer.toHexString(0xff & value);
            if (hex.length() == 1) {
                builder.append('0');
            }
            builder.append(hex);
        }
        return builder.toString();
    }
}
