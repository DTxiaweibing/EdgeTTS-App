package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

public class ParallelTasksTest {

    @Test
    public void runAll_preservesSubmissionOrder() throws Exception {
        List<ParallelTasks.Task<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            final int value = i;
            tasks.add(() -> "v" + value);
        }

        List<String> results = ParallelTasks.runAll(tasks, 3);

        assertEquals(Arrays.asList("v0", "v1", "v2", "v3", "v4"), results);
    }

    @Test
    public void runAll_executesTasksConcurrently() throws Exception {
        final CyclicBarrier barrier = new CyclicBarrier(3);
        List<ParallelTasks.Task<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            tasks.add(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return Boolean.TRUE;
            });
        }

        List<Boolean> results = ParallelTasks.runAll(tasks, 3);

        assertEquals(3, results.size());
        for (Boolean result : results) assertTrue(result);
    }

    @Test
    public void runAll_unwrapsOriginalException() {
        List<ParallelTasks.Task<String>> tasks = new ArrayList<>();
        tasks.add(() -> {
            throw new IllegalArgumentException("boom");
        });

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ParallelTasks.runAll(tasks, 2));
        assertEquals("boom", error.getMessage());
    }

    @Test
    public void runAll_emptyTasksReturnsEmpty() throws Exception {
        assertTrue(ParallelTasks.runAll(new ArrayList<>(), 4).isEmpty());
        assertTrue(ParallelTasks.runAll(null, 4).isEmpty());
    }
}
