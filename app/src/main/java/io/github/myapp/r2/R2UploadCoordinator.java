package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 多文件顺序上传的纯 Java 状态机，便于单元测试。
 *
 * <p>同一时刻只上传队列里的一个文件：每个文件开始时进度归零；
 * 上传失败就停在当前项等待重试或取消，绝不跳到下一个文件。
 */
final class R2UploadCoordinator {

    /** 一个待上传项：展示名、目标对象键，以及交给 Starter 的不透明来源（通常是 Uri）。 */
    static final class UploadItem {
        final String displayName;
        final String objectKey;
        final Object source;

        UploadItem(String displayName, String objectKey, Object source) {
            this.displayName = displayName;
            this.objectKey = objectKey;
            this.source = source;
        }
    }

    /** 真正执行单个文件上传的入口。 */
    interface Starter {
        void start(UploadItem item, Callback callback);
    }

    /** 单次上传尝试的回调；Starter 可在任意线程调用，由调用方切主线程或同步测试。 */
    interface Callback {
        void onProgress(int percent);

        void onSuccess();

        void onFailure(String message);
    }

    /** 队列事件回调。 */
    interface Listener {
        void onItemStarted(UploadItem item, int index, int total);

        void onProgress(int percent);

        void onItemFinished(UploadItem item, int index, int total);

        void onItemFailed(UploadItem item, int index, int total, String message);

        void onAllFinished(int completed, int total);

        void onCancelled(int completed, int total);
    }

    enum State {
        IDLE, RUNNING, FAILED, COMPLETED, CANCELLED
    }

    private final List<UploadItem> items;
    private final Starter starter;
    private final Listener listener;
    private State state = State.IDLE;
    private int index = -1;
    private int completedCount = 0;
    private int percent = 0;
    private int attempt = 0;

    R2UploadCoordinator(List<UploadItem> items, Starter starter, Listener listener) {
        this.items = items == null
                ? Collections.<UploadItem>emptyList()
                : Collections.unmodifiableList(new ArrayList<UploadItem>(items));
        this.starter = starter;
        this.listener = listener;
    }

    State getState() {
        return state;
    }

    int getCurrentIndex() {
        return index;
    }

    int getProgress() {
        return percent;
    }

    int getCompletedCount() {
        return completedCount;
    }

    int getTotal() {
        return items.size();
    }

    /** 开始整个队列；仅在 IDLE 状态有效。空队列直接完成。 */
    void start() {
        if (state != State.IDLE) {
            return;
        }
        if (items.isEmpty()) {
            state = State.COMPLETED;
            notifyFinished();
            return;
        }
        startItem(0);
    }

    /** 重试失败项：进度归零并重新触发该项的 Starter。 */
    void retry() {
        if (state != State.FAILED) {
            return;
        }
        startItem(index);
    }

    /** 取消队列：之后到达的旧回调全部忽略。 */
    void cancel() {
        if (state == State.COMPLETED || state == State.CANCELLED) {
            return;
        }
        attempt++;
        state = State.CANCELLED;
        if (listener != null) {
            listener.onCancelled(completedCount, items.size());
        }
    }

    private void startItem(int targetIndex) {
        index = targetIndex;
        percent = 0;
        attempt++;
        state = State.RUNNING;
        final int token = attempt;
        UploadItem item = items.get(index);
        if (listener != null) {
            listener.onItemStarted(item, index, items.size());
            listener.onProgress(0);
        }
        try {
            starter.start(item, callbackFor(token));
        } catch (RuntimeException e) {
            String message = e.getMessage();
            handleFailure(token, message == null || message.trim().isEmpty()
                    ? "启动上传失败" : message);
        }
    }

    private Callback callbackFor(final int token) {
        return new Callback() {
            @Override
            public void onProgress(int value) {
                if (!isActive(token)) {
                    return;
                }
                percent = Math.max(0, Math.min(100, value));
                if (listener != null) {
                    listener.onProgress(percent);
                }
            }

            @Override
            public void onSuccess() {
                if (!isActive(token)) {
                    return;
                }
                percent = 100;
                if (listener != null) {
                    listener.onProgress(100);
                }
                completedCount++;
                if (listener != null) {
                    listener.onItemFinished(items.get(index), index, items.size());
                }
                advanceFrom(index);
            }

            @Override
            public void onFailure(String message) {
                handleFailure(token, message);
            }
        };
    }

    private boolean isActive(int token) {
        return state == State.RUNNING && token == attempt;
    }

    private void handleFailure(int token, String message) {
        if (!isActive(token)) {
            return;
        }
        state = State.FAILED;
        String reason = message == null || message.trim().isEmpty() ? "上传失败" : message;
        if (listener != null) {
            listener.onItemFailed(items.get(index), index, items.size(), reason);
        }
    }

    private void advanceFrom(int finishedIndex) {
        int next = finishedIndex + 1;
        if (next >= items.size()) {
            state = State.COMPLETED;
            notifyFinished();
        } else {
            startItem(next);
        }
    }

    private void notifyFinished() {
        if (listener != null) {
            listener.onAllFinished(completedCount, items.size());
        }
    }
}
