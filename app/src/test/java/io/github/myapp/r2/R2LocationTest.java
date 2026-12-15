package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 位置导航测试：确保上级目录、显示名、路径标识的推导正确。
 */
public class R2LocationTest {

    @Test
    public void rootHasNoParent() {
        assertNull(R2Location.root().getParent());
        assertTrue(R2Location.root().isRoot());
    }

    @Test
    public void bucketRootParentIsAccountRoot() {
        R2Location bucketRoot = R2Location.bucketRoot("mp3");

        assertTrue(bucketRoot.isBucketRoot());
        assertEquals("mp3", bucketRoot.getDisplayName());
        assertEquals(R2Location.root(), bucketRoot.getParent());
    }

    @Test
    public void folderParentStepsUpOneLevel() {
        R2Location location = R2Location.folder("mp3", "videos/2024/");

        R2Location parent = location.getParent();

        assertEquals("mp3", parent.getBucket());
        assertEquals("videos/", parent.getPrefix());
    }

    @Test
    public void folderNormalizesMissingTrailingSlash() {
        R2Location location = R2Location.folder("mp3", "videos");

        assertEquals("videos/", location.getPrefix());
        assertFalse(location.isBucketRoot());
    }

    @Test
    public void folderDisplayNameUsesLastSegment() {
        assertEquals("2024", R2Location.folder("mp3", "videos/2024/").getDisplayName());
    }

    @Test
    public void pathIdDistinguishesLocations() {
        assertEquals("mp3/videos/",
                R2Location.folder("mp3", "videos").getPathId());
        assertEquals("mp3/", R2Location.bucketRoot("mp3").getPathId());
    }
}

