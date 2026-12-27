package io.github.myapp.r2;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 后台线程执行器：网络与磁盘操作在这里跑，结果回到主线程。
 *
 * <p>整个应用共用一个线程池，避免每次请求都新建线程。
 */
public final class BackgroundExecutor {

    /** 任务在后台线程执行，完成后在主线程回调。 */
    public interface Task<T> {
        /**
         * 后台执行的任务体。
         *
         * @return 结果，会被送到主线程
         * @throws Exception 失败时由执行器转成错误回调
         */
        T run() throws Exception;
    }

    /** 成功回调。 */
    public interface SuccessCallback<T> {
        void onSuccess(T result);
    }

    /** 失败回调。 */
    public interface FailureCallback {
        void onFailure(Exception error);
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private BackgroundExecutor() {
    }

    /**
     * 在后台线程执行任务，并在主线程交付结果。
     *
     * @param task      任务体
     * @param onSuccess 成功回调，在主线程执行
     * @param onFailure 失败回调，在主线程执行
     * @param <T>       结果类型
     */
    public static <T> void run(Task<T> task, SuccessCallback<T> onSuccess,
                               FailureCallback onFailure) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final T result = task.run();
                    MAIN_HANDLER.post(new Runnable() {
                        @Override
                        public void run() {
                            onSuccess.onSuccess(result);
                        }
                    });
                } catch (final Exception error) {
                    MAIN_HANDLER.post(new Runnable() {
                        @Override
                        public void run() {
                            onFailure.onFailure(error);
                        }
                    });
                }
            }
        });
    }

    /** 把一段回调投递回主线程执行（后台任务汇报进度时用）。 */
    public static void post(Runnable action) {
        if (action != null) {
            MAIN_HANDLER.post(action);
        }
    }
}
