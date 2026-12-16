package io.github.myapp.r2;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
 * 交互调整：文件夹与存储桶改为「单击进入」（原来是双击），
 * 只有文件支持长按删除（长按文件夹不进入删除流程）。
 *
 * <p>纯 android.* 实现，不引入 AndroidX / Material 依赖，保证 AIDE 离线打包。
 */
public class R2StorageActivity extends Activity implements R2Browser.BrowserListener {

    /** 重新上传用的文件选择请求码。 */
    private static final int REQUEST_PICK_UPLOAD = 1001;

    private R2Browser browser;
    private R2CoverLoader coverLoader;
    private R2DurationLoader durationLoader;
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
                        coverLoader = new R2CoverLoader(R2StorageActivity.this, browser.getClient());
                        durationLoader = new R2DurationLoader(browser.getClient());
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
                coverLoader = new R2CoverLoader(R2StorageActivity.this, browser.getClient());
                durationLoader = new R2DurationLoader(browser.getClient());
                location = R2Location.root();
                log("INFO", "对象存储已连接：" + credentials.getEndpoint());
                showLoading(false);
                browser.loadRoot();
            }
        });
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

    /** 加号：根目录换凭据，桶内选文件上传。 */
    private void onAddClicked() {
        if (browser.getClient() == null || location.isRoot()) {
            askCredentials(null);
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(intent, REQUEST_PICK_UPLOAD);
        } catch (Throwable t) {
            toast("无法打开文件选择器");
            log("WARN", "打不开文件选择器: " + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_UPLOAD || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        final String fileName = R2UploadPicker.resolveDisplayName(this, uri);
        final java.io.File cached = R2UploadPicker.copyToCache(this, uri);
        if (cached == null) {
            toast("读取所选文件失败");
            return;
        }
        if (browser.getClient() == null) {
            return;
        }
        final R2Location target = location;
        final String objectKey = target.getPrefix().isEmpty()
                ? fileName
                : target.getPrefix() + fileName;
        toast("正在上传 " + fileName);
        browser.upload(target, objectKey, cached, new R2Uploader.Listener() {
            @Override
            public void onUploadFinished(String key) {
                log("INFO", "上传完成：" + key);
                toast("上传完成");
            }

            @Override
            public void onUploadError(String message) {
                log("WARN", "上传未完成：" + message);
                toast(message);
            }
        });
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
                                String action = actions.get(which);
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
                        })
                .show();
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
        if (items == null || items.isEmpty()) {
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        for (final R2Item item : items) {
            listContainer.addView(buildItemRow(item));
        }
    }

    /** 一个目录项：40dp 图标 + 名称/副标题；单击进入，长按（仅文件）删除。 */
    private View buildItemRow(final R2Item item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(16);
        row.setPadding(padH, dp(14), padH, dp(14));
        row.setMinimumHeight(dp(72));
        row.setBackgroundResource(io.github.myapp.R.drawable.bg_dialog_item);
        row.setClickable(true);

        final ImageView icon = new ImageView(this);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImageResource(R2Icons.forItem(item));
        row.addView(icon);

        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        textColumn.setPadding(dp(16), 0, 0, 0);

        TextView name = new TextView(this);
        name.setText(item.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTextColor(uiColor(R.color.r2_on_surface));
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        textColumn.addView(name);

        final TextView subtitle = new TextView(this);
        subtitle.setText(subtitleOf(item));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        subtitle.setTextColor(uiColor(R.color.r2_on_surface_variant));
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subParams.topMargin = dp(2);
        textColumn.addView(subtitle, subParams);

        row.addView(textColumn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (item.isEnterable()) {
                    browser.navigateTo(item);
                }
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                showItemMenu(item);
                return true;
            }
        });

        if (item.getKind() == R2Item.Kind.FILE && R2CoverLoader.isMp3(item.getName())) {
            loadCoverFor(item, icon);
            loadDurationFor(item, subtitle);
        }
        return row;
    }

    /** 读取 MP3 的 ID3 TLEN 时长并显示在副标题里（体积 · 时长）。 */
    private void loadDurationFor(final R2Item item, final TextView subtitle) {
        if (durationLoader == null) {
            return;
        }
        final String bucket = location.getBucket();
        final String objectKey = item.getKey();
        Long cached = durationLoader.getCached(bucket, objectKey);
        if (cached != null) {
            subtitle.setText(subtitleWithDuration(item, cached));
            return;
        }
        durationLoader.load(bucket, objectKey, new R2DurationLoader.Callback() {
            @Override
            public void onDuration(long durationMs) {
                if (durationMs > 0) {
                    subtitle.setText(subtitleWithDuration(item, durationMs));
                }
            }
        });
    }

    /** 副标题带上时长：文件 1.2 MB · 03:25；没有时长时保持原样。 */
    private static String subtitleWithDuration(R2Item item, long durationMs) {
        return subtitleOf(item) + " · " + formatDuration(durationMs);
    }

    /** 把毫秒格式化成 mm:ss 或 h:mm:ss。 */
    private static String formatDuration(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long hours = totalSec / 3600L;
        long minutes = (totalSec % 3600L) / 60L;
        long seconds = totalSec % 60L;
        if (hours > 0) {
            return String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds);
    }

    /** MP3 显示内嵌封面；没有封面退回文件图标。 */
    private void loadCoverFor(final R2Item item, final ImageView icon) {
        if (coverLoader == null) {
            return;
        }
        final String objectKey = item.getKey();
        Bitmap cached = coverLoader.getFromMemory(location.getBucket(), objectKey);
        if (cached != null) {
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            icon.setImageBitmap(cached);
            return;
        }
        coverLoader.load(location.getBucket(), objectKey, new R2CoverLoader.Callback() {
            @Override
            public void onCover(Bitmap bitmap) {
                if (bitmap != null) {
                    icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    icon.setImageBitmap(bitmap);
                } else {
                    icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    icon.setImageResource(R.drawable.ic_storage_file);
                }
            }
        });
    }

    /** 条目副标题：桶与文件夹看类型，文件看体积。 */
    private static String subtitleOf(R2Item item) {
        if (item.isDisk()) {
            return "存储桶";
        }
        if (item.isFolder()) {
            return "文件夹";
        }
        return R2Format.size(item.getSizeBytes());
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

    private int uiColor(int colorRes) {
        return getResources().getColor(colorRes);
    }

    private void log(String level, String message) {
        android.util.Log.i("EdgeTTSLog", level + ": " + message);
    }
}





