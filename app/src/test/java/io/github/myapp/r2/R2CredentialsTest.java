package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * 连接参数校验测试：缺失项必须 fail-closed。
 */
public class R2CredentialsTest {

    @Test
    public void acceptsEndpointWithoutScheme() {
        R2Credentials credentials = R2Credentials.of(
                "account.r2.cloudflarestorage.com", "key", "secret");

        assertEquals("account.r2.cloudflarestorage.com", credentials.getEndpoint());
    }

    @Test
    public void stripsSchemeAndTrailingSlash() {
        R2Credentials credentials = R2Credentials.of(
                "https://account.r2.cloudflarestorage.com/", "key", "secret");

        assertEquals("account.r2.cloudflarestorage.com", credentials.getEndpoint());
    }

    @Test
    public void trimsSurroundingWhitespace() {
        R2Credentials credentials = R2Credentials.of(
                "  account.example.com  ", "  key  ", "  secret  ");

        assertEquals("account.example.com", credentials.getEndpoint());
        assertEquals("key", credentials.getAccessKey());
        assertEquals("secret", credentials.getSecretKey());
    }

    @Test
    public void rejectsMissingEndpoint() {
        assertRejected("", "key", "secret");
    }

    @Test
    public void rejectsMissingAccessKey() {
        assertRejected("account.example.com", "", "secret");
    }

    @Test
    public void rejectsMissingSecretKey() {
        assertRejected("account.example.com", "key", "");
    }

    @Test
    public void rejectsNullValues() {
        assertRejected(null, "key", "secret");
        assertRejected("account.example.com", null, "secret");
        assertRejected("account.example.com", "key", null);
    }

    private static void assertRejected(String endpoint, String accessKey, String secretKey) {
        try {
            R2Credentials.of(endpoint, accessKey, secretKey);
            fail("应当拒绝缺少参数的输入");
        } catch (R2Exception expected) {
            assertEquals(true, expected.getMessage() != null && !expected.getMessage().isEmpty());
        }
    }
}


