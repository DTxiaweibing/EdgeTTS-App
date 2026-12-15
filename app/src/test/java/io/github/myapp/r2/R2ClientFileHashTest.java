package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 文件摘要测试：上传声明的 x-amz-content-sha256 必须等于文件内容的单次 SHA-256。
 *
 * <p>回归用例：曾经对文件摘要又哈希了一次，导致 R2 返回 HTTP 400。
 */
public class R2ClientFileHashTest {

    @Test
    public void fileHashMatchesSingleSha256() throws Exception {
        File file = File.createTempFile("r2-hash-test", ".bin");
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write("hello".getBytes(StandardCharsets.UTF_8));
            }
            assertEquals(
                    "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                    R2Client.sha256OfFile(file));
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    @Test
    public void emptyFileHashMatchesEmptyPayloadHash() throws Exception {
        File file = File.createTempFile("r2-hash-empty", ".bin");
        try {
            assertEquals(S3Signer.emptyPayloadHash(), R2Client.sha256OfFile(file));
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }
}

