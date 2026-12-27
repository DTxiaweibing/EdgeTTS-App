package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 上传临时文件命名：非 ASCII 与危险字符清洗、长度截断、唯一性。 */
public class R2UploadPickerTest {

    @Test
    public void sanitizesDangerousCharacters() {
        assertEquals("r2_upload_123_2_a_b_c_d_.mp4",
                R2UploadPicker.uniqueCacheName(123L, 2, "a b/c:d?.mp4"));
    }

    @Test
    public void sanitizesNonAsciiToUnderscores() {
        assertEquals("r2_upload_7_1____01.MP4",
                R2UploadPicker.uniqueCacheName(7L, 1, "视频 01.MP4"));
    }

    @Test
    public void capsSafeNameLengthAtFortyEight() {
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            longName.append('a');
        }
        String result = R2UploadPicker.uniqueCacheName(9L, 0, longName.toString());
        String prefix = "r2_upload_9_0_";
        StringBuilder expected = new StringBuilder(prefix);
        for (int i = 0; i < 48; i++) {
            expected.append('a');
        }
        assertEquals(expected.toString(), result);
        assertEquals(48, result.length() - prefix.length());
    }

    @Test
    public void fallsBackToUploadBinWhenNameMissing() {
        assertEquals("r2_upload_42_0_upload.bin",
                R2UploadPicker.uniqueCacheName(42L, 0, null));
        assertEquals("r2_upload_42_0_upload.bin",
                R2UploadPicker.uniqueCacheName(42L, 0, "   "));
    }

    @Test
    public void uniqueNamesDifferByNonceAndSequence() {
        String base = R2UploadPicker.uniqueCacheName(1L, 0, "same.mp4");
        assertNotEquals(base, R2UploadPicker.uniqueCacheName(2L, 0, "same.mp4"));
        assertNotEquals(base, R2UploadPicker.uniqueCacheName(1L, 1, "same.mp4"));
        assertTrue(base.startsWith("r2_upload_1_0_"));
    }
}
