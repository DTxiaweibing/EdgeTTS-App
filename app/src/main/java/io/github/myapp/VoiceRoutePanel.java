package io.github.myapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

/**
 * 语音线路设置面板：微软直连 / 老夏语音工坊。
 *
 * <p>线路、音调、风格改动即时写入 {@link TtsRouteSettings}，通过 {@link OnChanged}
 * 通知调用方刷新界面。音调和风格只对老夏线路生效，直连时控件置灰但保留已选值。
 */
public final class VoiceRoutePanel {

    public interface OnChanged {
        void onChanged();
    }

    private VoiceRoutePanel() {
    }

    public static void show(final Activity activity, final OnChanged listener) {
        if (activity == null || activity.isFinishing()) return;
        View root = LayoutInflater.from(activity).inflate(R.layout.dialog_voice_route, null);
        final RadioGroup rg = (RadioGroup) root.findViewById(R.id.rgVoiceRoute);
        final SeekBar seekPitch = (SeekBar) root.findViewById(R.id.seekPitch);
        final TextView tvPitch = (TextView) root.findViewById(R.id.tvPitchValue);
        final Spinner spStyle = (Spinner) root.findViewById(R.id.spinnerVoiceStyle);

        initPitch(activity, seekPitch, tvPitch);
        initStyle(activity, spStyle);

        final boolean initialLaoxia = TtsRouteSettings.isLaoxia(activity);
        rg.check(initialLaoxia ? R.id.rbRouteLaoxia : R.id.rbRouteDirect);
        applyEnabled(initialLaoxia, seekPitch, spStyle, tvPitch);

        bindRoute(activity, rg, listener, seekPitch, spStyle, tvPitch);
        bindPitch(activity, seekPitch, tvPitch, listener);
        bindStyle(activity, spStyle, listener);
        showDialog(activity, root);
    }

    private static void initPitch(Activity activity, SeekBar seekPitch, TextView tvPitch) {
        // 音调：SeekBar 0..100 映射到 -50..+50Hz
        seekPitch.setMax(TtsRouteSettings.PITCH_MAX - TtsRouteSettings.PITCH_MIN);
        final int pitchHz = TtsRouteSettings.getPitchHz(activity);
        seekPitch.setProgress(pitchHz - TtsRouteSettings.PITCH_MIN);
        tvPitch.setText("音调：" + TtsRouteSettings.formatPitch(pitchHz));
    }

    private static void initStyle(Activity activity, Spinner spStyle) {
        ArrayAdapter<String> styleAdapter = new ArrayAdapter<String>(activity,
                android.R.layout.simple_spinner_item, TtsRouteSettings.STYLE_LABELS);
        styleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spStyle.setAdapter(styleAdapter);
        final String savedStyle = TtsRouteSettings.getStyle(activity);
        int styleIdx = TtsRouteSettings.indexOfStyle(savedStyle);
        spStyle.setSelection(styleIdx >= 0 ? styleIdx : 0, false);
    }

    private static void bindRoute(final Activity activity, RadioGroup rg, final OnChanged listener,
                                  final SeekBar seekPitch, final Spinner spStyle,
                                  final TextView tvPitch) {
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup group, int checkedId) {
                boolean laoxia = checkedId == R.id.rbRouteLaoxia;
                if (laoxia == TtsRouteSettings.isLaoxia(activity)) return;
                TtsRouteSettings.setRoute(activity, laoxia
                        ? TtsRouteSettings.ROUTE_LAOXIA : TtsRouteSettings.ROUTE_DIRECT);
                applyEnabled(laoxia, seekPitch, spStyle, tvPitch);
                if (listener != null) listener.onChanged();
            }
        });
    }

    private static void bindPitch(final Activity activity, SeekBar seekPitch, final TextView tvPitch,
                                  final OnChanged listener) {
        seekPitch.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int hz = TtsRouteSettings.clampPitch(progress + TtsRouteSettings.PITCH_MIN);
                tvPitch.setText("音调：" + TtsRouteSettings.formatPitch(hz));
                if (fromUser && hz != TtsRouteSettings.getPitchHz(activity)) {
                    TtsRouteSettings.setPitchHz(activity, hz);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override public void onStopTrackingTouch(SeekBar sb) {
                if (listener != null) listener.onChanged();
            }
        });
    }

    private static void bindStyle(final Activity activity, Spinner spStyle, final OnChanged listener) {
        // Spinner 首次布局回调可能带旧位置，等这一帧结束再允许写盘，避免覆盖已保存风格
        final boolean[] styleReady = {false};
        spStyle.post(new Runnable() {
            @Override public void run() {
                styleReady[0] = true;
            }
        });
        spStyle.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (!styleReady[0]) return;
                if (pos < 0 || pos >= TtsRouteSettings.STYLE_IDS.length) return;
                String style = TtsRouteSettings.STYLE_IDS[pos];
                if (style.equals(TtsRouteSettings.getStyle(activity))) return;
                TtsRouteSettings.setStyle(activity, style);
                if (listener != null) listener.onChanged();
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private static void showDialog(Activity activity, View root) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("语音线路")
                .setView(root)
                .setPositiveButton("完成", null)
                .create();
        try {
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawableResource(R.drawable.bg_dialog_round);
            }
        } catch (Throwable ignored) {
        }
        dialog.show();
        try {
            Window w = dialog.getWindow();
            if (w != null) {
                WindowManager.LayoutParams lp = w.getAttributes();
                int maxW = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.92f);
                lp.width = maxW;
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void applyEnabled(boolean laoxia, SeekBar seekPitch, Spinner spStyle,
                                     TextView tvPitch) {
        float alpha = laoxia ? 1f : 0.4f;
        seekPitch.setEnabled(laoxia);
        spStyle.setEnabled(laoxia);
        seekPitch.setAlpha(alpha);
        spStyle.setAlpha(alpha);
        tvPitch.setAlpha(alpha);
    }
}
