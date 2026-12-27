package io.github.myapp.r2;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 对象存储浏览逻辑：维护当前位置、加载目录、上传与删除编排。
 *
 * <p>界面在 {@link R2StorageActivity}，这里只做数据与后台调用，便于单独测试。
 */
final class R2Browser {

    /** 浏览器事件，全部在主线程回调。 */
    interface BrowserListener {
        void onLocationChanged(R2Location location);

        void onLoadingChanged(boolean isLoading);

        void onLoadFailed(String message);

        void onItemsLoaded(List<R2Item> items);
    }

    private R2Client client;
    /** 当前所在位置。 */
    private R2Location location = R2Location.root();
    private String continuationToken = "";
    private BrowserListener listener;
    private String lastError = "";
    /** 最近一次成功加载的条目，供新建文件夹做重名检查。 */
    private List<R2Item> loadedItems = Collections.emptyList();
    private R2Location loadedLocation = R2Location.root();

    /** 默认构造（无状态）；所有状态由调用方驱动。 */
    R2Browser() {
    }

    /**
     * 绑定事件监听。
     */
    void setListener(BrowserListener listener) {
        this.listener = listener;
    }

    /** 当前客户端；未连接时为 null。 */
    R2Client getClient() {
        return client;
    }

    /** 直接设置客户端（凭据对话框连接成功后用）。 */
    void setClient(R2Client client) {
        this.client = client;
    }

    /** 当前所在位置。 */
    R2Location getLocation() {
        return location;
    }

    /** 最近一次失败原因。 */
    String lastError() {
        return lastError;
    }

