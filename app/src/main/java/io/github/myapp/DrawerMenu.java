package io.github.myapp;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 左侧滑出的抽屉式菜单（歌曲信息 / 对象存储 / 生成直播配置）。
 */
final class DrawerMenu {

    interface OnItemSelected {
        void onSettings();

        void onVoiceRoute();

        void onStorage();

        void onRadioConfig();
    }

    private DrawerMenu() {
    }

    static void show(final Activity activity, final OnItemSelected listener) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        FrameLayout root = new FrameLayout(activity);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View scrim = new View(activity);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View panel = LayoutInflater.from(activity).inflate(R.layout.drawer_menu, root, false);
        // 菜单面板固定占屏幕宽度的 1/3
        int width = activity.getResources().getDisplayMetrics().widthPixels / 3;
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.MATCH_PARENT);
        panelParams.gravity = Gravity.START;
        root.addView(panel, panelParams);

        DrawerMenuBinder.bind(panel, dialog, listener);

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        dialog.show();

        panel.setTranslationX(-width);
        panel.animate().translationX(0f).setDuration(180).start();
    }
}
