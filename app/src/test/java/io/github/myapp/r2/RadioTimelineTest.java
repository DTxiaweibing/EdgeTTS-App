package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class RadioTimelineTest {

    private static PlaylistItem item(String key, int track, int durationSec) {
        return new PlaylistItem(key, track, durationSec);
    }

    private static List<PlaylistItem> list(PlaylistItem... items) {
        return Arrays.asList(items);
    }

    private static void assertResult(RadioTimeline.Result r, String key, int positionSec, int index) {
        assertNotNull(r);
        assertNotNull(r.getItem());
        assertEquals(key, r.getItem().getKey());
        assertEquals(positionSec, r.getPositionSec());
        assertEquals(index, r.getIndex());
    }

    @Test
    public void locate_emptyPlaylist_returnsNoItem() {
        RadioTimeline.Result r = RadioTimeline.locate(
                Collections.<PlaylistItem>emptyList(), 1000L, 1500L);

        assertNull(r.getItem());
        assertEquals(0, r.getPositionSec());
        assertEquals(-1, r.getIndex());
    }

    @Test
    public void locate_negativeElapsedClampsToZero() {
        List<PlaylistItem> playlist = list(item("A", 1, 100), item("B", 2, 200));

        RadioTimeline.Result r = RadioTimeline.locate(playlist, 1000L, 900L);

        assertResult(r, "A", 0, 0);
    }

    @Test
    public void locate_ignoresZeroDurationAndWrapsAcrossCycles() {
        List<PlaylistItem> withZero = list(
                item("A", 1, 100), item("zero", 2, 0), item("B", 3, 200));

        RadioTimeline.Result mid = RadioTimeline.locate(withZero, 1000L, 1500L);
        assertResult(mid, "B", 100, 2);

        List<PlaylistItem> playlist = list(item("A", 1, 100), item("B", 2, 200));
        RadioTimeline.Result wrapped = RadioTimeline.locate(playlist, 1000L, 1300L);
        assertResult(wrapped, "A", 0, 0);
    }

    @Test
    public void locate_allNonPositiveDurations_returnsNoItem() {
        List<PlaylistItem> playlist = list(
                item("zero", 1, 0), item("negative", 2, -10));

        RadioTimeline.Result r = RadioTimeline.locate(playlist, 1000L, 1500L);

        assertNull(r.getItem());
        assertEquals(0, r.getPositionSec());
        assertEquals(-1, r.getIndex());
    }

    @Test
    public void decide_firstGenerationOrOldStartNonPositive_usesUploadTime() {
        long t = 1798000000L;
        List<PlaylistItem> fresh = list(item("A", 1, 100));

        RadioTimeline.Anchor first = RadioTimeline.decide(
                Collections.<PlaylistItem>emptyList(), 0L, fresh, t, null);
        assertEquals(RadioTimeline.Mode.FIRST_OR_EMPTY, first.getMode());
        assertEquals(t, first.getStartTimestamp());
        assertFalse(first.requiresForceConfirm());

        RadioTimeline.Anchor negativeStart = RadioTimeline.decide(
                list(item("A", 1, 100)), -5L, fresh, t, null);
        assertEquals(RadioTimeline.Mode.FIRST_OR_EMPTY, negativeStart.getMode());
        assertEquals(t, negativeStart.getStartTimestamp());
    }

    @Test
    public void decide_oldPlaylistNoPlayableTracks_usesUploadTime() {
        long t = 1798000000L;
        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                list(item("zero", 1, 0)), 1000L, list(item("A", 1, 100)), t, null);

        assertEquals(RadioTimeline.Mode.FIRST_OR_EMPTY, anchor.getMode());
        assertEquals(t, anchor.getStartTimestamp());
        assertFalse(anchor.requiresForceConfirm());
    }

    @Test
    public void decide_unchangedNormalizedPlaylist_keepsOldStart() {
        List<PlaylistItem> oldRaw = list(
                item("B", 2, 200), item("A", 1, 100), item("A", 1, 100));
        List<PlaylistItem> newRaw = list(item("B", 2, 200), item("A", 1, 100));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldRaw, 1000L, newRaw, 1798000000L, null);

        assertEquals(RadioTimeline.Mode.UNCHANGED, anchor.getMode());
        assertEquals(1000L, anchor.getStartTimestamp());
        assertNull(anchor.getNextItem());
        assertFalse(anchor.requiresForceConfirm());
    }

    @Test
    public void decide_currentTrackKeptAfterInsertingBefore_reanchorsSamePosition() {
        List<PlaylistItem> oldPlaylist = list(
                item("A", 1, 100), item("B", 2, 200), item("C", 3, 300));
        List<PlaylistItem> newPlaylist = list(
                item("X", 1, 50), item("A", 2, 100), item("B", 3, 200));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1040L, null);

        assertEquals(RadioTimeline.Mode.KEEP_CURRENT, anchor.getMode());
        assertEquals(950L, anchor.getStartTimestamp());
        assertFalse(anchor.requiresForceConfirm());
        assertEquals("A", anchor.getCurrentItem().getKey());
        assertEquals(40, anchor.getCurrentPositionSec());
        assertEquals(60, anchor.getCurrentRemainingSec());
        assertResult(RadioTimeline.locate(newPlaylist, anchor.getStartTimestamp(), 1040L),
                "A", 40, 1);
    }

    @Test
    public void decide_currentTrackKeptAfterRemovingAfter_staysAnchored() {
        List<PlaylistItem> oldPlaylist = list(
                item("A", 1, 100), item("B", 2, 200), item("C", 3, 300));
        List<PlaylistItem> newPlaylist = list(item("A", 1, 100));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1080L, null);

        assertEquals(RadioTimeline.Mode.KEEP_CURRENT, anchor.getMode());
        assertEquals(1000L, anchor.getStartTimestamp());
        assertFalse(anchor.requiresForceConfirm());
        assertResult(RadioTimeline.locate(newPlaylist, anchor.getStartTimestamp(), 1080L),
                "A", 80, 0);
    }

    @Test
    public void decide_currentRemoved_requiresForceAndSelectsRingSuccessor() {
        List<PlaylistItem> oldPlaylist = list(
                item("A", 1, 100), item("B", 2, 200), item("C", 3, 300));
        List<PlaylistItem> newPlaylist = list(
                item("B", 1, 200), item("C", 2, 300));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1080L, null);

        assertEquals(RadioTimeline.Mode.FORCE_REQUIRED, anchor.getMode());
        assertEquals(0L, anchor.getStartTimestamp());
        assertTrue(anchor.requiresForceConfirm());
        assertEquals("A", anchor.getCurrentItem().getKey());
        assertEquals(80, anchor.getCurrentPositionSec());
        assertEquals(20, anchor.getCurrentRemainingSec());
        assertNotNull(anchor.getNextItem());
        assertEquals("B", anchor.getNextItem().getKey());
    }

    @Test
    public void decide_forceConfirmedFileMatchingCurrent_appliesSwitchAtNextZero() {
        List<PlaylistItem> oldPlaylist = list(
                item("A", 1, 100), item("B", 2, 200), item("C", 3, 300));
        List<PlaylistItem> newPlaylist = list(
                item("B", 1, 200), item("C", 2, 300));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1080L, "A");

        assertEquals(RadioTimeline.Mode.FORCE_APPLIED, anchor.getMode());
        assertEquals(1080L, anchor.getStartTimestamp());
        assertFalse(anchor.requiresForceConfirm());
        assertEquals("B", anchor.getNextItem().getKey());
        assertResult(RadioTimeline.locate(newPlaylist, anchor.getStartTimestamp(), 1080L),
                "B", 0, 0);
    }

    @Test
    public void decide_forceConfirmedFileDifferentFromCurrent_requiresNewConfirm() {
        List<PlaylistItem> oldPlaylist = list(
                item("A", 1, 100), item("B", 2, 200), item("C", 3, 300));
        List<PlaylistItem> newPlaylist = list(item("C", 1, 300));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1120L, "A");

        assertEquals(RadioTimeline.Mode.FORCE_REQUIRED, anchor.getMode());
        assertEquals(0L, anchor.getStartTimestamp());
        assertTrue(anchor.requiresForceConfirm());
        assertEquals("B", anchor.getCurrentItem().getKey());
        assertEquals(20, anchor.getCurrentPositionSec());
        assertEquals(180, anchor.getCurrentRemainingSec());
        assertEquals("C", anchor.getNextItem().getKey());
    }

    @Test
    public void decide_currentRemovedWithoutSuccessorInOldOrder_fallsBackFirstNewPlayable() {
        List<PlaylistItem> oldPlaylist = list(item("A", 1, 100), item("B", 2, 200));
        List<PlaylistItem> newPlaylist = list(
                item("Z", 1, 0), item("C", 2, 100), item("D", 3, 200));

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1080L, null);

        assertEquals(RadioTimeline.Mode.FORCE_REQUIRED, anchor.getMode());
        assertEquals(0L, anchor.getStartTimestamp());
        assertTrue(anchor.requiresForceConfirm());
        assertEquals("A", anchor.getCurrentItem().getKey());
        assertEquals(80, anchor.getCurrentPositionSec());
        assertEquals(20, anchor.getCurrentRemainingSec());
        assertEquals("C", anchor.getNextItem().getKey());
    }

    @Test
    public void decide_currentDurationNotGreaterThanPosition_requiresForce() {
        List<PlaylistItem> oldPlaylist = list(item("A", 1, 100), item("B", 2, 200));
        List<PlaylistItem> newPlaylist = list(item("A", 1, 80), item("B", 2, 200));

        RadioTimeline.Anchor required = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1080L, null);
        assertEquals(RadioTimeline.Mode.FORCE_REQUIRED, required.getMode());
        assertEquals(0L, required.getStartTimestamp());
        assertTrue(required.requiresForceConfirm());
        assertEquals("A", required.getCurrentItem().getKey());
        assertEquals("B", required.getNextItem().getKey());

        RadioTimeline.Anchor applied = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, 1080L, "A");
        assertEquals(RadioTimeline.Mode.FORCE_APPLIED, applied.getMode());
        assertEquals(1000L, applied.getStartTimestamp());
        assertFalse(applied.requiresForceConfirm());
        assertEquals("B", applied.getNextItem().getKey());
        assertResult(RadioTimeline.locate(newPlaylist, applied.getStartTimestamp(), 1080L),
                "B", 0, 1);
    }

    @Test
    public void decide_forceAnchorLocateAtUploadTimeEqualsNextZeroCrossCycle() {
        List<PlaylistItem> oldPlaylist = list(
                item("A", 1, 100), item("B", 2, 200), item("C", 3, 300));
        List<PlaylistItem> newPlaylist = list(
                item("X", 1, 50), item("B", 2, 200), item("C", 3, 300));
        long t = 1080L;

        RadioTimeline.Anchor anchor = RadioTimeline.decide(
                oldPlaylist, 1000L, newPlaylist, t, "A");

        assertEquals(RadioTimeline.Mode.FORCE_APPLIED, anchor.getMode());
        assertEquals(1030L, anchor.getStartTimestamp());
        assertEquals("B", anchor.getNextItem().getKey());
        RadioTimeline.Result atUpload = RadioTimeline.locate(
                newPlaylist, anchor.getStartTimestamp(), t);
        assertResult(atUpload, "B", 0, 1);

        long total = 50L + 200L + 300L;
        RadioTimeline.Result later = RadioTimeline.locate(
                newPlaylist, anchor.getStartTimestamp(), t + total * 2 + 5);
        assertResult(later, "B", 5, 1);
    }
}
