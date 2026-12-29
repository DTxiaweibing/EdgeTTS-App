package io.github.myapp;

import android.app.Activity;

/**
 * 右上角菜单：歌曲信息、对象存储、生成直播配置。
 */
public final class SettingsMenu {

    private SettingsMenu() {
    }

    public interface Sink {
        void setStatus(String text);

        void log(String level, String message);

        void onVoiceRouteChanged();
    }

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
            public void onVoiceRoute() {
                VoiceRoutePanel.show(activity, new VoiceRoutePanel.OnChanged() {
                    @Override
                    public void onChanged() {
                        if (sink != null) sink.onVoiceRouteChanged();
                    }
                });
            }

            @Override
            public void onStorage() {
                ActivityLauncher.open(activity, io.github.myapp.r2.R2StorageActivity.class);
            }

            @Override
            public void onRadioConfig() {
                ActivityLauncher.open(activity, io.github.myapp.r2.RadioConfigActivity.class);
            }
        });
    }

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
                            sink.log("INFO", "默认音量已设置为 " + percent + "%");
                        }
                    }
                });
    }
}
