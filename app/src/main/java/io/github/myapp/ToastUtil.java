package io.github.myapp;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 统一提示浮层 —— 贴在文本输入框内部的下边缘显示。
 *
 * 为什么不用系统 Toast：
 *   系统 Toast 的位置由系统接管，Android 11 起文本 Toast 改由 SystemUI 渲染，
 *   setGravity() 在部分版本/机型上会被忽略，导致「改了位置却没生效」。
 *   这里改成在 Activity 自己的布局里加一层浮层，位置完全可控，全版本一致。
 *
 * 外观尽量贴近系统 Toast：深色圆角半透明底 + 白字，淡入淡出。
 *
 * 定位算法：
 *   取文本输入框在屏幕上的坐标，把浮层的「底边」放在
 *   输入框底边上方 N dp 处，水平对齐输入框中心。
 *   即：浮层完整落在输入框内部，紧贴其下沿。
 *
 * 安全兜底：
 *   - 非主线程调用 → 自动 post 到主线程
 *   - 输入框还没布局好 → 等一次 post 后重试
 *   - 输入框为 null（比如工具类里没有基准）→ 退回屏幕底部居中
 *   - 任何异常都静默忽略，绝不让提示影响主流程
 */
public final class ToastUtil {

    private ToastUtil() {}

    /** 距输入框底边的间距（dp）：贴着但不压线。 */
    private static final int EDGE_MARGIN_DP = 10;
    /** 浮层左右最多占 Activity 宽度的比例。 */
    private static final float MAX_WIDTH_RATIO = 0.86f;
    /** 短提示显示时长（毫秒）。 */
    private static final int SHORT_MS = 1800;
    /** 长提示显示时长（毫秒）。 */
    private static final int LONG_MS = 3200;
    /** 淡入 / 淡出时长。 */
    private static final int FADE_IN_MS = 120;
    private static final int FADE_OUT_MS = 200;
    /** 没有基准 View 时，浮层距屏幕底部的距离（dp）。 */
    private static final int FALLBACK_BOTTOM_DP = 72;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** 当前正在显示的浮层，保证同时只有一个。 */
    private static TextView currentView;
    /** 取消上一个浮层用的任务。 */
    private static Runnable pendingRemove;

    /**
     * 在文本输入框内部下边缘显示提示（短）。
     */
    public static void show(Activity activity, View anchor, CharSequence text) {
        show(activity, anchor, text, Toast.LENGTH_SHORT);
    }

    /**
     * 在文本输入框内部下边缘显示提示。
     *
     * @param anchor   定位基准（通常是文本输入框）；null 时用屏幕底部居中
     * @param duration Toast.LENGTH_SHORT / Toast.LENGTH_LONG
     */
    public static void show(final Activity activity, final View anchor,
                            final CharSequence text, final int duration) {
        if (activity == null || text == null) return;
        final boolean longOne = (duration == Toast.LENGTH_LONG);

        if (Looper.myLooper() != Looper.getMainLooper()) {
            // 后台线程调用：切到主线程
            UI.post(new Runnable() {
                @Override public void run() { show(activity, anchor, text, duration); }
            });
            return;
        }
        try {
            showInternal(activity, anchor, text, longOne, true);
        } catch (Throwable ignored) {}
    }

    /**
     * @param allowRetry 布局还没测量好时是否重试一次
     */
    private static void showInternal(final Activity activity, final View anchor,
                                     final CharSequence text, final boolean longOne,
                                     final boolean allowRetry) {
        ViewGroup root = getContentRoot(activity);
        if (root == null) return;

        // Activity 还没完成布局：等下一帧再试一次
        if (root.getWidth() <= 0 || root.getHeight() <= 0) {
            if (allowRetry) {
                root.post(new Runnable() {
                    @Override public void run() {
                        try {
                            showInternal(activity, anchor, text, longOne, false);
                        } catch (Throwable ignored) {}
                    }
                });
            }
            return;
        }

        dismissCurrent();

        final float dens = activity.getResources().getDisplayMetrics().density;
        final TextView tv = buildView(activity, text, dens);

        final int margin = (int) (EDGE_MARGIN_DP * dens + 0.5f);
        final int maxWidth = root.getWidth() - margin * 2;

        // 给 TextView 自己设一个最大宽度：超长文本会换行，而不是撑出屏幕。
        // 关键是这个上限在「测量」和「正式布局」两个阶段都生效，
        // 两次量出来的宽度才会一致。
        tv.setMaxWidth(maxWidth);

        // 先量一次，只为了拿到高度来决定纵向位置
        int wSpec = View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST);
        int hSpec = View.MeasureSpec.makeMeasureSpec(root.getHeight(), View.MeasureSpec.AT_MOST);
        tv.measure(wSpec, hSpec);
        final int h = tv.getMeasuredHeight();

