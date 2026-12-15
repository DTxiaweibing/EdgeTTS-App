package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;

import org.junit.Test;

/**
 * 签名算法测试：用固定的已知向量验证计算结果，避免改动签名逻辑时无声破坏。
 *
 * <p>期望值由独立的参考实现（按 AWS SigV4 规范逐字计算）得出。
 */
public class S3SignerTest {

    private static final String ACCESS_KEY = "AKIAIOSFODNN7EXAMPLE";
    private static final String SECRET_KEY = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";

    @Test
    public void emptyPayloadHashMatchesKnownConstant() {
        assertEquals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                S3Signer.emptyPayloadHash());
    }

    @Test
    public void sha256OfEmptyStringMatchesKnownConstant() {
        assertEquals(S3Signer.emptyPayloadHash(), S3Signer.sha256Hex(""));
    }

    @Test
    public void sha256OfKnownTextMatchesKnownConstant() {
        // echo -n "hello" | sha256sum 的结果
        assertEquals(
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                S3Signer.sha256Hex("hello"));
    }

    @Test
    public void signProducesExpectedAuthorizationHeader() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);

        String authorization = signer.sign(
                "GET",
                "examplebucket.s3.amazonaws.com",
                "/test.txt",
                "",
                S3Signer.emptyPayloadHash(),
                "20130524T000000Z");

        assertEquals(
                "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/auto/s3/aws4_request,"
                        + " SignedHeaders=host;x-amz-content-sha256;x-amz-date,"
                        + " Signature=71146284d98aea270cb991e30c02d1a4ee9bccd421f0f27431093505b5b07126",
                authorization);
    }

    @Test
    public void signWithQueryStringMatchesExpectedValue() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);

        String authorization = signer.sign(
                "GET",
                "examplebucket.s3.amazonaws.com",
                "/examplebucket",
                "delimiter=%2F&list-type=2&max-keys=1000",
                S3Signer.emptyPayloadHash(),
                "20130524T000000Z");

        assertEquals(
                "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/auto/s3/aws4_request,"
                        + " SignedHeaders=host;x-amz-content-sha256;x-amz-date,"
                        + " Signature=a7eb5496c7f3437736d8241aca6dc8c67f3ba66a78482074e472784bb7ef3793",
                authorization);
    }

    @Test
    public void signWithPayloadMatchesExpectedValue() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);

        String authorization = signer.sign(
                "PUT",
                "host.example",
                "/a/b.txt",
                "x=1",
                S3Signer.sha256Hex("body"),
                "20240101T000000Z");

        assertEquals(
                "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20240101/auto/s3/aws4_request,"
                        + " SignedHeaders=host;x-amz-content-sha256;x-amz-date,"
                        + " Signature=e5c68feb505e0a6c22fdc2202bd82020db64ff07e47a56a3036ec1fb790e0911",
                authorization);
    }

    @Test
    public void signIsDeterministic() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);

        String first = signer.sign("PUT", "host.example", "/a/b.txt", "x=1",
                S3Signer.sha256Hex("body"), "20240101T000000Z");
        String second = signer.sign("PUT", "host.example", "/a/b.txt", "x=1",
                S3Signer.sha256Hex("body"), "20240101T000000Z");

        assertEquals(first, second);
    }

    @Test
    public void signChangesWhenPayloadChanges() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);

        String first = signer.sign("PUT", "host.example", "/a.txt", "",
                S3Signer.sha256Hex("body-a"), "20240101T000000Z");
        String second = signer.sign("PUT", "host.example", "/a.txt", "",
                S3Signer.sha256Hex("body-b"), "20240101T000000Z");

        assertNotNull(first);
        assertNotEquals(first, second);
    }

    @Test
    public void amzDateUsesUtcFormat() {
        assertEquals("19700101T000000Z", S3Signer.currentAmzDate(new java.util.Date(0L)));
    }

    @Test
    public void extraHeaderIsIncludedInSignedHeaders() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);
        java.util.Map<String, String> extra = new java.util.LinkedHashMap<>();
        extra.put("x-amz-copy-source", "/bucket/a%20b.mp3");

        String authorization = signer.sign("PUT", "host.example", "/bucket/new.mp3", "",
                S3Signer.emptyPayloadHash(), "20240101T000000Z", extra);

        org.junit.Assert.assertTrue("应包含 x-amz-copy-source 签名头",
                authorization.contains("x-amz-copy-source"));
        // 签名头必须按字典序排列：host;x-amz-content-sha256;x-amz-copy-source;x-amz-date
        org.junit.Assert.assertTrue(
                authorization.contains(
                        "SignedHeaders=host;x-amz-content-sha256;x-amz-copy-source;x-amz-date"));
    }

    @Test
    public void extraHeaderChangesSignature() {
        S3Signer signer = new S3Signer(ACCESS_KEY, SECRET_KEY);
        java.util.Map<String, String> extra = new java.util.LinkedHashMap<>();
        extra.put("x-amz-copy-source", "/bucket/src.mp3");

        String plain = signer.sign("PUT", "host.example", "/bucket/dst.mp3", "",
                S3Signer.emptyPayloadHash(), "20240101T000000Z");
        String signed = signer.sign("PUT", "host.example", "/bucket/dst.mp3", "",
                S3Signer.emptyPayloadHash(), "20240101T000000Z", extra);

        assertNotEquals(plain, signed);
    }
}

