package io.github.myapp;

import org.junit.Test;
import static org.junit.Assert.*;

public class StreamingStateMachineTest {

    @Test public void initialStateIsNoneIdle() {
        StreamingStateMachine m = new StreamingStateMachine();
        assertEquals(AudioState.NONE, m.audioState());
        assertEquals(StreamState.IDLE, m.streamState());
        assertFalse(m.canExport());
    }

    @Test public void canExportOnlyForGeneratedOrStreamCached() {
        StreamingStateMachine m = new StreamingStateMachine();
        assertFalse(m.canExport());
        m.onSynthesizeStart();
        assertEquals(AudioState.GENERATING, m.audioState());
        assertFalse(m.canExport());
        m.onSynthesizeDone(true);
        assertEquals(AudioState.GENERATED, m.audioState());
        assertTrue(m.canExport());
        m.onCleared();
        assertEquals(AudioState.NONE, m.audioState());
        assertFalse(m.canExport());
        m.onImport();
        assertEquals(AudioState.GENERATED, m.audioState());
        assertTrue(m.canExport());
    }

    @Test public void synthesizeFailureReturnsToNone() {
        StreamingStateMachine m = new StreamingStateMachine();
        m.onSynthesizeStart();
        m.onSynthesizeDone(false);
        assertEquals(AudioState.NONE, m.audioState());
        assertFalse(m.canExport());
    }

    @Test public void canStreamNowRejectsEachFalseConditionAlone() {
        StreamingStateMachine m = new StreamingStateMachine();
        assertTrue(m.canStreamNow(false, false, false, false, false));
        assertFalse(m.canStreamNow(true, false, false, false, false));
        assertFalse(m.canStreamNow(false, true, false, false, false));
        assertFalse(m.canStreamNow(false, false, true, false, false));
        assertFalse(m.canStreamNow(false, false, false, true, false));
        assertFalse(m.canStreamNow(false, false, false, false, true));
        m.onImport();
        assertFalse(m.canStreamNow(false, false, false, false, false));
    }

    @Test public void fullStreamChainEndsInStreamCached() {
        StreamingStateMachine m = new StreamingStateMachine();
        m.markConnecting();
        assertEquals(AudioState.STREAMING, m.audioState());
        assertEquals(StreamState.CONNECTING, m.streamState());
        m.markReceiving();
        assertEquals(StreamState.RECEIVING, m.streamState());
        m.markReceivingDone();
        assertEquals(StreamState.RECEIVING_DONE, m.streamState());
        m.markPostProcessing();
        assertEquals(StreamState.POST_PROCESSING, m.streamState());
        assertFalse(m.canExport());
        m.markCompleted();
        assertEquals(StreamState.COMPLETED, m.streamState());
        assertEquals(AudioState.STREAM_CACHED, m.audioState());
        assertTrue(m.canExport());
    }

    @Test public void cancelBeforeReceivingDoneGoesToNone() {
        StreamingStateMachine m = new StreamingStateMachine();
        m.markConnecting();
        m.markReceiving();
        m.markCancelled(false);
        assertEquals(StreamState.CANCELLED, m.streamState());
        assertEquals(AudioState.NONE, m.audioState());
        assertFalse(m.canExport());
    }

    @Test public void cancelAfterReceivedKeepsCache() {
        StreamingStateMachine m = new StreamingStateMachine();
        m.markConnecting();
        m.markReceiving();
        m.markReceivingDone();
        m.markCancelled(true);
        assertEquals(StreamState.CANCELLED, m.streamState());
        assertEquals(AudioState.STREAM_CACHED, m.audioState());
        assertTrue(m.canExport());

        StreamingStateMachine m2 = new StreamingStateMachine();
        m2.markConnecting();
        m2.markReceiving();
        m2.markReceivingDone();
        m2.markPostProcessing();
        m2.markCancelled(true);
        assertEquals(StreamState.CANCELLED, m2.streamState());
        assertEquals(AudioState.STREAM_CACHED, m2.audioState());
    }

    @Test public void failureReturnsToNone() {
        StreamingStateMachine m = new StreamingStateMachine();
        m.markConnecting();
        m.markReceiving();
        m.markFailed();
        assertEquals(StreamState.FAILED, m.streamState());
        assertEquals(AudioState.NONE, m.audioState());

        StreamingStateMachine m2 = new StreamingStateMachine();
        m2.markConnecting();
        m2.markReceiving();
        m2.markReceivingDone();
        m2.markPostProcessing();
        m2.markFailed();
        assertEquals(StreamState.FAILED, m2.streamState());
        assertEquals(AudioState.NONE, m2.audioState());
    }

    @Test public void illegalTransitionsThrow() {
        StreamingStateMachine m = new StreamingStateMachine();
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markReceiving(); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markCompleted(); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markCancelled(false); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markFailed(); }
        });
    }

    @Test public void outOfOrderStreamTransitionsThrow() {
        final StreamingStateMachine m = new StreamingStateMachine();
        m.markConnecting();
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markReceivingDone(); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markPostProcessing(); }
        });
        m.markReceiving();
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markConnecting(); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markCompleted(); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markCancelled(true); }
        });
        m.markReceivingDone();
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markCompleted(); }
        });
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.markFailed(); }
        });
    }

    @Test public void synthesizeInvalidTransitionsThrow() {
        final StreamingStateMachine m = new StreamingStateMachine();
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.onSynthesizeDone(true); }
        });
        m.onSynthesizeStart();
        assertThrows(IllegalStateException.class, new org.junit.function.ThrowingRunnable() {
            @Override public void run() { m.onSynthesizeStart(); }
        });
    }

    @Test public void terminalStatesCanStartNewStream() {
        StreamingStateMachine m = new StreamingStateMachine();
        m.markConnecting();
        m.markCancelled(false);
        m.markConnecting();
        assertEquals(StreamState.CONNECTING, m.streamState());
        assertEquals(AudioState.STREAMING, m.audioState());

        StreamingStateMachine done = new StreamingStateMachine();
        done.markConnecting();
        done.markReceiving();
        done.markReceivingDone();
        done.markPostProcessing();
        done.markCompleted();
        done.onCleared();
        done.markConnecting();
        assertEquals(StreamState.CONNECTING, done.streamState());
    }
}
