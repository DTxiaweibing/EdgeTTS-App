package io.github.myapp.r2;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.github.myapp.R;

/**
 * R2 页面「上传文件 / 新建文件夹」交互控制。
 *
 * <p>多选后逐项懒复制到唯一临时文件并顺序上传；进度条确定显示当前文件 0..100；
 * 失败停在当前项并弹重试/取消，不自动跳到下一个文件。
 */
final class R2UploadController implements R2UploadCoordinator.Listener {

    static final int REQUEST_PICK_UPLOAD = 1001;

    private final Activity activity;
    private final R2Browser browser;
    private final ProgressBar progressBar;
    private final TextView tvStatus;
    private R2UploadCoordinator coordinator;
    private File activeTempFile;
    private int tempSequence;
    private long batchNonce = System.currentTimeMillis();
    /** 当前批次的令牌；取消或新批次后，旧批次迟到的复制结果直接丢弃。 */
    private long activeBatchToken;

    R2UploadController(Activity activity, R2Browser browser,
                       ProgressBar progressBar, TextView tvStatus) {
        this.activity = activity;
        this.browser = browser;
        this.progressBar = progressBar;
        this.tvStatus = tvStatus;
    }

    /** 桶内加号菜单：上传文件 / 新建文件夹。 */
    void showAddMenu() {
        String[] actions = new String[]{"上传文件", "新建文件夹"};
        new AlertDialog.Builder(activity)
                .setTitle("添加到当前目录")
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            launchPicker();
                        } else {
                            askCreateFolder();
                        }
                    }
                })
                .show();
    }

    /** 文件选择结果：支持单选与多选，按选择顺序建立上传队列。 */
    void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_PICK_UPLOAD || resultCode != Activity.RESULT_OK
                || data == null) {
            return;
        }
        List<Uri> uris = R2UploadPicker.extractUris(data);
        if (uris.isEmpty()) {
            toast("未选择文件");
            return;
        }
        startUpload(uris);
    }

    private void launchPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            activity.startActivityForResult(intent, REQUEST_PICK_UPLOAD);
        } catch (RuntimeException e) {
            toast("无法打开文件选择器");
            log("WARN", "打不开文件选择器: " + e.getMessage());
        }
    }

    private void startUpload(List<Uri> uris) {
        if (browser.getClient() == null || browser.getLocation().isRoot()) {
            return;
        }
        if (coordinator != null && (coordinator.getState() == R2UploadCoordinator.State.RUNNING
                || coordinator.getState() == R2UploadCoordinator.State.FAILED)) {
            toast("当前有上传任务在进行");
            return;
        }
        final R2Location target = browser.getLocation();
        List<R2UploadCoordinator.UploadItem> items = buildItems(target, uris);
        if (items.isEmpty()) {
            return;
        }
        tempSequence = 0;
        final long nonce = batchNonce++;
        final long batchToken = ++activeBatchToken;
        coordinator = new R2UploadCoordinator(items,
                createStarter(target, nonce, batchToken), this);
        coordinator.start();
    }

    private List<R2UploadCoordinator.UploadItem> buildItems(
            R2Location target, List<Uri> uris) {
        List<R2UploadCoordinator.UploadItem> items = new ArrayList<>();
        for (Uri uri : uris) {
            // 显示名在启动时统一解析，避免上传过程中选择器权限失效
            String displayName = R2UploadPicker.resolveDisplayName(activity, uri);
            String objectKey = target.getPrefix() + displayName;
            items.add(new R2UploadCoordinator.UploadItem(displayName, objectKey, uri));
        }
        return items;
    }

    private R2UploadCoordinator.Starter createStarter(final R2Location target,
                                                      final long nonce,
                                                      final long batchToken) {
        return new R2UploadCoordinator.Starter() {
            @Override
            public void start(final R2UploadCoordinator.UploadItem item,
                              final R2UploadCoordinator.Callback callback) {
                final String cacheName = R2UploadPicker.uniqueCacheName(
                        nonce, tempSequence++, item.displayName);
                BackgroundExecutor.run(
                        new BackgroundExecutor.Task<File>() {
                            @Override
                            public File run() {
                                return R2UploadPicker.copyToCache(
                                        activity, (Uri) item.source, cacheName);
                            }
                        },
                        new BackgroundExecutor.SuccessCallback<File>() {
                            @Override
                            public void onSuccess(File cached) {
                                onCopied(target, batchToken, item, callback, cached);
                            }
                        },
                        new BackgroundExecutor.FailureCallback() {
                            @Override
                            public void onFailure(Exception error) {
                                callback.onFailure(describeCopyError(error));
                            }
                        });
            }
        };
    }

    private void onCopied(final R2Location target, final long batchToken,
                          final R2UploadCoordinator.UploadItem item,
                          final R2UploadCoordinator.Callback callback, final File cached) {
        if (cached == null) {
            callback.onFailure("读取所选文件失败：" + item.displayName);
            return;
        }
        if (batchToken != activeBatchToken || coordinator == null
                || coordinator.getState() == R2UploadCoordinator.State.CANCELLED) {
            cleanupTemp(cached);
            return;
        }
        if (browser.getClient() == null) {
            cleanupTemp(cached);
            callback.onFailure("尚未连接对象存储");
            return;
        }
        activeTempFile = cached;
        browser.upload(target, item.objectKey, cached,
                new R2Uploader.ProgressListener() {
                    @Override
                    public void onProgress(int percent) {
                        callback.onProgress(percent);
                    }
                },
                new R2Uploader.Listener() {
                    @Override
                    public void onUploadFinished(String key) {
                        cleanupTemp(cached);
                        callback.onSuccess();
                    }

                    @Override
                    public void onUploadError(String message) {
                        cleanupTemp(cached);
                        callback.onFailure(message);
                    }
                });
    }

    // ======================= 新建文件夹 =======================

    private void askCreateFolder() {
        if (browser.getClient() == null || browser.getLocation().isRoot()) {
            return;
        }
        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setHint("文件夹名称");
        int pad = dp(16);
        input.setPadding(pad, dp(10), pad, dp(10));
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("新建文件夹")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        submitNewFolder(dialog, input);
                    }
                });
    }

    /** 校验失败保留弹窗并提示；合法则关闭弹窗并创建，成功后刷新列表。 */
    private void submitNewFolder(AlertDialog dialog, EditText input) {
        String rawName = input.getText().toString();
        String error = browser.validateFolderName(rawName);
        if (error != null) {
            toast(error);
            return;
        }
        final String name = rawName.trim();
        dialog.dismiss();
        browser.createFolder(name, new R2FolderCreator.Listener() {
            @Override
            public void onCreated(String folderKey) {
                toast("已新建文件夹：" + name);
                log("INFO", "已新建文件夹：" + folderKey);
            }

            @Override
            public void onError(String message) {
                toast(message);
                log("WARN", "新建文件夹失败：" + message);
            }
        });
    }

    // ======================= 队列事件 =======================

    @Override
    public void onItemStarted(R2UploadCoordinator.UploadItem item, int index, int total) {
        if (progressBar != null) {
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setProgress(0);
        }
        if (tvStatus != null) {
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setTextColor(activity.getResources().getColor(R.color.r2_on_surface_variant));
            tvStatus.setText("正在上传 (" + (index + 1) + "/" + total + ")：" + item.displayName);
        }
    }

    @Override
    public void onProgress(int percent) {
        if (progressBar != null) {
            progressBar.setProgress(percent);
        }
    }

    @Override
    public void onItemFinished(R2UploadCoordinator.UploadItem item, int index, int total) {
        log("INFO", "上传完成 (" + (index + 1) + "/" + total + ")：" + item.objectKey);
    }

    @Override
    public void onItemFailed(R2UploadCoordinator.UploadItem item, int index, int total,
                             String message) {
        if (tvStatus != null) {
            tvStatus.setTextColor(activity.getResources().getColor(R.color.r2_error));
            tvStatus.setText("上传失败：" + item.displayName);
        }
        log("WARN", "上传失败：" + item.displayName + " - " + message);
        showFailureDialog(item, message);
    }

    @Override
    public void onAllFinished(int completed, int total) {
        cleanupTemp(activeTempFile);
        if (progressBar != null) {
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setProgress(100);
        }
        if (tvStatus != null) {
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setTextColor(activity.getResources().getColor(R.color.r2_on_surface_variant));
            tvStatus.setText("上传完成：共 " + completed + " 个文件");
        }
        toast("上传完成，共 " + completed + " 个文件");
        log("INFO", "批量上传完成：" + completed + "/" + total);
    }

    @Override
    public void onCancelled(int completed, int total) {
        activeBatchToken++;
        cleanupTemp(activeTempFile);
        if (progressBar != null) {
            progressBar.setVisibility(View.GONE);
            progressBar.setProgress(0);
        }
        if (tvStatus != null) {
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setTextColor(activity.getResources().getColor(R.color.r2_on_surface_variant));
            tvStatus.setText("已取消上传：已完成 " + completed + "/" + total);
        }
        toast("已取消上传");
        log("INFO", "已取消批量上传：" + completed + "/" + total);
    }

    private void showFailureDialog(R2UploadCoordinator.UploadItem item, String message) {
        if (activity.isFinishing()) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("上传失败")
                .setMessage("「" + item.displayName + "」上传失败：" + message
                        + "\n\n可以重试当前文件，或取消剩余上传。")
                .setCancelable(false)
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (coordinator != null) {
                            coordinator.cancel();
                        }
                    }
                })
                .setPositiveButton("重试", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (coordinator != null) {
                            coordinator.retry();
                        }
                    }
                })
                .show();
    }

    private void cleanupTemp(File file) {
        R2UploadPicker.deleteTempFile(file);
        if (activeTempFile == file) {
            activeTempFile = null;
        }
    }

    private static String describeCopyError(Exception error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "读取所选文件失败";
        }
        return "读取所选文件失败：" + message;
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static void log(String level, String message) {
        android.util.Log.i("EdgeTTSLog", level + ": " + message);
    }
}
