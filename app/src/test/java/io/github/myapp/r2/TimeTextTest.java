package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TimeTextTest {

    @Test
    public void formatsReadableTimeAndRoundTripsToEpoch() {
        long epoch = 1798113600L;
        String text = TimeText.format(epoch);
        assertTrue(text.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
        assertEquals(Long.valueOf(epoch), TimeText.parse(text));
    }

    @Test
    public void acceptsRawTimestampAndShortMinuteFormat() {
        assertEquals(Long.valueOf(1798113600L), TimeText.parse("1798113600"));
        assertEquals(Long.valueOf(1798113600L), TimeText.parse(" 1798113600 "));
        assertEquals(TimeText.parse("2026-12-24 20:00:00"), TimeText.parse("2026-12-24 20:00"));
        assertEquals(TimeText.parse("2026-12-24 20:00:00"), TimeText.parse("2026/12/24 20:00:00"));
    }

    @Test
    public void rejectsGarbage() {
        assertNull(TimeText.parse(null));
        assertNull(TimeText.parse(""));
        assertNull(TimeText.parse("abc"));
        assertNull(TimeText.parse("2026-13-40 99:99:99"));
    }
}
