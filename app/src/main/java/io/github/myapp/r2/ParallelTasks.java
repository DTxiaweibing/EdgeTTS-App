package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/** 并行执行一组互不依赖的后台任务，结果按提交顺序返回。 */
final class ParallelTasks {

    interface Task<T> {
        T call() throws Exception;
    }

    private ParallelTasks() {
    }

    static <T> List<T> runAll(List<Task<T>> tasks, int maxThreads) throws Exception {
        if (tasks == null || tasks.isEmpty()) return new ArrayList<>();
        if (tasks.size() == 1 || maxThreads <= 1) return runSequential(tasks);
        ExecutorService pool = Executors.newFixedThreadPool(
                Math.min(maxThreads, tasks.size()), daemonThreads());
        try {
            List<Future<T>> futures = new ArrayList<>(tasks.size());
            for (final Task<T> task : tasks) {
                futures.add(pool.submit(new Callable<T>() {
                    @Override
                    public T call() throws Exception {
                        return task.call();
                    }
                }));
            }
            return awaitAll(futures);
        } finally {
            pool.shutdownNow();
        }
    }

    private static <T> List<T> runSequential(List<Task<T>> tasks) throws Exception {
        List<T> results = new ArrayList<>(tasks.size());
        for (Task<T> task : tasks) results.add(task.call());
        return results;
    }

    private static <T> List<T> awaitAll(List<Future<T>> futures) throws Exception {
        List<T> results = new ArrayList<>(futures.size());
        for (Future<T> future : futures) results.add(await(future));
        return results;
    }

    private static <T> T await(Future<T> future) throws Exception {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并行任务被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException(cause);
        }
    }

    private static ThreadFactory daemonThreads() {
        return new ThreadFactory() {
            private final AtomicInteger index = new AtomicInteger(1);

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "radio-task-" + index.getAndIncrement());
                thread.setDaemon(true);
                return thread;
            }
        };
    }
}
