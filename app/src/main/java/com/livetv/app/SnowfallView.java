package com.livetv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * 2027 新年主题背景装饰层（始终位于内容下方，不拦截焦点 / 触摸）：
 * <ul>
 *   <li>海报风格的金色大字「2027」与毛笔书法体「新年快乐」（鎏金渐变 + 深红投影，倾斜排版，不使用方框徽章）；</li>
 *   <li>逐帧轻量动画：六角雪花、细雪与闪烁的金色星点。</li>
 * </ul>
 * 其他主题下不会创建本视图。手机（compact）与电视横屏各自计算版面位置。
 */
class SnowfallView extends View {

    private static final int FLAKE_COUNT = 26;
    private static final int DOT_COUNT = 20;
    private static final int SPARK_COUNT = 10;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float[] baseX = new float[FLAKE_COUNT];
    private final float[] baseY = new float[FLAKE_COUNT];
    private final float[] speed = new float[FLAKE_COUNT];
    private final float[] sizeDp = new float[FLAKE_COUNT];
    private final float[] phase = new float[FLAKE_COUNT];
    private final float[] spin = new float[FLAKE_COUNT];
    private final int[] alpha = new int[FLAKE_COUNT];
    private final float[] swayArr = new float[FLAKE_COUNT];

    private final float[] dotX = new float[DOT_COUNT];
    private final float[] dotY = new float[DOT_COUNT];
    private final float[] dotSpeed = new float[DOT_COUNT];
    private final float[] dotAlpha = new float[DOT_COUNT];

    private final float[] sparkX = new float[SPARK_COUNT];
    private final float[] sparkY = new float[SPARK_COUNT];
    private final float[] sparkPhase = new float[SPARK_COUNT];
    private final float[] sparkSpeed = new float[SPARK_COUNT];
    private final float[] sparkSizeDp = new float[SPARK_COUNT];

    private final float[] lineX = new float[9];
    private final float[] lineY = new float[9];
    private final float[] lineX2 = new float[9];
    private final float[] lineY2 = new float[9];

    // ---- poster geometry (px, recomputed on size change)
    private boolean compact;
    private float unit;          // 装饰基准单位 ≈ min(w,h) * 3.6%
    private float yrCx, yrCy, yrTs;
    private float nyCx, nyCy, nyTs;

    private Shader yrShader;
    private Shader nyShader;

    private static final String NY_TEXT = "新年快乐";
    private static Typeface brushTypeface;
    private static boolean brushTried;

    private boolean running = false;
    private long startAt = 0L;

