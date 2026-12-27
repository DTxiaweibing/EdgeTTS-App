package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** 顺序上传状态机：每项进度归零、失败停在当前项、重试/取消忽略旧回调。 */
public class R2UploadCoordinatorTest {

    private static final class Recorder implements R2UploadCoordinator.Listener {
        final List<String> events = new ArrayList<>();
        final List<Integer> progress = new ArrayList<>();
        int startedCount;
        int failedCount;
        int allFinishedCompleted = -1;
        int allFinishedTotal = -1;
        int cancelledCompleted = -1;
        int cancelledTotal = -1;
        String lastFailure = "";

        @Override
        public void onItemStarted(R2UploadCoordinator.UploadItem item, int index, int total) {
            startedCount++;
            events.add("start:" + index + ":" + item.displayName);
        }

        @Override
        public void onProgress(int percent) {
            progress.add(percent);
        }

        @Override
        public void onItemFinished(R2UploadCoordinator.UploadItem item, int index, int total) {
            events.add("finish:" + index + ":" + item.displayName);
        }

        @Override
        public void onItemFailed(R2UploadCoordinator.UploadItem item, int index, int total,
                                 String message) {
            failedCount++;
            lastFailure = message;
            events.add("fail:" + index + ":" + message);
        }

        @Override
        public void onAllFinished(int completed, int total) {
            allFinishedCompleted = completed;
            allFinishedTotal = total;
            events.add("all:" + completed + "/" + total);
        }

        @Override
        public void onCancelled(int completed, int total) {
            cancelledCompleted = completed;
            cancelledTotal = total;
            events.add("cancel:" + completed + "/" + total);
        }
    }

    private static final class FakeStarter implements R2UploadCoordinator.Starter {
        final List<R2UploadCoordinator.UploadItem> started = new ArrayList<>();
        final List<R2UploadCoordinator.Callback> callbacks = new ArrayList<>();
        RuntimeException throwOnStart;

        @Override
        public void start(R2UploadCoordinator.UploadItem item,
                          R2UploadCoordinator.Callback callback) {
            started.add(item);
            callbacks.add(callback);
            if (throwOnStart != null) {
                throw throwOnStart;
            }
        }

        R2UploadCoordinator.Callback lastCallback() {
            return callbacks.get(callbacks.size() - 1);
        }
    }

    private static List<R2UploadCoordinator.UploadItem> twoItems() {
        return Arrays.asList(
                new R2UploadCoordinator.UploadItem("a.mp4", "dir/a.mp4", "uri-a"),
                new R2UploadCoordinator.UploadItem("b.mp4", "dir/b.mp4", "uri-b"));
    }

    @Test
    public void uploadsSequentiallyAndResetsProgressForNextItem() {
        FakeStarter starter = new FakeStarter();
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(twoItems(), starter, listener);

        coordinator.start();
        assertEquals(R2UploadCoordinator.State.RUNNING, coordinator.getState());
        assertEquals(1, starter.started.size());
        assertEquals("dir/a.mp4", starter.started.get(0).objectKey);
        assertEquals(Arrays.asList(0), listener.progress);

        starter.callbacks.get(0).onProgress(40);
        starter.callbacks.get(0).onProgress(150);
        starter.callbacks.get(0).onProgress(-5);
        assertEquals(0, coordinator.getProgress());
        assertEquals(Integer.valueOf(0), listener.progress.get(listener.progress.size() - 1));

        starter.callbacks.get(0).onProgress(75);
        assertEquals(75, coordinator.getProgress());
        starter.callbacks.get(0).onSuccess();

        assertEquals(2, starter.started.size());
        assertEquals(1, coordinator.getCurrentIndex());
        assertEquals(1, coordinator.getCompletedCount());
        assertEquals(0, coordinator.getProgress());
        assertEquals(Integer.valueOf(0), listener.progress.get(listener.progress.size() - 1));

        starter.callbacks.get(1).onProgress(30);
        assertEquals(30, coordinator.getProgress());
        starter.callbacks.get(1).onSuccess();

        assertEquals(R2UploadCoordinator.State.COMPLETED, coordinator.getState());
        assertEquals(2, coordinator.getCompletedCount());
        assertEquals(2, listener.allFinishedCompleted);
        assertEquals(2, listener.allFinishedTotal);
        assertEquals(Arrays.asList("start:0:a.mp4", "finish:0:a.mp4", "start:1:b.mp4",
                "finish:1:b.mp4", "all:2/2"), listener.events);
    }

