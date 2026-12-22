package io.github.myapp.r2;

import android.app.Activity;
import android.widget.EditText;
import android.widget.TextView;

import io.github.myapp.R;

/**
 * 时间输入框绑定：框里显示可读时间，下面的小字显示真正写进 JSON 的秒级时间戳，
 * 实际值保存在 EditText 的 tag 里。
 */
final class TimeFields {

    private TimeFields() {
    }

    static void set(Activity activity, int editId, long epochSec) {
        EditText et = activity.findViewById(editId);
        TextView label = activity.findViewById(labelIdFor(editId));
        if (epochSec <= 0) {
            et.setText("");
            et.setTag(null);
            label.setText(editId == R.id.etMainEnd ? "时间戳：自动" : "时间戳：未选择");
            return;
        }
        et.setText(TimeText.format(epochSec));
        et.setTag(Long.valueOf(epochSec));
        label.setText("时间戳：" + epochSec);
    }

    static long get(Activity activity, int editId) {
        EditText et = activity.findViewById(editId);
        String raw = et.getText().toString().trim();
        if (raw.isEmpty()) return 0L;
        Object tag = et.getTag();
        if (tag instanceof Long && raw.equals(TimeText.format(((Long) tag).longValue()))) {
            return ((Long) tag).longValue();
        }
        Long parsed = TimeText.parse(raw);
        if (parsed == null) {
            throw new IllegalArgumentException("时间格式不对：" + raw + "，请点“选时间”重选");
        }
        return parsed.longValue();
    }

    /** 保存草稿时使用：格式不对就跳过，不打断用户填写。 */
    static long getOrZero(Activity activity, int editId) {
        try {
            return get(activity, editId);
        } catch (IllegalArgumentException ignored) {
            return 0L;
        }
    }

    private static int labelIdFor(int editId) {
        if (editId == R.id.etMarqueeStart) return R.id.tvMarqueeStartTs;
        if (editId == R.id.etMainStart) return R.id.tvMainStartTs;
        return R.id.tvMainEndTs;
    }
}