    SnowfallView(Context c) {
        super(c);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setFocusable(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        Random r = new Random(20270101L);
        float[] weights = {0.34f, 0.36f, 0.20f, 0.10f};
        for (int i = 0; i < FLAKE_COUNT; i++) {
            baseX[i] = r.nextFloat();
            baseY[i] = r.nextFloat();
            speed[i] = 0.012f + r.nextFloat() * 0.026f;
            float pick = r.nextFloat();
            float acc = 0f;
            int bucket = 0;
            for (int b = 0; b < weights.length; b++) {
                acc += weights[b];
                if (pick <= acc) {
                    bucket = b;
                    break;
                }
            }
            sizeDp[i] = 3.2f + bucket * 1.9f + r.nextFloat() * 1.1f;
            phase[i] = r.nextFloat() * 6.2831853f;
            spin[i] = (r.nextFloat() - 0.5f) * 0.55f;
            alpha[i] = 34 + bucket * 13 + r.nextInt(12);
            swayArr[i] = 0.010f + r.nextFloat() * 0.016f;
        }
        for (int i = 0; i < DOT_COUNT; i++) {
            dotX[i] = r.nextFloat();
            dotY[i] = r.nextFloat();
            dotSpeed[i] = 0.02f + r.nextFloat() * 0.035f;
            dotAlpha[i] = 60 + r.nextInt(70);
        }
        for (int i = 0; i < SPARK_COUNT; i++) {
            sparkX[i] = r.nextFloat();
            sparkY[i] = r.nextFloat();
            sparkPhase[i] = r.nextFloat() * 6.2831853f;
            sparkSpeed[i] = 0.014f + r.nextFloat() * 0.020f;
            sparkSizeDp[i] = 2.6f + r.nextFloat() * 2.2f;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        Context c = getContext();
        compact = Ui.isCompact(c);
        float u = Math.min(w, h);
        unit = Math.max(Ui.dpf(c, 24f), u * 0.036f);
        yrTs = u * 0.138f;
        // 「新年快乐」毛笔字：手机缩小放在品牌与大年份之间，电视放在搜索与年份之间的留白处
        nyTs = compact ? u * 0.074f : u * 0.104f;

        // 海报主标题「2027」：右上角、逆时针倾斜
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        paint.setTextSize(yrTs);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSkewX(0f);
        paint.setLetterSpacing(0f);
        float tw = paint.measureText("2027");
        float right = compact ? w - Math.max(Ui.dpf(c, 14f), u * 0.035f) : w - w * 0.078f;
        yrCy = compact ? h * 0.076f : h * 0.104f;
        yrCx = right - tw * 0.5f;

        // 「新年快乐」：横向四字，位于大年份左侧（紧邻但不重叠），尽量落在顶部状态栏留白内，不压住分类标签行
        nyCx = compact ? w * 0.405f : w * 0.552f;
        nyCy = compact ? h * 0.072f : h * 0.106f;

        yrShader = new LinearGradient(0, -yrTs * 0.78f, 0, yrTs * 0.24f,
                new int[]{0xE6FFF3C4, 0xD9FFD166, 0xC2E2A03C, 0x99A5661E},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        nyShader = new LinearGradient(0, -nyTs * 0.86f, 0, nyTs * 0.16f,
                new int[]{0xFFFFFEF6, 0xFFFFF2C4, 0xFFFAD983, 0xFFE7B357},
                new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP);
    }

    /** 毛笔书法体（Ma Shan Zheng 子集，仅含「新年快乐」四字，SIL OFL 1.1）；缺失时退回衬线粗体。 */
    private static Typeface brushTypeface(Context c) {
        if (!brushTried) {
            brushTried = true;
            try {
                brushTypeface = Typeface.createFromAsset(c.getApplicationContext().getAssets(), "fonts/NewYearBrush.ttf");
            } catch (Throwable t) {
                brushTypeface = null;
            }
        }
        return brushTypeface != null ? brushTypeface : Typeface.create("serif", Typeface.BOLD);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (startAt == 0L) startAt = SystemClock.uptimeMillis();
        updateRunning();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateRunning();
    }

    private void updateRunning() {
        boolean should = isAttachedToWindow() && getWindowVisibility() == VISIBLE;
        if (should == running) return;
        running = should;
        if (running) {
            if (startAt == 0L) startAt = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || unit <= 0f) return;
        Context c = getContext();
        float t = (SystemClock.uptimeMillis() - startAt) / 1000f;

        // ---- 静态海报层：金色大字「2027」+ 毛笔「新年快乐」
        drawPoster(canvas);

        // ---- 动态层：细雪
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        float dotR = Math.max(1.2f, Ui.dpf(c, 0.85f));
        for (int i = 0; i < DOT_COUNT; i++) {
            float y = (dotY[i] + t * dotSpeed[i]) % 1.06f;
            float x = (dotX[i] + (float) Math.sin(t * 0.35f + i) * 0.012f) * w;
            paint.setColor(Color.argb((int) dotAlpha[i], 255, 244, 224));
            canvas.drawCircle(x, (y - 0.03f) * h, dotR, paint);
        }

        // 闪烁的金色星点
        for (int i = 0; i < SPARK_COUNT; i++) {
            float y = (sparkY[i] + t * sparkSpeed[i]) % 1.06f - 0.02f;
            float x = (sparkX[i] + (float) Math.sin(t * 0.5f + i * 1.7f) * 0.02f) * w;
            float twinkle = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * 1.6f + sparkPhase[i]));
            int a = (int) (200f * twinkle);
            float r = Ui.dpf(c, sparkSizeDp[i]);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(1.2f, r * 0.34f));
            paint.setColor(Color.argb(a, 255, 226, 148));
            canvas.drawLine(x - r, y * h, x + r, y * h, paint);
            canvas.drawLine(x, y * h - r, x, y * h + r, paint);
        }

        // ---- 六角雪花：3 条主轴 + 每轴两对分枝
        paint.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < FLAKE_COUNT; i++) {
            float yNorm = (baseY[i] + t * speed[i]) % 1.08f - 0.04f;
            float cx = (baseX[i] + (float) Math.sin(t * 0.45f + phase[i]) * swayArr[i]) * w;
            float cy = yNorm * h;
            float rad = Ui.dpf(c, sizeDp[i]);
            float rot = phase[i] * 57.29578f + t * spin[i] * 57.29578f;
            float sw = Math.max(1.2f, rad * 0.17f);
            int col = Color.argb(alpha[i], 255, 238, 208);
            buildFlake(cx, cy, rad, rot);
            paint.setStrokeWidth(sw);
            paint.setColor(col);
            for (int k = 0; k < 9; k++) {
                canvas.drawLine(lineX[k], lineY[k], lineX2[k], lineY2[k], paint);
            }
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, sw * 0.9f, paint);
            paint.setStyle(Paint.Style.STROKE);
        }

        if (running) postInvalidateOnAnimation();
    }

    // ================================================================ poster text

    private void drawPoster(Canvas canvas) {
        // 「2027」——粗体窄字，逆时针 -8° 倾斜，金色渐变 + 细描边
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        paint.setTextSize(yrTs);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSkewX(-0.09f);
        paint.setLetterSpacing(0f);

        canvas.save();
        canvas.translate(yrCx, yrCy + yrTs * 0.35f);
        canvas.rotate(-8f);
        paint.setShader(yrShader);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawText("2027", 0f, 0f, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1.4f, yrTs * 0.016f));
        paint.setColor(0x55FFF0C0);
        canvas.drawText("2027", 0f, 0f, paint);
        canvas.restore();

        // 「新年快乐」——毛笔书法体，整体微倾，像海报题字：暖金光晕 + 深红投影 + 鎏金渐变 + 细描边
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(brushTypeface(getContext()));
        paint.setTextSize(nyTs);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSkewX(0f);
        paint.setLetterSpacing(0f);
        float step = nyTs * 1.03f;
        canvas.save();
        canvas.translate(nyCx, nyCy + nyTs * 0.34f);
        canvas.rotate(-6f);
        // 逐字绘制：轻微的高低 / 倾角变化，接近手写春联的自然错落
        final float[] dy = {0f, 0.035f, -0.02f, 0.02f};
        final float[] rot = {-3.5f, 1.5f, -1.5f, 2.5f};
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < 4; i++) {
                float cx = (i - 1.5f) * step;
                canvas.save();
                canvas.translate(cx, dy[i] * nyTs);
                canvas.rotate(rot[i]);
                if (pass == 0) {
                    // 深红投影 + 鎏金渐变字面
                    paint.setStyle(Paint.Style.FILL);
                    paint.setShader(nyShader);
                    paint.setShadowLayer(nyTs * 0.075f, nyTs * 0.04f, nyTs * 0.06f, 0xCC3A0808);
                    canvas.drawText(NY_TEXT, i, i + 1, 0f, 0f, paint);
                    paint.clearShadowLayer();
                } else {
                    // 极细的暗金描边，让字在酒红底上更立体
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(1.1f, nyTs * 0.016f));
                    paint.setColor(0x88FFE7A8);
                    canvas.drawText(NY_TEXT, i, i + 1, 0f, 0f, paint);
                }
                canvas.restore();
            }
        }
        canvas.restore();

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSkewX(0f);
        paint.setLetterSpacing(0f);
    }

    // ================================================================ snowflake geometry

    private void buildFlake(float cx, float cy, float rad, float rotDeg) {
        double rot = Math.toRadians(rotDeg);
        for (int axis = 0; axis < 3; axis++) {
            double a = rot + axis * Math.PI / 3.0;
            float dx = (float) Math.cos(a);
            float dy = (float) Math.sin(a);
            lineX[axis] = cx - dx * rad;
            lineY[axis] = cy - dy * rad;
            lineX2[axis] = cx + dx * rad;
            lineY2[axis] = cy + dy * rad;
        }
        int idx = 3;
        for (int axis = 0; axis < 3; axis++) {
            double a = rot + axis * Math.PI / 3.0;
            float dx = (float) Math.cos(a);
            float dy = (float) Math.sin(a);
            float bx = cx + dx * rad * 0.62f;
            float by = cy + dy * rad * 0.62f;
            float len = rad * 0.34f;
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                double ba = a + sgn * Math.PI / 3.0;
                // 分枝朝雪花中心方向略微偏转，形成经典的六角冰晶
                lineX[idx] = bx;
                lineY[idx] = by;
                lineX2[idx] = bx + (float) Math.cos(ba) * len * 0.82f + dx * len * 0.28f;
                lineY2[idx] = by + (float) Math.sin(ba) * len * 0.82f + dy * len * 0.28f;
                idx++;
            }
        }
    }
}
