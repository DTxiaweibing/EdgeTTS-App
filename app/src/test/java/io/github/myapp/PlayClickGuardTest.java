package io.github.myapp;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlayClickGuardTest {
    @Test public void firstAcquireTrueThenDebouncedWithin400ms() {
        PlayClickGuard g = new PlayClickGuard();
        assertEquals(400, PlayClickGuard.DEBOUNCE_MS);
        assertTrue(g.tryAcquire(1000));
        assertFalse(g.tryAcquire(1001));
        assertFalse(g.tryAcquire(1399));
        assertTrue(g.tryAcquire(1400));
        assertTrue(g.tryAcquire(1800));
    }

    @Test public void resetAllowsImmediateAcquireAgain() {
        PlayClickGuard g = new PlayClickGuard();
        assertTrue(g.tryAcquire(1000));
        assertFalse(g.tryAcquire(1001));
        g.reset();
        assertTrue(g.tryAcquire(1001));
    }
}
