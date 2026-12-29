package io.github.myapp;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WorkshopVoicesTest {

    @Test
    public void containsAllFifteenUniqueWorkshopVoices() {
        List<WorkshopVoices.Voice> all = WorkshopVoices.all();
        assertEquals(15, all.size());
        Set<String> names = new HashSet<String>();
        for (WorkshopVoices.Voice v : all) {
            assertNotNull(v.shortName);
            assertNotNull(v.displayName);
            assertTrue(names.add(v.shortName));
            assertTrue(WorkshopVoices.isWorkshopVoice(v.shortName));
        }
        assertFalse(WorkshopVoices.isWorkshopVoice("zh-CN-XiaoxiaoNeural"));
        assertFalse(WorkshopVoices.isWorkshopVoice(null));
    }

    @Test
    public void labelShowsChineseNameGenderAndWorkshopMarker() {
        String label = WorkshopVoices.labelFor("zh-CN-YunfengNeural");
        assertNotNull(label);
        assertTrue(label.startsWith("云枫 · "));
        assertTrue(label.contains("男声"));
        assertTrue(label.contains("工坊"));
        assertNull(WorkshopVoices.labelFor("zh-CN-NotAVoiceNeural"));
    }

    @Test
    public void workshopVoiceForcesLaoxiaRouteEvenWhenDirectSelected() {
        assertTrue(WorkshopVoices.shouldUseLaoxia(false, "zh-CN-YunfengNeural"));
        assertTrue(WorkshopVoices.shouldUseLaoxia(true, "zh-CN-XiaoxiaoNeural"));
        assertFalse(WorkshopVoices.shouldUseLaoxia(false, "zh-CN-XiaoxiaoNeural"));
        assertFalse(WorkshopVoices.shouldUseLaoxia(false, null));
    }

    @Test
    public void insertsAfterAnchorWithoutDuplicates() {
        List<String> names = new ArrayList<String>(Arrays.asList(
            "zh-CN-XiaoxiaoNeural",
            "zh-CN-YunyangNeural",
            "zh-TW-HsiaoChenNeural"));
        List<String> labels = new ArrayList<String>(Arrays.asList("晓晓", "云扬", "晓辰"));

        WorkshopVoices.insertAfterAnchor(names, labels, "zh-CN-YunyangNeural");

        assertEquals(18, names.size());
        assertEquals(names.size(), labels.size());
        assertEquals("zh-CN-YunyangNeural", names.get(1));
        assertEquals("zh-CN-XiaochenNeural", names.get(2));
        assertEquals("zh-TW-HsiaoChenNeural", names.get(names.size() - 1));

        WorkshopVoices.insertAfterAnchor(names, labels, "zh-CN-YunyangNeural");
        assertEquals(18, names.size());
        assertEquals(names.size(), labels.size());
    }
}
