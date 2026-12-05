package io.github.myapp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * 圆形图片控件 —— 播放器封面转盘用。
 *
 * 为什么自己写而不引第三方库：
 *   AIDE+ 靠手动下载 jar，引 Glide/圆形头像库容易漏依赖导致编译失败。
 *   这里只用 Canvas + BitmapShader 画圆，约 100 行，零依赖，AIDE 一定能编过。
 *
 * 绘制结构（从外到内）：
 *   1. 外圈阴影     —— 让圆盘浮起来，像真的唱片
 *   2. 描边环       —— 浅色细边，增强圆形轮廓
 *   3. 裁剪后的图片 —— 居中裁剪成正方形再画成圆
 *
 * 用法与普通 ImageView 完全一致：setImageBitmap / setImageDrawable 都能用。
 */
public class CircleImageView extends ImageView {

    /** 描边宽度（px）。 */
    private float borderWidth = 0f;
    /** 描边颜色。 */
    private int borderColor = 0x33FFFFFF;
    /** 阴影半径（px），0 表示不画阴影。 */
    private float shadowRadius = 0f;
    /** 阴影颜色。 */
    private int shadowColor = 0x40000000;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private BitmapShader shader;
    private final Matrix shaderMatrix = new Matrix();
    private float drawRadius = 0f;
    private float centerX = 0f;
    private float centerY = 0f;
    /** 源图尺寸，避免每次都从 Drawable 里取（ImageView 内部可能包装过）。 */
    private int sourceWidth = 0;
    private int sourceHeight = 0;

    public CircleImageView(Context context) {
        super(context);
        init();
    }

    public CircleImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public CircleImageView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init();
    }

    private void init() {
        setScaleType(ScaleType.CENTER_CROP);
        borderPaint.setStyle(Paint.Style.STROKE);
        shadowPaint.setStyle(Paint.Style.FILL);
    }

    /** 设置描边宽度（dp 会被自动换算成 px）。 */
    public void setBorderWidth(float px) {
        this.borderWidth = px;
        invalidate();
    }

    /** 设置描边颜色。 */
    public void setBorderColor(int color) {
        this.borderColor = color;
        invalidate();
    }

    /** 设置阴影半径（px）。 */
    public void setShadowRadius(float px) {
        this.shadowRadius = px;
        invalidate();
    }

    /** 设置阴影颜色。 */
    public void setShadowColor(int color) {
        this.shadowColor = color;
        invalidate();
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        buildShader(bm);
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        Bitmap bm = null;
        if (drawable instanceof BitmapDrawable) {
            bm = ((BitmapDrawable) drawable).getBitmap();
        }
        buildShader(bm);
    }

    /** 用位图建立圆形裁剪用的 shader。 */
    private void buildShader(Bitmap bm) {
        if (bm == null || bm.isRecycled()) {
            shader = null;
            bitmapPaint.setShader(null);
            sourceWidth = 0;
            sourceHeight = 0;
            invalidate();
            return;
        }
        sourceWidth = bm.getWidth();
        sourceHeight = bm.getHeight();
        shader = new BitmapShader(bm, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        bitmapPaint.setShader(shader);
        // 关键：设好 shader 后必须立刻算一次矩阵。
        // 否则 BitmapShader 会以「1 像素 = 1 屏幕像素」的原尺寸绘制，
        // 在几十 dp 的小圆里就只露出图片左上角一小块。
        if (getWidth() > 0 && getHeight() > 0) {
            updateGeometry();
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateGeometry();
    }

    /** 计算圆心、半径，并把 shader 缩放到正好填满圆。 */
    private void updateGeometry() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        centerX = w / 2f;
        centerY = h / 2f;
        float inset = borderWidth / 2f + shadowRadius * 0.35f;
        drawRadius = Math.min(w, h) / 2f - inset;
        if (drawRadius <= 0) drawRadius = Math.min(w, h) / 4f;

        if (shader == null) return;

        int bw = sourceWidth;
        int bh = sourceHeight;
        if (bw <= 0 || bh <= 0) {
            Bitmap bm = getBitmapFromDrawable();
            if (bm != null) {
                bw = bm.getWidth();
                bh = bm.getHeight();
                sourceWidth = bw;
                sourceHeight = bh;
            }
        }
        if (bw <= 0 || bh <= 0) return;

        float diameter = drawRadius * 2f;
        // 居中裁剪：取短边铺满，保证不变形也不留边
        float scale = diameter / Math.min(bw, bh);
        float dx = centerX - bw * scale / 2f;
        float dy = centerY - bh * scale / 2f;
        shaderMatrix.reset();
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(dx, dy);
        shader.setLocalMatrix(shaderMatrix);
    }

    /** 从当前 Drawable 取出位图。 */
    private Bitmap getBitmapFromDrawable() {
        Drawable d = getDrawable();
        if (d instanceof BitmapDrawable) {
            return ((BitmapDrawable) d).getBitmap();
        }
        return null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (shader == null) {
            // 没图就交给父类（比如显示占位文字场景由外层处理）
            super.onDraw(canvas);
            return;
        }
        if (drawRadius <= 0) updateGeometry();

        // 1. 外圈阴影（用略大的圆模拟柔和投影）
        if (shadowRadius > 0) {
            shadowPaint.setColor(shadowColor);
            canvas.drawCircle(centerX, centerY, drawRadius + shadowRadius * 0.55f, shadowPaint);
        }

        // 2. 圆形图片
        canvas.drawCircle(centerX, centerY, drawRadius, bitmapPaint);

        // 3. 描边环
        if (borderWidth > 0) {
            borderPaint.setColor(borderColor);
            borderPaint.setStrokeWidth(borderWidth);
            canvas.drawCircle(centerX, centerY, drawRadius - borderWidth / 2f, borderPaint);
        }
    }
}
