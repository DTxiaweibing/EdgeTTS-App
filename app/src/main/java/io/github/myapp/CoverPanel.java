package io.github.myapp;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import java.io.File;

/**
 * 封面转盘控件管理器 —— 负责圆形封面的「显示 / 旋转 / 状态切换」。
 *
 * 两种形态：
 *   1. 没有封面  → 圆形实底 + 「插入封面」四个字（两行）
 *   2. 已有封面  → 圆形透明底 + 封面图；播放时匀速旋转，停止/暂停时定格
 *
 * 旋转实现说明：
 *   用 ObjectAnimator 转整个 View 的 rotation 属性（走硬件加速，开销极小）。
 *   圆形图片旋转时边界看不出变化（对称），但内部图像在转，视觉上就是唱片在转。
 *
 * 暂停续转：
 *   暂停时记录当前角度，续播时从该角度继续，不会跳回 0 度。
 *   停止（IDLE）时按需求「不回正」，同样定格在当前位置。
 *
 * 所有 UI 操作已自动切主线程，可在任意线程调用。
 */
public final class CoverPanel {

    /** 日志回调接口：由宿主注入，把封面旋转轨迹打进应用「运行日志」弹窗。 */
    public interface LogSink {
        void log(String msg);
    }

    /** 转一圈的时长（毫秒）。8 秒一圈，接近主流音乐 App 的观感。 */
    private static final long ROTATE_DURATION_MS = 8000L;

    /** logcat 专用 TAG，便于用 adb / logcat 单独过滤封面日志。 */
    private static final String TAG = "CoverRot";

    /** 描边宽度 dp。 */
    private static final float BORDER_DP = 1.5f;
    /** 阴影半径 dp。 */
    private static final float SHADOW_DP = 3f;
    /** 显示用封面的最大边长（解码降采样上限，防止大图 OOM）。 */
    private static final int MAX_DECODE_SIZE = 400;

    private final Context ctx;
    /** 承载圆形图片的容器（透明底，有图时可见）。 */
    private final CircleImageView ivCover;
    /** 「插入封面」文字层（无图时可见）。 */
    private final TextView tvHint;
    /** 整个控件的根 View（用于点击与旋转）。 */
    private final View root;

    private ObjectAnimator rotator;
    /** 当前定格角度，用于续转。 */
    private float currentAngle = 0f;
    /** 每圈旋转时长（毫秒）。默认 8 秒；按音频总时长动态调整，
     *  使得一首歌播完时封面正好回到 0°。 */
    private long spinDurationMs = ROTATE_DURATION_MS;
    /** 当前是否有封面图。 */
    private boolean hasImage = false;
    /**
     * 起转时的音频位置（毫秒）。封面从这一刻的 0° 起算，
     * 所以按位置对齐角度时要用 (位置 - 起转位置)，否则会带一个固定偏移，
     * 退后台回前台对齐后结尾就多转/少转几度。
     */
    private long spinStartPosMs = 0;
    /** 日志回调（MainActivity 注入）；null 则不记。 */
    private LogSink logger;
    /** 简单自增序号，方便在日志里区分 start/stop 顺序。 */
    private int logSeq = 0;

    private void logRot(String fmt, Object... args) {
        String line = (args.length == 0) ? fmt : String.format(fmt, args);
        // 进应用「运行日志」弹窗（用户可直接复制/分享）
        if (logger != null) logger.log(String.format("[%03d] ", logSeq++) + line);
        // 同时进 logcat，方便 adb logcat -s CoverRot 抓
        android.util.Log.d(TAG, line);
    }

    public CoverPanel(Context ctx, View root, CircleImageView ivCover, TextView tvHint) {
        this.ctx = ctx;
        this.root = root;
        this.ivCover = ivCover;
        this.tvHint = tvHint;

        float dens = ctx.getResources().getDisplayMetrics().density;
        ivCover.setBorderWidth(BORDER_DP * dens);
        ivCover.setShadowRadius(SHADOW_DP * dens);
        ivCover.setBorderColor(0x33FFFFFF);   // 浅白描边，压在深色图上也看得清
        ivCover.setShadowColor(0x33000000);   // 柔和投影
    }

