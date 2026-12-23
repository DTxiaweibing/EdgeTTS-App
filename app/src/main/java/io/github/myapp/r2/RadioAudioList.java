package io.github.myapp.r2;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 轮播音频勾选列表：支持前缀过滤、已发布失效项高亮与线上播放进度提示。 */
public final class RadioAudioList {

    public interface Listener {
        void onSelectionChanged();
    }

    private static final int COLOR_TEXT = 0xFF222222;
    private static final int COLOR_PLAYING = 0xFF2563EB;
    private static final int COLOR_WARNING = 0xFFDC2626;
    private static final int COLOR_MUTED = 0xFF6B7280;

    private final Activity activity;
    private final LinearLayout container;
    private final Listener listener;
    private final List<R2Item> bucketItems = new ArrayList<>();
    private final Map<String, R2Item> bucketByKey = new LinkedHashMap<>();
    private final Set<String> selectedKeys = new LinkedHashSet<>();
    private final Set<String> publishedInitKeys = new LinkedHashSet<>();
    private final Map<String, CheckBox> checkboxByKey = new LinkedHashMap<>();
    private final Map<String, TextView> invalidByKey = new LinkedHashMap<>();
    private RemoteConfigState published;
    private RadioTimeline.Result playing;
    private String filterPrefix = "";
    private boolean bucketLoaded;

    public RadioAudioList(Activity activity, LinearLayout container, Listener listener) {
        this.activity = activity;
        this.container = container;
        this.listener = listener;
    }

    public void setBucketItems(List<R2Item> allMp3) {
        bucketItems.clear();
        bucketByKey.clear();
        if (allMp3 != null) {
            for (R2Item item : allMp3) {
                if (item == null || item.getKey() == null || item.getKey().isEmpty()) continue;
                if (bucketByKey.containsKey(item.getKey())) continue;
                bucketItems.add(item);
                bucketByKey.put(item.getKey(), item);
            }
        }
        bucketLoaded = true;
        pruneMissingPublishedKeys();
        render();
    }

    public void setFilterPrefix(String prefix) {
        filterPrefix = prefix == null ? "" : prefix;
        render();
    }

    public TextWatcher prefixWatcher() {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                setFilterPrefix(s.toString());
            }
        };
    }

    public void setPublished(RemoteConfigState published, boolean initializeSelection) {
        this.published = published;
        if (initializeSelection) {
            selectedKeys.clear();
            publishedInitKeys.clear();
            if (published != null) {
                for (PlaylistItem item : published.getPlaylist()) {
                    if (item == null || item.getKey().isEmpty()) continue;
                    if (selectedKeys.add(item.getKey())) publishedInitKeys.add(item.getKey());
                }
            }
            if (bucketLoaded) pruneMissingPublishedKeys();
        }
        render();
    }

    public Set<String> getSelectedKeys() {
        return new LinkedHashSet<>(selectedKeys);
    }

    public void setPlayback(RadioTimeline.Result playing) {
        this.playing = playing;
        for (Map.Entry<String, CheckBox> entry : checkboxByKey.entrySet()) {
            updateCheckbox(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<String, TextView> entry : invalidByKey.entrySet()) {
            updateInvalidRow(entry.getKey(), entry.getValue());
        }
    }

    private void pruneMissingPublishedKeys() {
        if (!bucketLoaded) return;
        Iterator<String> it = publishedInitKeys.iterator();
        while (it.hasNext()) {
            String key = it.next();
            if (!bucketByKey.containsKey(key)) {
                selectedKeys.remove(key);
                it.remove();
            }
        }
    }

    private void render() {
        container.removeAllViews();
        checkboxByKey.clear();
        invalidByKey.clear();
        addCheckboxRows();
        addInvalidRows();
    }

    private void addCheckboxRows() {
        for (R2Item item : bucketItems) {
            String key = item.getKey();
            if (!key.startsWith(filterPrefix) || checkboxByKey.containsKey(key)) continue;
            CheckBox cb = new CheckBox(activity);
            cb.setTextSize(14f);
            cb.setTextColor(COLOR_TEXT);
            cb.setButtonTintList(ColorStateList.valueOf(COLOR_PLAYING));
            cb.setPadding(0, dp(6), 0, dp(6));
            cb.setChecked(selectedKeys.contains(key));
            cb.setOnCheckedChangeListener((buttonView, isChecked) -> onCheckedChanged(key, isChecked, cb));
            checkboxByKey.put(key, cb);
            updateCheckbox(key, cb);
            container.addView(cb);
        }
    }

    private void onCheckedChanged(String key, boolean checked, CheckBox cb) {
        if (checked) {
            selectedKeys.add(key);
        } else {
            selectedKeys.remove(key);
        }
        publishedInitKeys.remove(key);
        updateCheckbox(key, cb);
        if (listener != null) listener.onSelectionChanged();
    }

    private void addInvalidRows() {
        List<String> invalidKeys = invalidPublishedKeys();
        if (invalidKeys.isEmpty()) return;
        TextView title = new TextView(activity);
        title.setText("已失效曲目（上传后移除）");
        title.setTextSize(13f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(COLOR_MUTED);
        title.setPadding(0, dp(10), 0, dp(4));
        container.addView(title);
        for (String key : invalidKeys) {
            TextView row = new TextView(activity);
            row.setTextSize(14f);
            row.setPadding(0, dp(6), 0, dp(6));
            invalidByKey.put(key, row);
            updateInvalidRow(key, row);
            container.addView(row);
        }
    }

    private List<String> invalidPublishedKeys() {
        List<String> keys = new ArrayList<>();
        if (!bucketLoaded || published == null) return keys;
        for (PlaylistItem item : published.getPlaylist()) {
            if (item == null || item.getKey().isEmpty()) continue;
            String key = item.getKey();
            if (!bucketByKey.containsKey(key) && !keys.contains(key)) keys.add(key);
        }
        return keys;
    }

    private void updateCheckbox(String key, CheckBox cb) {
        R2Item item = bucketByKey.get(key);
        String base = item == null ? key : key + " (" + item.getSizeBytes() + "B)";
        SpannableStringBuilder sb = new SpannableStringBuilder(base);
        appendPlaybackLine(sb, key);
        if (isPlayingKey(key) && !selectedKeys.contains(key)) {
            appendColoredLine(sb, "正在播放，取消后上传需确认强制切歌", COLOR_WARNING);
        }
        cb.setText(sb);
    }

    private void updateInvalidRow(String key, TextView row) {
        SpannableStringBuilder sb = new SpannableStringBuilder(key);
        appendColoredLine(sb, "R2 已不存在", COLOR_WARNING);
        appendPlaybackLine(sb, key);
        row.setText(sb);
        row.setTextColor(COLOR_TEXT);
    }

    private void appendPlaybackLine(SpannableStringBuilder sb, String key) {
        if (!isPlayingKey(key)) return;
        PlaylistItem item = playing.getItem();
        int position = Math.max(0, playing.getPositionSec());
        int duration = item == null ? 0 : Math.max(0, item.getDurationSec());
        int remain = Math.max(0, duration - position);
        String line = "▶ 正在播放 " + formatSec(position) + " / " + formatSec(duration)
                + "（剩余 " + formatSec(remain) + "）";
        appendColoredLine(sb, line, COLOR_PLAYING);
    }

    private boolean isPlayingKey(String key) {
        return playing != null && playing.getItem() != null && key.equals(playing.getItem().getKey());
    }

    private static void appendColoredLine(SpannableStringBuilder sb, String text, int color) {
        sb.append('\n');
        int start = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static String formatSec(int seconds) {
        int s = Math.max(0, seconds);
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }
}