        int top;
        boolean anchored = false;
        try {
            if (anchor != null && anchor.isAttachedToWindow()
                && anchor.getWidth() > 0 && anchor.getHeight() > 0) {
                int[] aLoc = new int[2];
                int[] rLoc = new int[2];
                anchor.getLocationOnScreen(aLoc);
                root.getLocationOnScreen(rLoc);
                // 还没完成布局时坐标会是 0,0，别硬算
                if (aLoc[0] != 0 || aLoc[1] != 0) {
                    int anchorBottomInRoot = (aLoc[1] - rLoc[1]) + anchor.getHeight();
                    // 目标：浮层底边 = 输入框底边 - margin
                    top = anchorBottomInRoot - h - margin;
                    anchored = true;
                } else {
                    top = 0;
                }
            } else {
                top = 0;
            }
        } catch (Throwable t) {
            top = 0;
            anchored = false;
        }

        if (!anchored) {
            // 没有基准：屏幕底部
            top = root.getHeight() - h - (int) (FALLBACK_BOTTOM_DP * dens);
        }

        // 只收敛纵向；横向交给 FrameLayout 居中，不手算
        if (top < margin) top = margin;
        if (top + h > root.getHeight() - margin) top = root.getHeight() - h - margin;

        // 关键修复：横向用 CENTER_HORIZONTAL 让父布局自己居中。
        // 之前是用「测量宽度 / 2」手动算 leftMargin，而真实宽度要等
        // 布局阶段才最终确定，两者一旦有偏差，整个浮层就会整体偏移，
        // 表现为「右边超出屏幕、左边压在输入框中间」。
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = top;
        lp.leftMargin = margin;
        lp.rightMargin = margin;

        root.addView(tv, lp);
        currentView = tv;

        // 淡入
        tv.setAlpha(0f);
        tv.animate().alpha(1f).setDuration(FADE_IN_MS).start();

        // 到点淡出并移除
        final long showMs = longOne ? LONG_MS : SHORT_MS;
        Runnable remove = new Runnable() {
            @Override public void run() {
                try {
                    tv.animate().alpha(0f).setDuration(FADE_OUT_MS)
                        .withEndAction(new Runnable() {
                            @Override public void run() { removeViewSafely(tv); }
                        }).start();
                } catch (Throwable t) {
                    removeViewSafely(tv);
                }
            }
        };
        pendingRemove = remove;
        UI.postDelayed(remove, showMs);
    }

    /** 构造外观类似系统 Toast 的文本浮层。 */
    private static TextView buildView(Activity activity, CharSequence text, float dens) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setLineSpacing(0f, 1.2f);
        int padH = (int) (14 * dens);
        int padV = (int) (9 * dens);
        tv.setPadding(padH, padV, padH, padV);
        tv.setMaxLines(6);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD9000000);          // 深色半透明，接近系统 Toast
        bg.setCornerRadius(10 * dens);
        tv.setBackground(bg);

        // 浮层不拦截触摸，避免挡住输入框操作
        tv.setClickable(false);
        tv.setFocusable(false);
        tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return tv;
    }

    /** 取 Activity 的内容根布局（android.R.id.content 是 FrameLayout）。 */
    private static ViewGroup getContentRoot(Activity activity) {
        try {
            View v = activity.findViewById(android.R.id.content);
            if (v instanceof ViewGroup) return (ViewGroup) v;
        } catch (Throwable ignored) {}
        return null;
    }

    /** 移除上一个还没消失的浮层。 */
    private static void dismissCurrent() {
        try {
            if (pendingRemove != null) {
                UI.removeCallbacks(pendingRemove);
                pendingRemove = null;
            }
            if (currentView != null) {
                removeViewSafely(currentView);
                currentView = null;
            }
        } catch (Throwable ignored) {}
    }

    /** 安全地从父布局移除，重复调用也不会抛异常。 */
    private static void removeViewSafely(TextView tv) {
        if (tv == null) return;
        try {
            ViewGroup parent = (ViewGroup) tv.getParent();
            if (parent != null) parent.removeView(tv);
        } catch (Throwable ignored) {}
        if (currentView == tv) currentView = null;
    }

    /** Activity 销毁时清掉未执行的延时任务，避免持引用。 */
    public static void release() {
        try {
            if (pendingRemove != null) {
                UI.removeCallbacks(pendingRemove);
                pendingRemove = null;
            }
            if (currentView != null) {
                removeViewSafely(currentView);
                currentView = null;
            }
        } catch (Throwable ignored) {}
    }
}
