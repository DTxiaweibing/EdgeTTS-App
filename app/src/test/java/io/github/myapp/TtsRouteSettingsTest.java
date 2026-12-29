package io.github.myapp;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TtsRouteSettingsTest {

    @Test
    public void pitchClampsToSupportedRange() {
        assertEquals(-50, TtsRouteSettings.clampPitch(-999));
        assertEquals(-50, TtsRouteSettings.clampPitch(-50));
        assertEquals(0, TtsRouteSettings.clampPitch(0));
        assertEquals(50, TtsRouteSettings.clampPitch(50));
        assertEquals(50, TtsRouteSettings.clampPitch(999));
    }

    @Test
    public void pitchLabelShowsSign() {
        assertEquals("-10Hz", TtsRouteSettings.formatPitch(-10));
        assertEquals("0Hz", TtsRouteSettings.formatPitch(0));
        assertEquals("+10Hz", TtsRouteSettings.formatPitch(10));
        assertEquals("+50Hz", TtsRouteSettings.formatPitch(80));
    }

    @Test
    public void stylesAreAlignedAndUnique() {
        assertEquals(11, TtsRouteSettings.STYLE_IDS.length);
        assertEquals(TtsRouteSettings.STYLE_IDS.length, TtsRouteSettings.STYLE_LABELS.length);
        Set<String> seen = new HashSet<String>();
        for (String id : TtsRouteSettings.STYLE_IDS) {
            assertTrue(seen.add(id));
            assertTrue(TtsRouteSettings.isValidStyle(id));
        }
        assertFalse(TtsRouteSettings.isValidStyle(null));
        assertFalse(TtsRouteSettings.isValidStyle("unknown"));
    }

    @Test
    public void styleLookupAndLabel() {
        assertEquals(0, TtsRouteSettings.indexOfStyle("general"));
        assertEquals(7, TtsRouteSettings.indexOfStyle("cheerful"));
        assertEquals(-1, TtsRouteSettings.indexOfStyle(null));
        assertEquals("愉快欢乐", TtsRouteSettings.styleLabel("cheerful"));
        assertEquals("通用", TtsRouteSettings.styleLabel("not-a-style"));
    }

    @Test
    public void laoxiaChunkSizeIs1500() {
        assertEquals(1500, TtsRouteSettings.LAOXIA_CHUNK_SIZE);
    }
}
