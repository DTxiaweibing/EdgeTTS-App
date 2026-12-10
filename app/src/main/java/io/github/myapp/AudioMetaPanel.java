package io.github.myapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.SeekBar;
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

    /** 选背景音乐的请求码（Activity 侧 onActivityResult 用）。 */
    public static final int REQUEST_PICK_BGM = 3007;

    /** 当前弹窗里显示音乐名的那一行，选完曲后用来刷新。 */
    private static java.lang.ref.WeakReference<TextView> bgmNameRef;

    /** 音量被拖动时的回调，让宿主把新音量应用到正在播的背景音乐。 */
    public interface VolumeListener {
        void onVolumeChanged(int percent);
    }

    public static void show(final Activity activity, final Runnable onSaved) {
        show(activity, onSaved, null);
    }

    /**
     * 打开编辑面板。
     *
     * @param activity      宿主
     * @param onSaved       每次改动后的回调（用于状态栏提示），可为 null
     * @param volumeListener 音量变化回调，可为 null
     */
    public static void show(final Activity activity, final Runnable onSaved,
                            final VolumeListener volumeListener) {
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
        final EditText etCopyright = (EditText) root.findViewById(R.id.etMetaCopyright);
        final EditText etGenre = (EditText) root.findViewById(R.id.etMetaGenre);
        final EditText etYear = (EditText) root.findViewById(R.id.etMetaYear);
        final TextView tvWriteSylt = (TextView) root.findViewById(R.id.tvMetaWriteSylt);
        final TextView tvWritePriv = (TextView) root.findViewById(R.id.tvMetaWritePriv);
        final TextView tvMetaDuck = (TextView) root.findViewById(R.id.tvMetaDuck);
        final View duckLevelRow = root.findViewById(R.id.duckLevelRow);
        final TextView btnDuckSoft = (TextView) root.findViewById(R.id.btnDuckSoft);
        final TextView btnDuckNormal = (TextView) root.findViewById(R.id.btnDuckNormal);
        final TextView btnDuckStrong = (TextView) root.findViewById(R.id.btnDuckStrong);
        final TextView tvBgmName = (TextView) root.findViewById(R.id.tvBgmName);
        final TextView btnBgmPick = (TextView) root.findViewById(R.id.btnBgmPick);
        final SeekBar seekBgm = (SeekBar) root.findViewById(R.id.seekBgmVolume);
        final TextView tvBgmVolume = (TextView) root.findViewById(R.id.tvBgmVolume);

        // 先填好当前值
        setText(etTitle, meta.title);
        setText(etArtist, meta.artist);
        setText(etAlbum, meta.album);
        setText(etAlbumArtist, meta.albumArtist);
        setText(etCopyright, meta.copyright);
        setText(etGenre, meta.genre);
        setText(etYear, meta.year);

        // 标题自动跟随导入文档名：只要有导入文档就自动填，省去手动输入。
        // 哪怕上一个也是导入、换了文档，打开面板也会自动带上新文档名。
        // 只有手敲的文本（查不到导入记录）才需要自己填——此时保留用户已填标题。
        //
        // 例外：标题是从音频标签读出来的（titleFromImport=false 且已有值）时
        // 不覆盖，否则刚加载的 mp3 标题会被导入文档名冲掉。
        if (activity instanceof MainActivity) {
            final String imported = ((MainActivity) activity).currentImportedTitle();
            if (imported != null && imported.length() > 0) {
                // 当前文本对应导入文档：
                // 标题是自动带出的 or 还没填过 → 跟随文档名（换文档也自动换名）
                // 用户已手动改过标题（接管了）→ 不再覆盖，尊重手填
                if (meta.titleFromImport || meta.title == null || meta.title.trim().isEmpty()) {
                    if (!imported.equals(meta.title)) {
                        meta.title = imported;
                        setText(etTitle, imported);   // 会同步触发 Saver，把 title 再设一遍，无害
                    }
                    // 标记要在 setText 之后置：否则 Saver 会把标记清掉
                    meta.titleFromImport = true;
                    meta.save(activity);
                }
            } else if (meta.titleFromImport) {
                // 文本不再对应任何导入文档（被手动改过 / 换成手敲文本）：
                // 清掉之前自动带出的标题，回到自己填的状态
                // 注意：从音频标签读来的标题（titleFromImport=false）不受影响
                meta.title = "";
                meta.titleFromImport = false;
                setText(etTitle, "");
                meta.save(activity);
            }
        }

        // 每个框改动即保存 —— 没有确认按钮，不用记着点哪里
        bind(etTitle, new Saver() {
            @Override public void apply(String v) {
                // 用户手动改了标题就接管控制权：之后不再被导入文档名自动覆盖
                if (meta.titleFromImport) meta.titleFromImport = false;
                meta.title = v;
            }
        }, meta, activity, onSaved);
        bind(etArtist, new Saver() {
            @Override public void apply(String v) { meta.artist = v; }
        }, meta, activity, onSaved);
        bind(etAlbum, new Saver() {
            @Override public void apply(String v) { meta.album = v; }
        }, meta, activity, onSaved);
        bind(etAlbumArtist, new Saver() {
            @Override public void apply(String v) { meta.albumArtist = v; }
        }, meta, activity, onSaved);
        bind(etCopyright, new Saver() {
            @Override public void apply(String v) { meta.copyright = v; }
        }, meta, activity, onSaved);
        bind(etGenre, new Saver() {
            @Override public void apply(String v) { meta.genre = v; }
        }, meta, activity, onSaved);
        bind(etYear, new Saver() {
            @Override public void apply(String v) { meta.year = v; }
        }, meta, activity, onSaved);

        // ---- 艺术家右边的两个「写入歌词」开关 ----
        // 和文本字段一样「改了就算」：点一下立刻落盘，导出时据此决定写不写。
        bindToggle(tvWriteSylt, meta.writeSylt, new ToggleSaver() {
            @Override public void apply(boolean on) { meta.writeSylt = on; }
        }, meta, activity, onSaved);
        bindToggle(tvWritePriv, meta.writePriv, new ToggleSaver() {
            @Override public void apply(boolean on) { meta.writePriv = on; }
        }, meta, activity, onSaved);

        // ---- 闪避：开关在流派/年份同行；打开后展开三档按钮 ----
        // 闪避是混音设置，存进 BgmSettings，不和歌曲信息混在一起。
        if (tvMetaDuck != null && duckLevelRow != null) {
            boolean duckOn = BgmSettings.isDuckOn(activity);
            duckLevelRow.setVisibility(duckOn ? View.VISIBLE : View.GONE);
            tvMetaDuck.setTag(Boolean.valueOf(duckOn));
            applyToggleLook(tvMetaDuck, duckOn);
            tvMetaDuck.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean next = !isToggleOn(tvMetaDuck);
                    tvMetaDuck.setTag(Boolean.valueOf(next));
                    applyToggleLook(tvMetaDuck, next);
                    duckLevelRow.setVisibility(next ? View.VISIBLE : View.GONE);
                    BgmSettings.setDuckOn(activity, next);
                    if (onSaved != null) onSaved.run();
                }
            });
            bindDuckLevel(btnDuckSoft, BgmSettings.DUCK_SOFT,
                    btnDuckSoft, btnDuckNormal, btnDuckStrong, activity, onSaved);
            bindDuckLevel(btnDuckNormal, BgmSettings.DUCK_NORMAL,
                    btnDuckSoft, btnDuckNormal, btnDuckStrong, activity, onSaved);
            bindDuckLevel(btnDuckStrong, BgmSettings.DUCK_STRONG,
                    btnDuckSoft, btnDuckNormal, btnDuckStrong, activity, onSaved);
            refreshDuckLevels(BgmSettings.getDuckLevelPref(activity),
                    btnDuckSoft, btnDuckNormal, btnDuckStrong);
        }

        // ---- 背景音乐：选曲 ----
        bgmNameRef = new java.lang.ref.WeakReference<TextView>(tvBgmName);
        refreshBgmName(tvBgmName, activity);
        if (btnBgmPick != null) {
            // 长按清除：不想再混背景乐时不用去文件管理器里找
            btnBgmPick.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    BgmSettings.setMusicPath(activity, null);
                    refreshBgmName(tvBgmName, activity);
                    if (onSaved != null) onSaved.run();
                    return true;
                }
            });
            View.OnClickListener openPicker = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // 两种选择器都试：不同机型/文件管理器支持的不一样
                    try {
                        android.util.Log.d("EdgeTTSLog", "INFO: 打开背景音乐选择器");
                        activity.startActivityForResult(buildPickIntent(), REQUEST_PICK_BGM);
                        return;
                    } catch (Throwable t) {
                        android.util.Log.w("EdgeTTSLog", "WARN: GET_CONTENT 打开失败，改用 OPEN_DOCUMENT " + t);
                    }
                    try {
                        Intent i2 = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i2.addCategory(Intent.CATEGORY_OPENABLE);
                        i2.setType("audio/*");
                        activity.startActivityForResult(i2, REQUEST_PICK_BGM);
                    } catch (Throwable t2) {
                        android.util.Log.w("EdgeTTSLog", "WARN: 两种选择器都打不开 " + t2);
                    }
                }
            };
            // 整行都能点：不用非得精准点到「选择」两个字
            View row = (View) tvBgmName.getParent();
            if (row != null) {
                row.setClickable(true);
                row.setOnClickListener(openPicker);
            }
            tvBgmName.setClickable(true);
            tvBgmName.setOnClickListener(openPicker);

            btnBgmPick.setOnClickListener(openPicker);
        }

        // ---- 背景音乐：音量（拖动即生效，即时保存） ----
        final int vol = BgmSettings.getVolume(activity);
        if (seekBgm != null) {
            seekBgm.setProgress(vol);
            if (tvBgmVolume != null) tvBgmVolume.setText(vol + "%");
            seekBgm.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    if (tvBgmVolume != null) tvBgmVolume.setText(progress + "%");
                    if (!fromUser) return;
                    // 立刻存盘 + 应用到正在播的背景音乐
                    BgmSettings.setVolume(activity, progress);
                    if (volumeListener != null) volumeListener.onVolumeChanged(progress);
                    if (onSaved != null) onSaved.run();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) {}
            });
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle("歌曲信息")
            .setView(root)
            .setPositiveButton("完成", null)
            .create();
        // 四边圆角：系统默认方角，必须在 show() 前换掉窗口背景
        try {
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawableResource(R.drawable.bg_dialog_round);
            }
        } catch (Throwable ignored) {}
        dialog.show();
        // 显示后再压一次宽度，避免小屏被系统钉成满屏
        try {
            Window w = dialog.getWindow();
            if (w != null) {
                WindowManager.LayoutParams lp = w.getAttributes();
                int maxW = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.92f);
                lp.width = maxW;
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) {}
    }

    /** 一个字段的赋值动作。 */
    private interface Saver {
        void apply(String value);
    }

    /** 一个开关的赋值动作。 */
    private interface ToggleSaver {
        void apply(boolean on);
    }

    /**
     * 绑定「是 / 否」开关。
     *
     * 为什么不用 CheckBox：
     *   这一行要和左边的「艺术家」输入框严格等高对齐，CheckBox 自带
     *   最小触摸区和小方块，样式改半天也压不到 34dp。用 TextView 复用
     *   输入框的外形（bg_meta_toggle），点一下就翻面，视觉最干净。
     *
     * 状态用 setSelected() 驱动：底色在 bg_meta_toggle 的
     * state_selected 里换，文字同步成「是 / 否」，两者永远一致。
     *
     * 默认值由 AudioMeta.load() 给出，两个开关都是 true（写）：
     * 没动过面板的老用户和老版本行为一致，一打开就是「是」。
     */
    private static void bindToggle(final TextView tv, boolean initial, final ToggleSaver saver,
                                   final AudioMeta meta, final Activity activity,
                                   final Runnable onSaved) {
        if (tv == null) return;
        // 记住当前状态；用 tag 而不是再读一次 meta，避免多处改同一字段时打架
        tv.setTag(Boolean.valueOf(initial));
        applyToggleLook(tv, initial);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !isToggleOn(tv);
                tv.setTag(Boolean.valueOf(next));
                applyToggleLook(tv, next);
                try {
                    saver.apply(next);
                    meta.save(activity);
                    if (onSaved != null) onSaved.run();
                } catch (Throwable ignored) {}
            }
        });
    }

    /** 把开关画成「是 / 否」—— 底色 + 文字一起换，不会出现底色和文字对不上。 */
    private static void applyToggleLook(TextView tv, boolean on) {
        if (tv == null) return;
        tv.setText(on ? "是" : "否");
        tv.setSelected(on);
        tv.setTextColor(on
            ? 0xFF2E7D32      // 开：主题深绿，和描边呼应
            : 0xFF6B7772);    // 关：灰，弱化
    }

    private static boolean isToggleOn(TextView tv) {
        Object o = tv == null ? null : tv.getTag();
        return (o instanceof Boolean) && ((Boolean) o).booleanValue();
    }

    /** 绑定一个闪避档位按钮：点击选中当前档并落盘，三档互斥高亮。 */
    private static void bindDuckLevel(final TextView btn, final int level,
                                      final TextView soft, final TextView normal,
                                      final TextView strong, final Activity activity,
                                      final Runnable onSaved) {
        if (btn == null) return;
        btn.setTag(Integer.valueOf(level));
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BgmSettings.setDuckLevel(activity, level);
                refreshDuckLevels(level, soft, normal, strong);
                if (onSaved != null) onSaved.run();
            }
        });
    }

    /** 刷新三档高亮：文字不变，只切 selected 和文字色（复用开关样式）。 */
    private static void refreshDuckLevels(int selectedLevel, TextView soft,
                                          TextView normal, TextView strong) {
        applyDuckLevelLook(soft, selectedLevel == BgmSettings.DUCK_SOFT);
        applyDuckLevelLook(normal, selectedLevel == BgmSettings.DUCK_NORMAL);
        applyDuckLevelLook(strong, selectedLevel == BgmSettings.DUCK_STRONG);
    }

    private static void applyDuckLevelLook(TextView tv, boolean selected) {
        if (tv == null) return;
        tv.setSelected(selected);
        tv.setTextColor(selected ? 0xFF2E7D32 : 0xFF8A958F);
    }

    /**
     * 绑定输入监听：每次文字变化就写回内存 + 落盘。
     *
     * 为什么用 TextWatcher 而不是只在关闭时保存：
     *   用户可能填一半就直接划走/切后台，关闭回调不一定执行，
     *   边打边存最稳，代价只是几次 apply()（异步写，几乎无开销）。
     */
    private static void bind(final EditText et, final Saver saver, final AudioMeta meta,
                             final Activity activity, final Runnable onSaved) {
        if (et == null) return;
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                try {
                    saver.apply(s == null ? "" : s.toString());
                    meta.save(activity);
                    if (onSaved != null) onSaved.run();
                } catch (Throwable ignored) {}
            }
        });
    }

    /**
     * 选背景音乐用的 Intent：优先走系统文件选择器，限定音频类型。
     * 用 ACTION_GET_CONTENT 而不是 ACTION_OPEN_DOCUMENT：
     * 前者在所有机型上都能用，也不需要持久化 URI 权限
     * （我们拿到路径后就存绝对路径了）。
     */
    static Intent buildPickIntent() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("audio/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        return i;
    }

    /** 选完曲后调用：让还开着的弹窗立刻显示新曲名。 */
    public static void notifyBgmChanged(Activity activity) {
        try {
            TextView tv = (bgmNameRef == null) ? null : bgmNameRef.get();
            if (tv != null) refreshBgmName(tv, activity);
        } catch (Throwable ignored) {}
    }

    /**
     * 刷新「音乐」那一行：显示文件名 + 大小，没有就明确写「未选择」。
     * 同时把按钮文字在「选择 / 更换」之间切换，让用户一眼看出有没有选上。
     */
    static void refreshBgmName(TextView tvBgmName, Activity activity) {
        if (tvBgmName == null || activity == null) return;
        try {
            boolean has = BgmSettings.hasMusic(activity);
            tvBgmName.setText(has ? BgmSettings.displayNameWithSize(activity) : "未选择（点这里选）");
            View row = (View) tvBgmName.getParent();
            TextView btn = null;
            if (row != null) btn = (TextView) row.findViewById(R.id.btnBgmPick);
            if (btn != null) btn.setText(has ? "更换" : "选择");
        } catch (Throwable ignored) {}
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
