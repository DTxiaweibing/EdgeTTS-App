package io.github.myapp;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TaggedMapTest {

    @Test
    public void deletesBothSidecarFormsButKeepsMp3() throws Exception {
        File dir = Files.createTempDirectory("taggedmap-test").toFile();
        File mp3 = new File(dir, "song.mp3");
        Files.write(mp3.toPath(), new byte[]{1, 2, 3});
        File hidden = new File(dir, ".song.ttsmap");
        File legacy = new File(dir, "song.mp3.ttsmap");
        Files.write(hidden.toPath(), "hidden".getBytes(StandardCharsets.UTF_8));
        Files.write(legacy.toPath(), "legacy".getBytes(StandardCharsets.UTF_8));

        TaggedMap.deleteSidecars(mp3.getAbsolutePath());

        assertFalse(hidden.exists());
        assertFalse(legacy.exists());
        assertTrue(mp3.exists());

        mp3.delete();
        dir.delete();
    }

    @Test
    public void handlesNullAndMissingPath() {
        TaggedMap.deleteSidecars(null);
        String missing = new File(System.getProperty("java.io.tmpdir"),
            "no-such-mp3-for-taggedmap-test.mp3").getAbsolutePath();
        TaggedMap.deleteSidecars(missing);
    }
}