    /** 注入日志回调（由 MainActivity 在创建封面时调用）。 */
    public void setLogSink(LogSink sink) {
        logger = sink;
        logRot("== CoverPanel 初始化 ==");
    }

    // ======================= 对外接口 =======================

    /**
     * 刷新封面显示：有封面就显示图，没有就显示文字。
     * 会在当前线程读文件，建议在主线程调用（文件只有几十 KB）。
     *
     * 注意：这会丢弃 showCover() 临时显示的图（例如从音频库加载的 mp3 内嵌封面），
     * 回到「用户自己设置的封面」或「插入封面」文字。
     * 切换文档 / 导入新文本时应该调用它，避免上一份音频的封面残留。
     */
    public void refresh() {
        byte[] cover = CoverUtil.readCover(ctx);
        if (cover != null && cover.length > 0) {
            showCover(cover);
        } else {
            showHint();
        }
    }

    /** 显示封面图并切到第二次形态。 */
    public void showCover(byte[] jpeg) {
        Bitmap bm = decodeScaled(jpeg);
        if (bm == null) {
            showHint();
            return;
        }
        hasImage = true;
        // 新封面从正位开始转：先停掉可能还在跑的上一个动画，
        // 否则动画器会继续把角度推到旧值，0° 白设了。
        boolean wasRunning = (rotator != null && rotator.isRunning());
        stopRotation();
        currentAngle = 0f;
        ivCover.setRotation(0f);
        logRot("showCover: 新图, wasRunning=%b, 角度归零", wasRunning);
        if (wasRunning) startRotation();
        ivCover.setImageBitmap(bm);
        ivCover.setVisibility(View.VISIBLE);
        tvHint.setVisibility(View.GONE);
        // 透明底：让圆盘浮在卡片上
        root.setBackground(null);
        root.setClickable(true);
    }

    /** 回到「插入封面」文字形态。 */
    public void showHint() {
        hasImage = false;
        stopRotation();
        currentAngle = 0f;
        ivCover.setRotation(0f);
        ivCover.setImageBitmap(null);
        ivCover.setVisibility(View.GONE);
        tvHint.setVisibility(View.VISIBLE);
        // 实底圆角背景，跟原来按钮一致
        root.setBackgroundResource(R.drawable.bg_cover_hint);
        root.setClickable(true);
    }

    /** 当前是否显示着封面。 */
    public boolean hasImage() {
        return hasImage;
    }

    /** 当前旋转角度（度），供日志/诊断使用。 */
    public float debugAngle() {
        return ivCover != null ? ivCover.getRotation() : -1f;
    }

    /**
     * 按播放器状态更新旋转。
     * @param playing true=播放中要转；false=暂停/停止，定格
     */
    public void updateRotation(boolean playing) {
        if (!hasImage) return;   // 没封面就不转
        logRot("updateRotation(%b): 当前角度=%.1f", playing, ivCover.getRotation());
        if (playing) startRotation();
        else stopRotation();
    }

