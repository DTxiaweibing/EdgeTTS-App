package io.github.myapp.r2;

import android.app.Activity;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

import io.github.myapp.R;

/**
 * 目录列表行渲染：图标、名称、副标题，以及 MP3 的封面与时长懒加载。
 *
 * <p>从 {@link R2StorageActivity} 抽离，避免界面文件继续膨胀。
 */
final class R2ItemRowBuilder {

    /** 行交互回调。 */
    interface Listener {
        void onItemClick(R2Item item);

        void onItemLongClick(R2Item item);
    }

    private final Activity activity;
    private final R2CoverLoader coverLoader;
    private final R2DurationLoader durationLoader;
    private final String bucket;
    private final Listener listener;

    R2ItemRowBuilder(Activity activity, R2CoverLoader coverLoader,
                     R2DurationLoader durationLoader, String bucket, Listener listener) {
        this.activity = activity;
        this.coverLoader = coverLoader;
        this.durationLoader = durationLoader;
        this.bucket = bucket == null ? "" : bucket;
        this.listener = listener;
    }

    /** 一个目录项：40dp 图标 + 名称/副标题；点击与长按交给回调。 */
    View buildItemRow(final R2Item item) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(16);
        row.setPadding(padH, dp(14), padH, dp(14));
        row.setMinimumHeight(dp(72));
        row.setBackgroundResource(R.drawable.bg_dialog_item);
        row.setClickable(true);

        final ImageView icon = new ImageView(activity);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImageResource(R2Icons.forItem(item));
        row.addView(icon);

        final TextView subtitle = addTextColumn(row, item);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (listener != null) {
                    listener.onItemClick(item);
                }
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                if (listener != null) {
                    listener.onItemLongClick(item);
                }
                return true;
            }
        });

        if (item.getKind() == R2Item.Kind.FILE && R2CoverLoader.isMp3(item.getName())) {
            loadCoverFor(item, icon);
            loadDurationFor(item, subtitle);
        }
        return row;
    }

    private TextView addTextColumn(LinearLayout row, R2Item item) {
        LinearLayout textColumn = new LinearLayout(activity);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        textColumn.setPadding(dp(16), 0, 0, 0);

        TextView name = new TextView(activity);
        name.setText(item.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTextColor(activity.getResources().getColor(R.color.r2_on_surface));
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        textColumn.addView(name);

        TextView subtitle = new TextView(activity);
        subtitle.setText(subtitleOf(item));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        subtitle.setTextColor(activity.getResources().getColor(R.color.r2_on_surface_variant));
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subParams.topMargin = dp(2);
        textColumn.addView(subtitle, subParams);

        row.addView(textColumn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return subtitle;
    }

    /** 读取时长（MP3 TLEN 或 MP4 mvhd）并显示在副标题里。 */
    private void loadDurationFor(final R2Item item, final TextView subtitle) {
        if (durationLoader == null) {
            return;
        }
        final String objectKey = item.getKey();
        Long cached = durationLoader.getCached(bucket, objectKey);
        if (cached != null) {
            if (cached > 0) {
                subtitle.setText(subtitleWithDuration(item, cached));
            }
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
    static String subtitleWithDuration(R2Item item, long durationMs) {
        return subtitleOf(item) + " · " + formatDuration(durationMs);
    }

    /** 把毫秒格式化成 mm:ss 或 h:mm:ss。 */
    static String formatDuration(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long hours = totalSec / 3600L;
        long minutes = (totalSec % 3600L) / 60L;
        long seconds = totalSec % 60L;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    /** MP3 显示内嵌封面；没有封面退回文件图标。 */
    private void loadCoverFor(final R2Item item, final ImageView icon) {
        if (coverLoader == null) {
            return;
        }
        final String objectKey = item.getKey();
        Bitmap cached = coverLoader.getFromMemory(bucket, objectKey);
        if (cached != null) {
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            icon.setImageBitmap(cached);
            return;
        }
        coverLoader.load(bucket, objectKey, new R2CoverLoader.Callback() {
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
    static String subtitleOf(R2Item item) {
        if (item.isDisk()) {
            return "存储桶";
        }
        if (item.isFolder()) {
            return "文件夹";
        }
        return R2Format.size(item.getSizeBytes());
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
