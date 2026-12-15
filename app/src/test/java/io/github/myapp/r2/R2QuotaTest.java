package io.github.myapp.r2;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 容量上限检查的纯计算测试：验证 9 GB 边界的判断，不依赖网络。
 */
public class R2QuotaTest {

    private static final long GB = 1024L * 1024L * 1024L;

    @Test
    public void exactlyAtLimitIsAllowed() {
        // 已用 8 GB，本次传 1 GB → 刚好 9 GB，不超
        assertFalse(R2Quota.wouldExceed(8 * GB, 0L, 1 * GB));
    }

    @Test
    public void oneByteOverLimitIsRejected() {
        // 已用 8 GB，本次传 1 GB + 1 字节 → 超过 9 GB
        assertTrue(R2Quota.wouldExceed(8 * GB, 0L, 1 * GB + 1L));
    }

    @Test
    public void overwriteSubtractsOldObjectSize() {
        // 已用 8.5 GB 里有 1 GB 是要被覆盖的同名文件，本次同样是 1 GB
        // → 8.5 - 1 + 1 = 8.5 GB，不超
        assertFalse(R2Quota.wouldExceed(8 * GB + GB / 2, 1 * GB, 1 * GB));
    }

    @Test
    public void overwriteWithBiggerFileCanExceed() {
        // 已用 8.5 GB，覆盖旧对象 0.1 GB，新文件 0.6 GB → 9.0 GB，恰好不超
        // 但新文件 0.7 GB → 9.1 GB，超
        assertTrue(R2Quota.wouldExceed(8 * GB + GB / 2, GB / 10, (GB * 7) / 10));
    }

    @Test
    public void emptyAccountCanUploadUpToLimit() {
        assertFalse(R2Quota.wouldExceed(0L, 0L, 9 * GB));
        assertTrue(R2Quota.wouldExceed(0L, 0L, 9 * GB + 1L));
    }
}