    /**
     * 根据音频总时长动态设定每圈时长，使得播放到末尾时封面正好停在 0°。
     *
     * 算法：
     *   circles = max(1, floor(durationSec / 8))
     *   spinSeconds = durationSec / circles
     *   spinMs = spinSeconds * 1000
     *
     * 例：一首 24 秒的歌 → circles=3，每圈 8 秒 → 播完正好 3 圈回到 0°。
     *     一首 10 秒的歌 → circles=1，每圈 10 秒 → 播完停在 10/10 圈 = 0°。
     */
    public void setAudioDuration(long durationMs) {
        logRot("setAudioDuration(%d): spinMs=%d", durationMs, spinDurationMs);
        if (durationMs <= 0) { spinDurationMs = ROTATE_DURATION_MS; return; }
        double durSec = durationMs / 1000.0;
        int circles = (int) Math.floor(durSec / 8.0);
        if (circles < 1) circles = 1;
        double spinSec = durSec / circles;
        long ms = (long) (spinSec * 1000.0);
        if (ms < 1000) ms = ROTATE_DURATION_MS;
        if (ms == spinDurationMs) {
            logRot("setAudioDuration: 周期不变，跳过");
            return;
        }
        spinDurationMs = ms;
        // 从头计划的转速：起转位置记为 0（真正起转时 setSpinForRemaining 会再校准）
        spinStartPosMs = 0;

        // 如果已经在转（播放先于 prepare 完成），用新周期从当前角度重开，
        // 否则这一首会用上一首的转速转到底，末尾就对不齐了。
        if (rotator != null && rotator.isRunning()) {
            logRot("setAudioDuration: 新周期=%dms，从当前角度=%.1f 重开", ms, ivCover.getRotation());
            try {
                currentAngle = ivCover.getRotation();
                rotator.cancel();
                rotator = null;
                startRotation();
            } catch (Throwable ignored) {}
        }
    }

    /**
     * 把封面角度同步到音频的某个播放位置。
     *
     * 为什么要同步：暂停/继续之后，封面已经转了多久和音频播到哪儿
     * 就不一致了；不校正的话，歌放完封面会停在任意角度。
     * 按「位置 ÷ 每圈时长」算出该有的角度，直接从那里接着转。
     *
     * @param positionMs 当前播放位置（毫秒）
     */
    public void syncToPosition(long positionMs) {
        if (!hasImage || spinDurationMs <= 0) return;
        long pos = positionMs - spinStartPosMs;
        if (pos < 0) pos = 0;
        long mod = pos % spinDurationMs;
        if (mod < 0) mod = 0;
        float angle = (float) ((double) mod * 360.0 / (double) spinDurationMs);
        boolean wasRunning = (rotator != null && rotator.isRunning());
        logRot("syncToPosition(%d): 起转=%d 上次角=%.1f → 目标角=%.1f, wasRunning=%b",
            positionMs, spinStartPosMs, ivCover.getRotation(), angle, wasRunning);
        stopRotation();
        currentAngle = angle;
        ivCover.setRotation(angle);
        if (wasRunning) startRotation();
    }

    /**
     * 播放中跟随真实播放位置校正角度。
     *
     * 为什么要校正：转速是按（估算/实测）总时长算的，而动画是按真实流逝时间跑的，
     * 两者一旦有偏差（合并文件的 getDuration 是估算值），越播偏得越多，
     * 到结尾就可能停在 90° 这种任意角度。
     * 平时不打扰动画；只有偏差超过阈值才用真实位置重算角度并续转。
     *
     * @param positionMs 播放器当前真实位置（毫秒）
     */
    public void trackPosition(long positionMs) {
        if (!hasImage || spinDurationMs <= 0) return;
        long pos = positionMs - spinStartPosMs;
        if (pos < 0) pos = 0;
        long mod = pos % spinDurationMs;
        if (mod < 0) mod = 0;
        float angle = (float) ((double) mod * 360.0 / (double) spinDurationMs);
        float cur = ivCover.getRotation() % 360f;
        if (cur < 0) cur += 360f;
        float diff = Math.abs(angle - cur);
        if (diff > 180f) diff = 360f - diff;
        // 偏差超过 5° 才校正一次，避免每个 tick 都重开动画
        if (diff >= 5f) {
            logRot("trackPosition(%d): 目标角=%.1f 当前角=%.1f 偏差=%.1f ≥5° → 校正",
                positionMs, angle, cur, diff);
            syncToPosition(positionMs);
        }
    }

