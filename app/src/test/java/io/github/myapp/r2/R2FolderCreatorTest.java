package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** 新建文件夹的纯逻辑校验：名称合法性与目录键拼接。 */
public class R2FolderCreatorTest {

    private static List<R2Item> existing() {
        return Arrays.asList(
                new R2Item("视频", "视频/", R2Item.Kind.FOLDER, 0L, ""),
                new R2Item("a.mp3", "a.mp3", R2Item.Kind.FILE, 10L, ""));
    }

    @Test
    public void rejectsEmptyAndBlankNames() {
        assertNotNull(R2FolderCreator.validateName(null, existing()));
        assertNotNull(R2FolderCreator.validateName("", existing()));
        assertNotNull(R2FolderCreator.validateName("   ", existing()));
    }

    @Test
    public void rejectsSlashBackslashAndDotNames() {
        assertNotNull(R2FolderCreator.validateName("a/b", existing()));
        assertNotNull(R2FolderCreator.validateName("a\\b", existing()));
        assertNotNull(R2FolderCreator.validateName(".", existing()));
        assertNotNull(R2FolderCreator.validateName("..", existing()));
        assertTrue(R2FolderCreator.validateName("a/b", existing()).contains("/"));
    }

    @Test
    public void rejectsNameConflictingWithExistingFolderOrFile() {
        assertNotNull(R2FolderCreator.validateName("视频", existing()));
        assertNotNull(R2FolderCreator.validateName("a.mp3", existing()));
        assertNotNull(R2FolderCreator.validateName(" 视频 ", existing()));
    }

    @Test
    public void acceptsNewNameAfterTrim() {
        assertNull(R2FolderCreator.validateName("  新文件夹  ", existing()));
        assertNull(R2FolderCreator.validateName("新文件夹", null));
    }

    @Test
    public void buildsFolderKeyAtBucketRootAndNestedFolder() {
        assertEquals("新文件夹/", R2FolderCreator.folderKey("", "新文件夹"));
        assertEquals("新文件夹/", R2FolderCreator.folderKey(null, "新文件夹"));
        assertEquals("a/b/新文件夹/", R2FolderCreator.folderKey("a/b/", "新文件夹"));
    }
}
