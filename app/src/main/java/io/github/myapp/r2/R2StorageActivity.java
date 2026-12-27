package io.github.myapp.r2;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import io.github.myapp.R;

/**
 * 「对象存储」页面 —— 还原原 R2App 的整页布局、配色与交互。
 *
 * <p>与原来一致：紫色顶栏 + 返回箭头 + 标题、路径行、列表、右下角紫色加号。
 * 交互调整：文件夹与存储桶改为「单击进入」（原来是双击）；
 * 桶内加号可「上传文件（多选顺序）」或「新建文件夹」。
 *
 * <p>纯 android.* 实现，不引入 AndroidX / Material 依赖，保证 AIDE 离线打包。
 */
public class R2StorageActivity extends Activity implements R2Browser.BrowserListener {

    private R2Browser browser;
    private R2CoverLoader coverLoader;
    private R2DurationLoader durationLoader;
    private R2UploadController uploadController;
    private R2Location location = R2Location.root();

    private TextView tvTitle;
    private TextView tvPath;
    private TextView tvEmpty;
    private TextView tvError;
    private ProgressBar progressBar;
    private ScrollView scrollList;
    private LinearLayout listContainer;
    private ImageView fabAdd;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_r2_storage);
        bindViews();
        browser = new R2Browser();
        browser.setListener(this);
        uploadController = new R2UploadController(this, browser,
                (ProgressBar) findViewById(R.id.uploadProgressBar),
                (TextView) findViewById(R.id.tvUploadStatus));
        restoreOrConnect();
    }

    @Override
    public void onBackPressed() {
        if (browser != null && browser.getClient() != null
                && !location.isRoot() && browser.goUp()) {
            return;
        }
        super.onBackPressed();
    }

    private void bindViews() {
        tvTitle = findViewById(R.id.tvTitle);
        tvPath = findViewById(R.id.tvPath);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvError = findViewById(R.id.tvError);
        progressBar = findViewById(R.id.progressBar);
        scrollList = findViewById(R.id.scrollList);
        listContainer = findViewById(R.id.listContainer);
        fabAdd = findViewById(R.id.fabAdd);

        findViewById(R.id.btnUp).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                goUp();
            }
        });
        fabAdd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                onAddClicked();
            }
        });
    }

    // ======================= 连接与凭据 =======================

    /** 有保存的凭据直接连，否则弹框让用户填。 */
    private void restoreOrConnect() {
        R2CredentialStore store = new R2CredentialStore(this);
        R2Credentials saved = store.load();
        if (saved == null) {
            askCredentials(null);
            return;
        }
        connectWith(saved, true);
    }

    /** 用给定凭据连接并进桶列表；失败时静默重问凭据，或显示错误。 */
    private void connectWith(final R2Credentials credentials, final boolean silent) {
        showLoading(true);
        tvError.setVisibility(View.GONE);
        browser.connect(this, credentials,
                new Runnable() {
                    @Override
                    public void run() {
                        new R2CredentialStore(R2StorageActivity.this).save(credentials);
                        attachLoaders();
                        location = R2Location.root();
                        log("INFO", "对象存储已连接：" + credentials.getEndpoint());
                        browser.loadRoot();
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        showLoading(false);
                        if (silent) {
                            askCredentials(null);
                        } else {
                            showError(browser.lastError());
                        }
                    }
                });
    }

    /** 弹凭据对话框；连接成功后进入桶列表。 */
    private void askCredentials(R2Credentials preset) {
        R2CredentialDialog.show(this, preset, new R2CredentialDialog.Listener() {
            @Override
            public void onConnected(R2Credentials credentials) {
                new R2CredentialStore(R2StorageActivity.this).save(credentials);
                browser.setClient(new R2Client(credentials));
                attachLoaders();
                location = R2Location.root();
                log("INFO", "对象存储已连接：" + credentials.getEndpoint());
                showLoading(false);
                browser.loadRoot();
            }
        });
    }

    private void attachLoaders() {
        coverLoader = new R2CoverLoader(this, browser.getClient());
        durationLoader = new R2DurationLoader(browser.getClient());
    }

    // ======================= 浏览 =======================

    @Override
    public void onLocationChanged(R2Location newLocation) {
        location = newLocation;
        tvTitle.setText(location.getDisplayName());
        tvPath.setText(location.isRoot()
                ? "全部存储"
                : location.getBucket() + (location.getPrefix().isEmpty() ? ""
                : "/" + location.getPrefix()));
        tvError.setVisibility(View.GONE);
    }

    @Override
    public void onLoadingChanged(boolean isLoading) {
        showLoading(isLoading);
    }

    @Override
    public void onLoadFailed(String message) {
        showError(message);
    }

    @Override
    public void onItemsLoaded(List<R2Item> items) {
        renderItems(items);
    }

    /** 返回上级；已在根则提示。 */
    private void goUp() {
        if (!browser.goUp()) {
            toast("已经在最外层");
        }
    }

    /** 加号：根目录换凭据，桶内弹出添加菜单。 */
    private void onAddClicked() {
        if (browser.getClient() == null || location.isRoot()) {
            askCredentials(null);
            return;
        }
        uploadController.showAddMenu();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        uploadController.onActivityResult(requestCode, resultCode, data);
    }

    /** 删除文件（长按触发）。 */
    private void confirmDelete(final R2Item item) {
        if (item.isDisk()) {
            toast("不能删除存储桶本身");
            return;
        }
        if (browser.getClient() == null) {
            return;
        }
        String message = item.isFolder()
                ? "确定删除文件夹「" + item.getName() + "」及其中的全部内容吗？此操作无法撤销。"
                : "确定删除文件「" + item.getName() + "」吗？此操作无法撤销。";
        new android.app.AlertDialog.Builder(this)
                .setTitle("确认删除")
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        browser.delete(item);
                    }
                })
                .show();
    }

    // ======================= 长按菜单：重命名 / 剪切 / 删除 / 粘贴 =======================

    /**
     * 长按条目弹出操作菜单。
     *
     * <p>文件与文件夹都可以「重命名 / 剪切 / 删除」；
     * 如果之前剪切过东西，再多一项「粘贴到当前目录」。
     * 存储桶（磁盘）本身不可改名或删除，只允许粘贴进桶根。
     */
    private void showItemMenu(final R2Item item) {
        final java.util.ArrayList<String> actions = new java.util.ArrayList<>();
        if (!item.isDisk()) {
            actions.add("重命名");
            actions.add("剪切");
            actions.add("删除");
        }
        if (browser.hasCut()) {
            actions.add("粘贴到当前目录");
        }
        if (actions.isEmpty()) {
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(item.getName())
                .setItems(actions.toArray(new String[0]),
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                handleItemAction(item, actions.get(which));
                            }
                        })
                .show();
    }

    private void handleItemAction(final R2Item item, String action) {
        if ("重命名".equals(action)) {
            askRename(item);
        } else if ("剪切".equals(action)) {
            browser.setCut(item);
            toast("已剪切：" + item.getName());
        } else if ("删除".equals(action)) {
            confirmDelete(item);
        } else if ("粘贴到当前目录".equals(action)) {
            browser.paste(new Runnable() {
                @Override
                public void run() {
                    toast("已粘贴");
                }
            });
        }
    }

    /** 弹输入框让用户填新名字，确认后执行重命名。 */
    private void askRename(final R2Item item) {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setText(item.getName());
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        int pad = dp(16);
        input.setPadding(pad, dp(10), pad, dp(10));
        new android.app.AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String newName = input.getText().toString().trim();
                        browser.rename(item, newName, new Runnable() {
                            @Override
                            public void run() {
                                toast("已重命名");
                            }
                        });
                    }
                })
                .show();
    }

    // ======================= 列表渲染 =======================

    /** 把列表画进滚动容器；空列表显示提示。 */
    private void renderItems(List<R2Item> items) {
        showLoading(false);
        listContainer.removeAllViews();
        tvError.setVisibility(View.GONE);
        scrollList.setVisibility(View.VISIBLE);
        if (items == null || items.isEmpty()) {
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        R2ItemRowBuilder rowBuilder = new R2ItemRowBuilder(this, coverLoader,
                durationLoader, location.getBucket(), new R2ItemRowBuilder.Listener() {
                    @Override
                    public void onItemClick(R2Item item) {
                        if (item.isEnterable()) {
                            browser.navigateTo(item);
                        }
                    }

                    @Override
                    public void onItemLongClick(R2Item item) {
                        showItemMenu(item);
                    }
                });
        for (R2Item item : items) {
            listContainer.addView(rowBuilder.buildItemRow(item));
        }
    }

    // ======================= 状态与辅助 =======================

    private void showLoading(boolean isLoading) {
        progressBar.setVisibility(isLoading ? View.VISIBLE : View.GONE);
        if (isLoading) {
            tvError.setVisibility(View.GONE);
        }
    }

    private void showError(String message) {
        progressBar.setVisibility(View.GONE);
        tvError.setText(message);
        tvError.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);
        scrollList.setVisibility(View.GONE);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void log(String level, String message) {
        android.util.Log.i("EdgeTTSLog", level + ": " + message);
    }
}