    @Test
    public void failureStopsAtCurrentItemAndKeepsProgress() {
        FakeStarter starter = new FakeStarter();
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(twoItems(), starter, listener);

        coordinator.start();
        R2UploadCoordinator.Callback first = starter.callbacks.get(0);
        first.onProgress(35);
        first.onFailure("网络失败");

        assertEquals(R2UploadCoordinator.State.FAILED, coordinator.getState());
        assertEquals(0, coordinator.getCurrentIndex());
        assertEquals(35, coordinator.getProgress());
        assertEquals(1, starter.started.size());
        assertEquals(0, coordinator.getCompletedCount());
        assertEquals(1, listener.failedCount);
        assertEquals("网络失败", listener.lastFailure);

        first.onProgress(90);
        first.onSuccess();
        first.onFailure("重复失败");
        assertEquals(R2UploadCoordinator.State.FAILED, coordinator.getState());
        assertEquals(35, coordinator.getProgress());
        assertEquals(1, starter.started.size());
        assertEquals(1, listener.failedCount);
        assertEquals(0, coordinator.getCompletedCount());
    }

    @Test
    public void retryResetsProgressAndIgnoresOldAttemptCallbacks() {
        FakeStarter starter = new FakeStarter();
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(twoItems(), starter, listener);

        coordinator.start();
        R2UploadCoordinator.Callback old = starter.callbacks.get(0);
        old.onProgress(35);
        old.onFailure("网络失败");
        coordinator.retry();

        assertEquals(R2UploadCoordinator.State.RUNNING, coordinator.getState());
        assertEquals(2, starter.started.size());
        assertEquals(0, coordinator.getCurrentIndex());
        assertEquals(0, coordinator.getProgress());
        assertEquals(2, listener.startedCount);

        old.onProgress(88);
        old.onSuccess();
        old.onFailure("旧回调失败");
        assertEquals(R2UploadCoordinator.State.RUNNING, coordinator.getState());
        assertEquals(0, coordinator.getProgress());
        assertEquals(2, starter.started.size());
        assertEquals(1, listener.failedCount);

        R2UploadCoordinator.Callback retried = starter.callbacks.get(1);
        retried.onProgress(60);
        assertEquals(60, coordinator.getProgress());
        retried.onSuccess();
        assertEquals(3, starter.started.size());
        assertEquals(1, coordinator.getCurrentIndex());
        assertEquals(1, coordinator.getCompletedCount());
        assertEquals(R2UploadCoordinator.State.RUNNING, coordinator.getState());
    }

    @Test
    public void cancelIgnoresLateCallbacksAndNeverStartsNextItem() {
        FakeStarter starter = new FakeStarter();
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(twoItems(), starter, listener);

        coordinator.start();
        R2UploadCoordinator.Callback first = starter.callbacks.get(0);
        first.onProgress(20);
        coordinator.cancel();

        assertEquals(R2UploadCoordinator.State.CANCELLED, coordinator.getState());
        assertEquals(0, listener.cancelledCompleted);
        assertEquals(2, listener.cancelledTotal);

        first.onProgress(80);
        first.onSuccess();
        first.onFailure("已取消后的失败");
        assertEquals(R2UploadCoordinator.State.CANCELLED, coordinator.getState());
        assertEquals(1, starter.started.size());
        assertEquals(0, coordinator.getCompletedCount());
        assertEquals(20, coordinator.getProgress());

        coordinator.retry();
        coordinator.start();
        assertEquals(1, starter.started.size());
        assertEquals(R2UploadCoordinator.State.CANCELLED, coordinator.getState());
    }

    @Test
    public void emptyQueueCompletesImmediately() {
        FakeStarter starter = new FakeStarter();
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(new ArrayList<R2UploadCoordinator.UploadItem>(),
                        starter, listener);

        coordinator.start();

        assertEquals(R2UploadCoordinator.State.COMPLETED, coordinator.getState());
        assertEquals(0, listener.allFinishedCompleted);
        assertEquals(0, listener.allFinishedTotal);
        assertTrue(starter.started.isEmpty());
    }

    @Test
    public void starterExceptionMarksCurrentItemFailed() {
        FakeStarter starter = new FakeStarter();
        starter.throwOnStart = new RuntimeException("启动失败原因");
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(twoItems(), starter, listener);

        coordinator.start();

        assertEquals(R2UploadCoordinator.State.FAILED, coordinator.getState());
        assertEquals(0, coordinator.getCurrentIndex());
        assertEquals(0, coordinator.getProgress());
        assertEquals(1, listener.failedCount);
        assertEquals("启动失败原因", listener.lastFailure);
    }

    @Test
    public void blankFailureMessageUsesDefault() {
        FakeStarter starter = new FakeStarter();
        Recorder listener = new Recorder();
        R2UploadCoordinator coordinator =
                new R2UploadCoordinator(twoItems(), starter, listener);

        coordinator.start();
        starter.lastCallback().onFailure("   ");

        assertEquals(R2UploadCoordinator.State.FAILED, coordinator.getState());
        assertEquals("上传失败", listener.lastFailure);
    }
}
