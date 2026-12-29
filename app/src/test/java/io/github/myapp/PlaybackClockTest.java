package io.github.myapp;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PlaybackClockTest {

    @Test
    public void holdsZeroUntilPlaybackPositionMoves() {
        PlaybackClock clock = new PlaybackClock();
        assertEquals(0L, clock.estimate(0, 1000));
        assertEquals(0L, clock.estimate(0, 1100));
        assertEquals(20L, clock.estimate(20, 1150));
    }

    @Test
    public void interpolatesBetweenCoarseMediaPlayerSamples() {
        PlaybackClock clock = new PlaybackClock();
        assertEquals(20L, clock.estimate(20, 0));
        assertEquals(60L, clock.estimate(20, 40));
        assertEquals(100L, clock.estimate(20, 80));
        assertEquals(120L, clock.estimate(120, 100));
        assertEquals(160L, clock.estimate(120, 140));
    }

    @Test
    public void capsExtrapolationDuringStall() {
        PlaybackClock clock = new PlaybackClock();
        assertEquals(100L, clock.estimate(100, 0));
        assertEquals(300L, clock.estimate(100, 1000));
        assertEquals(300L, clock.estimate(100, 1200));
    }

    @Test
    public void resetsOnBackwardSeek() {
        PlaybackClock clock = new PlaybackClock();
        assertEquals(5000L, clock.estimate(5000, 0));
        assertEquals(1000L, clock.estimate(1000, 100));
        assertEquals(1040L, clock.estimate(1000, 140));
    }

    @Test
    public void outputNeverMovesBackwardOnSmallJitter() {
        PlaybackClock clock = new PlaybackClock();
        clock.estimate(1000, 0);
        long before = clock.estimate(1000, 80);
        long after = clock.estimate(980, 120);
        assertTrue(after >= before);
    }
}
