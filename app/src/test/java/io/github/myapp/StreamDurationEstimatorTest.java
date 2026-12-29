package io.github.myapp;

import org.junit.Test;
import static org.junit.Assert.*;

public class StreamDurationEstimatorTest {
    @Test public void bytesToMsUsesCbr6000BytesPerSecond() {
        assertEquals(21600L, StreamDurationEstimator.bytesToMs(129600));
        assertEquals(1000L, StreamDurationEstimator.bytesToMs(6000));
    }

    @Test public void currentSegmentUsesMaxOfBytesAndWordEnd() {
        StreamDurationEstimator e = new StreamDurationEstimator();
        e.onAudioBytes(1200); assertEquals(200L, e.estimatedTotalMs());
        e.onWordEnd(650L); assertEquals(650L, e.estimatedTotalMs());
        e.onAudioBytes(4800); assertEquals(1000L, e.estimatedTotalMs());
    }

    @Test public void segmentsAccumulateAndFinishKeepsCompleted() {
        StreamDurationEstimator e = new StreamDurationEstimator();
        e.onAudioBytes(6000); e.onSegmentDone();
        e.onAudioBytes(900); assertEquals(1150L, e.estimatedTotalMs());
        e.onWordEnd(400L); assertEquals(1400L, e.estimatedTotalMs());
        e.onSegmentDone(); assertEquals(1400L, e.estimatedTotalMs());
        assertEquals(1400L, e.completedMs());
        // 单调不回退
        e.onAudioBytes(10); assertTrue(e.estimatedTotalMs() >= 1400L);
    }
}
