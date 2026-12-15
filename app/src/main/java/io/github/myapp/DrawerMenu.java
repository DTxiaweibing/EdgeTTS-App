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
import android.widget.LinearLayout;

/**
 * 左侧滑出的抽屉式菜单：歌曲信息 / 对象存储。
 *
 * <p>不用 AlertDialog 的选项列表（那是弹窗样式），改成贴左边缘的抽屉：
 * 半透明遮罩 + 左侧面板，点遮罩或选中某项后收起。
 *
 * <p>没有用 DrawerLayout（AndroidX 依赖），用全屏透明 Dialog 模拟，
 * 这样 AIDE 离线打包不需要引入任何新库。
 */
final class DrawerMenu {

    /** 选择结果回调。 */
    interface OnItemSelected {
        void onSettings();

        void onStorage();
    }

    private DrawerMenu() {
    }

    /**
     * 弹出抽屉菜单。
     *
     * @param activity 宿主
     * @param listener 选择回调
     */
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

        // 半透明遮罩：点在面板外就关闭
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

        // 左侧面板：宽度取屏幕 72%
        View panel = LayoutInflater.from(activity).inflate(R.layout.drawer_menu, root, false);
        int width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.72f);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.MATCH_PARENT);
        panelParams.gravity = Gravity.START;
        root.addView(panel, panelParams);

        // 选中后先收抽屉再打开目标界面
        View.OnClickListener onSettings = new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
                if (listener != null) {
                    listener.onSettings();
                }
            }
        };
        View.OnClickListener onStorage = new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
                if (listener != null) {
                    listener.onStorage();
                }
            }
        };
        panel.findViewById(R.id.tvDrawerSettings).setOnClickListener(onSettings);
        panel.findViewById(R.id.tvDrawerStorage).setOnClickListener(onStorage);

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        dialog.show();

        // 从左侧滑入：面板初始偏移到屏幕外，再动画回 0
        panel.setTranslationX(-width);
        panel.animate().translationX(0f).setDuration(180).start();
    }
}

