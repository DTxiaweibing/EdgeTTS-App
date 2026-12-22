package io.github.myapp.r2;

import android.app.Activity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;

import io.github.myapp.R;

import java.util.LinkedHashMap;
import java.util.Map;

/** 配置页所有填写内容的本地草稿存取，重开页面自动恢复。 */
final class RadioForm {

    private RadioForm() {
    }

    static void save(Activity activity, RadioStateStore store, String autoSessionId, String bucket) {
        Map<String, String> form = textFields(activity);
        form.putAll(timeFields(activity));
        form.putAll(selectionFields(activity, bucket));
        form.put("auto_session_id", autoSessionId);
        store.saveForm(form);
    }

    static void restore(Activity activity, RadioStateStore store) {
        restoreText(activity, store, R.id.etPrefix, "prefix");
        restoreText(activity, store, R.id.etMarqueeText, "marquee_text");
        restoreText(activity, store, R.id.etIntervalMin, "interval_min");
        restoreText(activity, store, R.id.etIntervalMax, "interval_max");
        restoreText(activity, store, R.id.etSessionId, "session_id");
        restoreText(activity, store, R.id.etSessionTitle, "session_title");
        restoreText(activity, store, R.id.etWarmupLead, "warmup_lead");
        restoreTime(activity, store, R.id.etMarqueeStart, "marquee_start");
        restoreTime(activity, store, R.id.etMainStart, "main_start");
        restoreTime(activity, store, R.id.etMainEnd, "main_end");
        ((CheckBox) activity.findViewById(R.id.cbAutoMainEnd)).setChecked(
                Boolean.parseBoolean(store.loadFormValue("auto_main_end", "true")));
    }

    static String savedValue(RadioStateStore store, String key) {
        return store.loadFormValue(key, "");
    }

    private static Map<String, String> textFields(Activity activity) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("prefix", text(activity, R.id.etPrefix));
        form.put("marquee_text", text(activity, R.id.etMarqueeText));
        form.put("interval_min", text(activity, R.id.etIntervalMin));
        form.put("interval_max", text(activity, R.id.etIntervalMax));
        form.put("session_id", text(activity, R.id.etSessionId));
        form.put("session_title", text(activity, R.id.etSessionTitle));
        form.put("warmup_lead", text(activity, R.id.etWarmupLead));
        return form;
    }

    private static Map<String, String> timeFields(Activity activity) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("marquee_start", String.valueOf(TimeFields.getOrZero(activity, R.id.etMarqueeStart)));
        form.put("main_start", String.valueOf(TimeFields.getOrZero(activity, R.id.etMainStart)));
        form.put("main_end", String.valueOf(TimeFields.getOrZero(activity, R.id.etMainEnd)));
        return form;
    }

    private static Map<String, String> selectionFields(Activity activity, String bucket) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("auto_main_end", String.valueOf(((CheckBox) activity.findViewById(R.id.cbAutoMainEnd)).isChecked()));
        form.put("bucket", bucket);
        form.put("warmup_video", selected(activity, R.id.spWarmupVideo));
        form.put("main_video", selected(activity, R.id.spMainVideo));
        form.put("cooldown_video", selected(activity, R.id.spCooldownVideo));
        return form;
    }

    private static void restoreText(Activity activity, RadioStateStore store, int id, String key) {
        String value = store.loadFormValue(key, null);
        if (value != null) ((EditText) activity.findViewById(id)).setText(value);
    }

    private static void restoreTime(Activity activity, RadioStateStore store, int id, String key) {
        long epoch = parseLong(store.loadFormValue(key, "0"));
        if (epoch > 0) TimeFields.set(activity, id, epoch);
    }

    private static String text(Activity activity, int id) {
        return ((EditText) activity.findViewById(id)).getText().toString().trim();
    }

    private static String selected(Activity activity, int id) {
        Object value = ((Spinner) activity.findViewById(id)).getSelectedItem();
        return value == null ? "" : String.valueOf(value);
    }

    private static long parseLong(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (Exception e) {
            return 0L;
        }
    }
}