    /**
     * 已知「音频已播 playedMs」时才起转时调用。
     *
     * 圈数按「总时长 - 已播时长」算（不是按整首时长），再把这段剩余时长
     * 均分到圈数上：播完那一刻封面正好落在 0°。
     * 例：46.296s 的歌，起转时已播 69ms → 剩余 46.227s → 5 圈 → 每圈 9245ms。
     */
    public void setSpinForRemaining(long totalMs, long playedMs) {
        if (totalMs <= 0) return;
        long remainMs = totalMs - playedMs;
        if (remainMs < 1000) remainMs = 1000;   // 兜底，避免除以 0 圈
        double remainSec = remainMs / 1000.0;
        int circles = (int) Math.floor(remainSec / 8.0);
        if (circles < 1) circles = 1;
        long ms = remainMs / circles;
        if (ms < 1000) ms = ROTATE_DURATION_MS;
        spinDurationMs = ms;
        // 记录起转位置：之后按位置对齐时用 (位置 - 起转位置) 算角度
        spinStartPosMs = playedMs;
        logRot("setSpinForRemaining: 总=%d 已播=%d 剩余=%d → 圈数=%d, 每圈=%dms",
            totalMs, playedMs, remainMs, circles, ms);
    }

    /**
     * 重置旋转到正位（换音频 / 自然播完时调用）。
     */
    public void resetRotation() {
        logRot("resetRotation: 当前角=%.1f → 归零", ivCover.getRotation());
        stopRotation();
        currentAngle = 0f;
        if (ivCover != null) ivCover.setRotation(0f);
    }

    // ======================= 旋转控制 =======================

    /** 开始（或续）旋转。 */
    private void startRotation() {
        if (!hasImage) return;
        if (rotator != null && rotator.isRunning()) {
            logRot("startRotation: 已在转，忽略");
            return;   // 已在转，避免重复启动
        }
        logRot("startRotation: 起点=%.1f 终点=%.1f 周期=%dms", currentAngle, currentAngle + 360f, spinDurationMs);

        // 关键：起始值必须取自当前定格角度，否则续播时会从 135° 猛地跳回 0°。
        // 结束值取 currentAngle + 360，视觉上首尾相接；配合 RESTART 重复模式
        // 每一轮结束后回到 currentAngle，正好与上一轮末尾等价，看不出接缝。
        if (rotator != null) {
            try { rotator.cancel(); } catch (Throwable ignored) {}
        }
        rotator = ObjectAnimator.ofFloat(ivCover, "rotation", currentAngle, currentAngle + 360f);
        rotator.setDuration(spinDurationMs);
        rotator.setInterpolator(new LinearInterpolator());
        rotator.setRepeatCount(ValueAnimator.INFINITE);
        rotator.setRepeatMode(ValueAnimator.RESTART);
        rotator.start();
        logRot("startRotation: 已启动");
    }

    /** 停止旋转并定格在当前角度（不回正）。 */
    private void stopRotation() {
        if (rotator == null) return;
        if (!rotator.isRunning()) return;
        currentAngle = ivCover.getRotation();     // 记录当前角度
        try { rotator.cancel(); } catch (Throwable ignored) {}
        ivCover.setRotation(currentAngle);        // cancel 可能重置，这里再钉一次
        logRot("stopRotation: 定格在 %.1f", currentAngle);
    }

    /** 彻底释放（Activity 销毁时调用，避免动画泄漏）。 */
    public void release() {
        try {
            if (rotator != null) {
                rotator.cancel();
                rotator = null;
            }
        } catch (Throwable ignored) {}
    }

    // ======================= 图片解码 =======================

    /**
     * 把 JPEG 字节解码成位图，带降采样上限。
     *
     * 为什么要限制：别人发来的 mp3 里可能嵌了 2000×2000 的大图，
     * 直接解码要占 16MB 内存，低端机可能直接 OOM。
     *
     * @return 解码失败返回 null
     */
    private Bitmap decodeScaled(byte[] data) {
        if (data == null || data.length == 0) return null;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, probe);
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return null;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = calcSampleSize(probe.outWidth, probe.outHeight, MAX_DECODE_SIZE);
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 算 inSampleSize，保证解码结果不小于目标尺寸但尽量小。 */
    private static int calcSampleSize(int w, int h, int target) {
        int sample = 1;
        int minSide = Math.min(w, h);
        while (minSide / (sample * 2) >= target) sample *= 2;
        return sample;
    }
}
