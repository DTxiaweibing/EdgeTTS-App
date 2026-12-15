package io.github.myapp;

import android.app.Activity;
import android.content.Intent;

/**
 * 左上角 ☰ 菜单：歌曲信息与对象存储（R2 浏览页）。
 *
 * <p>菜单本身是左侧滑出的抽屉（{@link DrawerMenu}），不是弹窗选项列表。
 * 对象存储是独立整页 {@link io.github.myapp.r2.R2StorageActivity}。
 */
public final class SettingsMenu {

    private SettingsMenu() {
    }

    /** 宿主提供的状态/日志回调，让设置面板也能更新状态栏、写运行日志。 */
    public interface Sink {
        void setStatus(String text);

        void log(String level, String message);
    }

    /**
     * 弹出抽屉菜单。
     *
     * @param activity 宿主
     * @param sink     状态与日志回调，可为 null
     */
    public static void show(final Activity activity, final Sink sink) {
        if (activity == null) {
            return;
        }
        DrawerMenu.show(activity, new DrawerMenu.OnItemSelected() {
            @Override
            public void onSettings() {
                openSettings(activity, sink);
            }

            @Override
            public void onStorage() {
                openStorage(activity);
            }
        });
    }

    /** 「歌曲信息」：复用原有的歌曲信息面板。 */
    private static void openSettings(Activity activity, final Sink sink) {
        AudioMetaPanel.show(activity,
                new Runnable() {
                    @Override
                    public void run() {
                        if (sink != null) {
                            sink.setStatus("已保存");
                        }
                    }
                },
                new AudioMetaPanel.VolumeListener() {
                    @Override
                    public void onVolumeChanged(int percent) {
                        if (sink != null) {
                            sink.log("INFO", "背景音乐音量设为 " + percent + "%");
                        }
                    }
                });
    }

    /** 「对象存储」：打开独立的整页浏览界面。 */
    private static void openStorage(Activity activity) {
        try {
            Intent intent = new Intent(activity, io.github.myapp.r2.R2StorageActivity.class);
            activity.startActivity(intent);
        } catch (Throwable t) {
            // 打不开页面时忽略，不影响主界面
        }
    }
}

