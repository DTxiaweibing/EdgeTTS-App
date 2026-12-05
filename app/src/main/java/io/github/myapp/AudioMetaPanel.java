package io.github.myapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

/**
 * 「歌曲信息」编辑面板 —— 点「朗读文本」左侧的三横按钮打开。
 *
 * 设计要点（按需求）：
 *   - 没有「保存」按钮：每个输入框改动后立刻写盘（失焦不用管，边打边存）
 *   - 关掉面板就生效，下次导出 mp3 自动带上这些信息
 *
 * 为什么不用单独一个 Activity：
 *   这里只是一个表单，弹窗足够；跳转 Activity 反而会丢掉正在编辑的文本
 *   和播放状态，体验更差。
 *
 * 与 AudioMeta 的分工：
 *   本类只负责“把界面上改的字写回 AudioMeta 并落盘”，
 *   具体写进 mp3 的动作在导出时由 Mp3Tag 完成。
 */
public final class AudioMetaPanel {

    private AudioMetaPanel() {}

    /**
     * 打开编辑面板。
     *
     * @param activity 宿主
     * @param onHeight 每次改动后的回调（用于状态栏提示“已保存”），可为 null
     */
    public static void show(final Activity activity, final Runnable onSaved) {
        if (activity == null) return;

        final AudioMeta meta = AudioMeta.load(activity);

        View root;
        try {
            root = LayoutInflater.from(activity).inflate(R.layout.dialog_audio_meta, null);
        } catch (Throwable t) {
            return;
        }
        if (root == null) return;

        final EditText etTitle = (EditText) root.findViewById(R.id.etMetaTitle);
        final EditText etArtist = (EditText) root.findViewById(R.id.etMetaArtist);
        final EditText etAlbum = (EditText) root.findViewById(R.id.etMetaAlbum);
        final EditText etAlbumArtist = (EditText) root.findViewById(R.id.etMetaAlbumArtist);
        final EditText etGenre = (EditText) root.findViewById(R.id.etMetaGenre);
        final EditText etYear = (EditText) root.findViewById(R.id.etMetaYear);
        final TextView tvHint = (TextView) root.findViewById(R.id.tvMetaHint);

        // 先填好当前值
        setText(etTitle, meta.title);
        setText(etArtist, meta.artist);
        setText(etAlbum, meta.album);
        setText(etAlbumArtist, meta.albumArtist);
        setText(etGenre, meta.genre);
        setText(etYear, meta.year);

        // 每个框改动即保存 —— 没有确认按钮，不用记着点哪里
        bind(etTitle, new Saver() {
            @Override public void apply(String v) { meta.title = v; }
        }, meta, activity, tvHint, onSaved);
        bind(etArtist, new Saver() {
            @Override public void apply(String v) { meta.artist = v; }
        }, meta, activity, tvHint, onSaved);
        bind(etAlbum, new Saver() {
            @Override public void apply(String v) { meta.album = v; }
        }, meta, activity, tvHint, onSaved);
        bind(etAlbumArtist, new Saver() {
            @Override public void apply(String v) { meta.albumArtist = v; }
        }, meta, activity, tvHint, onSaved);
        bind(etGenre, new Saver() {
            @Override public void apply(String v) { meta.genre = v; }
        }, meta, activity, tvHint, onSaved);
        bind(etYear, new Saver() {
            @Override public void apply(String v) { meta.year = v; }
        }, meta, activity, tvHint, onSaved);

        new AlertDialog.Builder(activity)
            .setTitle("歌曲信息")
            .setView(root)
            .setPositiveButton("完成", null)
            .show();
    }

    /** 一个字段的赋值动作。 */
    private interface Saver {
        void apply(String value);
    }

    /**
     * 绑定输入监听：每次文字变化就写回内存 + 落盘。
     *
     * 为什么用 TextWatcher 而不是只在关闭时保存：
     *   用户可能填一半就直接划走/切后台，关闭回调不一定执行，
     *   边打边存最稳，代价只是几次 apply()（异步写，几乎无开销）。
     */
    private static void bind(final EditText et, final Saver saver, final AudioMeta meta,
                             final Activity activity, final TextView tvHint,
                             final Runnable onSaved) {
        if (et == null) return;
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                try {
                    saver.apply(s == null ? "" : s.toString());
                    meta.save(activity);
                    if (tvHint != null) {
                        tvHint.setText("已保存 · 下次导出自动写入 mp3");
                    }
                    if (onSaved != null) onSaved.run();
                } catch (Throwable ignored) {}
            }
        });
    }

    private static void setText(EditText et, String v) {
        if (et == null) return;
        et.setText(v == null ? "" : v);
        // 光标放到末尾，避免长文本开头插入
        try {
            et.setSelection(et.getText().length());
        } catch (Throwable ignored) {}
    }
}