    /**
     * 用给定凭据连接并验证（列桶）；成功后回调 onSuccess，失败回调 onFailure。
     */
    void connect(final android.app.Activity activity, final R2Credentials credentials,
                 final Runnable onSuccess, final Runnable onFailure) {
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        R2Client c = new R2Client(credentials);
                        c.listBuckets();
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        client = new R2Client(credentials);
                        onSuccess.run();
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        lastError = describe(error);
                        onFailure.run();
                    }
                });
    }

    /** 回到账号根并加载桶列表。 */
    void loadRoot() {
        location = R2Location.root();
        continuationToken = "";
        navigateInternal(true);
    }

    /** 进入某个可进入的条目（存储桶或文件夹）。 */
    void navigateTo(R2Item item) {
        if (!item.isEnterable()) {
            return;
        }
        if (location.isRoot()) {
            location = R2Location.bucketRoot(item.getName());
        } else {
            location = R2Location.folder(location.getBucket(), item.getKey());
        }
        continuationToken = "";
        navigateInternal(true);
    }

    /** 返回上级；已在根返回 false。 */
    boolean goUp() {
        R2Location parent = location.getParent();
        if (parent == null) {
            return false;
        }
        location = parent;
        continuationToken = "";
        navigateInternal(true);
        return true;
    }

    /** 静默刷新当前目录（上传/删除后用）。 */
    void refreshSilently() {
        navigateInternal(false);
    }

    private void navigateInternal(final boolean showIndicator) {
        if (client == null) {
            return;
        }
        final R2Client active = client;
        final R2Location target = location;
        if (showIndicator && listener != null) {
            listener.onLoadingChanged(true);
        }
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<List<R2Item>>() {
                    @Override
                    public List<R2Item> run() {
                        if (target.isRoot()) {
                            return active.listBuckets();
                        }
                        return active.listObjects(target.getBucket(), target.getPrefix(), "")
                                .getItems();
                    }
                },
                new BackgroundExecutor.SuccessCallback<List<R2Item>>() {
                    @Override
                    public void onSuccess(List<R2Item> items) {
                        List<R2Item> safe = items == null
                                ? Collections.<R2Item>emptyList()
                                : new ArrayList<>(items);
                        loadedItems = Collections.unmodifiableList(safe);
                        loadedLocation = target;
                        if (listener == null) {
                            return;
                        }
                        listener.onLoadingChanged(false);
                        listener.onLocationChanged(target);
                        listener.onItemsLoaded(loadedItems);
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        lastError = describe(error);
                        if (listener == null) {
                            return;
                        }
                        listener.onLoadingChanged(false);
                        listener.onLoadFailed(lastError);
                    }
                });
    }

    /** 剪切的目标：记住来源桶、源 key 与名字，粘贴时移动到当前目录。 */
    static final class CutItem {
        final String bucket;
        final String key;
        final String name;
        final boolean isFolder;

        CutItem(String bucket, String key, String name, boolean isFolder) {
            this.bucket = bucket;
            this.key = key;
            this.name = name;
            this.isFolder = isFolder;
        }
    }

    /** 当前是否已剪切了某个对象；粘贴前用。 */
    private CutItem cut;

    /** 能否粘贴（已剪切过东西且客户端可用）。 */
    boolean hasCut() {
        return cut != null && client != null;
    }

    /** 记住要剪切的对象（只记录，不移动，粘贴时才动）。 */
    void setCut(R2Item item) {
        if (item == null || item.isDisk() || client == null) {
            return;
        }
        cut = new CutItem(location.getBucket(), item.getKey(), item.getName(), item.isFolder());
    }

    /** 取消剪切。 */
    void clearCut() {
        cut = null;
    }

    /**
     * 重命名当前目录里的文件或文件夹（同目录改名）。
     *
     * @param item    要改名的条目
     * @param newName 新名字（不含斜杠）
     * @param onDone  成功回调，主线程
     */
    void rename(final R2Item item, final String newName, final Runnable onDone) {
        if (client == null || item == null || newName == null) {
            return;
        }
        final R2Client active = client;
        final R2Location dir = location;
        final String trimmed = newName.trim();
        if (trimmed.isEmpty() || trimmed.indexOf('/') >= 0) {
            notifyError("名字不能为空，也不能包含 /");
            return;
        }
        if (trimmed.equals(item.getName())) {
            return;
        }
        if (listener != null) {
            listener.onLoadingChanged(true);
        }
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        if (item.isFolder()) {
                            active.moveFolder(dir.getBucket(), item.getKey(),
                                    dir.getBucket(), folderParent(item.getKey()) + trimmed + "/");
                        } else {
                            active.moveObject(dir.getBucket(), item.getKey(),
                                    dir.getBucket(), fileParent(item.getKey()) + trimmed);
                        }
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        notifyLoading(false);
                        refreshSilently();
                        if (onDone != null) {
                            onDone.run();
                        }
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        notifyLoading(false);
                        notifyError(describe(error));
                    }
                });
    }

    /**
     * 把剪切的对象移动到当前目录。
     */
    void paste(final Runnable onDone) {
        if (client == null || cut == null) {
            return;
        }
        final R2Client active = client;
        final CutItem pending = cut;
        final R2Location target = location;
        if (pending.bucket.equals(target.getBucket())
                && pending.isFolder && pending.key.equals(target.getPrefix())) {
            notifyError("不能把文件夹移动到它自己里面");
            return;
        }
        final String targetKey = pending.isFolder
                ? target.getPrefix() + pending.name + "/"
                : target.getPrefix() + pending.name;
        if (listener != null) {
            listener.onLoadingChanged(true);
        }
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        if (pending.isFolder) {
                            active.moveFolder(pending.bucket, pending.key,
                                    target.getBucket(), targetKey);
                        } else {
                            active.moveObject(pending.bucket, pending.key,
                                    target.getBucket(), targetKey);
                        }
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        cut = null;
                        notifyLoading(false);
                        refreshSilently();
                        if (onDone != null) {
                            onDone.run();
                        }
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        notifyLoading(false);
                        notifyError(describe(error));
                    }
                });
    }

    /** 文件所在的目录前缀：a/b/c.mp3 → a/b/（没有目录时为空串）。 */
    private static String fileParent(String key) {
        int slash = key.lastIndexOf('/');
        return slash < 0 ? "" : key.substring(0, slash + 1);
    }

    /** 文件夹所在的父目录前缀：a/b/ → a/（顶层时为空串）。 */
    private static String folderParent(String prefix) {
        String trimmed = prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix;
        int slash = trimmed.lastIndexOf('/');
        return slash < 0 ? "" : trimmed.substring(0, slash + 1);
    }

    private void notifyLoading(boolean loading) {
        if (listener != null) {
            listener.onLoadingChanged(loading);
        }
    }

    private void notifyError(String message) {
        lastError = message;
        if (listener != null) {
            listener.onLoadFailed(message);
        }
    }

    /** 删除文件或文件夹（递归删除该前缀下的全部对象）。 */
    void delete(final R2Item item) {
        if (client == null) {
            return;
        }
        final R2Client active = client;
        final R2Location target = location;
        if (listener != null) {
            listener.onLoadingChanged(true);
        }
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Integer>() {
                    @Override
                    public Integer run() {
                        if (item.isFolder()) {
                            return active.deleteFolder(target.getBucket(), item.getKey());
                        }
                        active.deleteObject(target.getBucket(), item.getKey());
                        return 1;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Integer>() {
                    @Override
                    public void onSuccess(Integer count) {
                        refreshSilently();
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        lastError = describe(error);
                        if (listener != null) {
                            listener.onLoadingChanged(false);
                            listener.onLoadFailed(lastError);
                        }
                    }
                });
    }

    /** 当前目录最近一次成功加载的条目；位置未对齐时返回空列表。 */
    List<R2Item> getItems() {
        if (!location.equals(loadedLocation)) {
            return Collections.emptyList();
        }
        return loadedItems;
    }

    /** 校验新建文件夹名：非空、无路径分隔符、不与当前目录已有条目重名。 */
    String validateFolderName(String rawName) {
        if (location.isRoot()) {
            return "请先进入存储桶再新建文件夹";
        }
        return R2FolderCreator.validateName(rawName, getItems());
    }

    /** 在当前目录新建文件夹（零字节对象）；成功后刷新当前目录。 */
    void createFolder(final String rawName, final R2FolderCreator.Listener listener) {
        if (client == null) {
            if (listener != null) {
                listener.onError("尚未连接对象存储");
            }
            return;
        }
        String error = validateFolderName(rawName);
        if (error != null) {
            if (listener != null) {
                listener.onError(error);
            }
            return;
        }
        final R2Client active = client;
        final R2Location dir = location;
        final String folderKey = R2FolderCreator.folderKey(dir.getPrefix(), rawName.trim());
        R2FolderCreator.createFolder(active, dir.getBucket(), folderKey,
                new R2FolderCreator.Listener() {
                    @Override
                    public void onCreated(String key) {
                        refreshSilently();
                        if (listener != null) {
                            listener.onCreated(key);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (listener != null) {
                            listener.onError(message);
                        }
                    }
                });
    }

    /** 上传到目标位置：先做 9GB 容量检查，再执行上传；完成后刷新当前目录。 */
    void upload(final R2Location target, final String objectKey, final File source,
                final R2Uploader.Listener listener) {
        upload(target, objectKey, source, null, listener);
    }

    /** 带进度的上传重载；进度 0..100 由 R2Uploader 切回主线程回调。 */
    void upload(final R2Location target, final String objectKey, final File source,
                final R2Uploader.ProgressListener progress,
                final R2Uploader.Listener listener) {
        if (client == null) {
            if (listener != null) {
                listener.onUploadError("尚未连接对象存储");
            }
            return;
        }
        R2Uploader.upload(client, target.getBucket(), objectKey, source, progress,
                new R2Uploader.Listener() {
                    @Override
                    public void onUploadFinished(String key) {
                        refreshSilently();
                        if (listener != null) {
                            listener.onUploadFinished(key);
                        }
                    }

                    @Override
                    public void onUploadError(String message) {
                        if (listener != null) {
                            listener.onUploadError(message);
                        }
                    }
                });
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "操作失败，请稍后重试";
        }
        return message;
    }
}
