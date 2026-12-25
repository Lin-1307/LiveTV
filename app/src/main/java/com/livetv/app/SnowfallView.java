package com.livetv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * 2027 新年主题背景装饰层（始终位于内容下方，不拦截焦点 / 触摸）：
 * <ul>
 *   <li>海报风格的金色大字「2027」与竖排「羊年」——直接绘制在背景上（带倾斜角度与渐变描边，不使用方框徽章）；</li>
 *   <li>从顶部垂下的两串鞭炮（红筒金边 + 金色挂绳 + 底部火花）；</li>
 *   <li>逐帧轻量动画：六角雪花、细雪与闪烁的金色星点。</li>
 * </ul>
 * 其他主题下不会创建本视图。手机（compact）与电视横屏各自计算版面位置。
 */
class SnowfallView extends View {

    private static final int FLAKE_COUNT = 26;
    private static final int DOT_COUNT = 20;
    private static final int SPARK_COUNT = 10;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();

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
    private float znX, znY, znTs;
    private final float[] fcX = new float[2];
    private final float[] fcLen = new float[2];
    private static final int FC_COUNT_A = 8;
    private static final int FC_COUNT_B = 6;

    private Shader yrShader;
    private Shader znShader;
    private Shader bodyShader;
    private Shader bandShader;
    private Shader glowShader;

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
        znTs = u * 0.064f;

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
        // 竖排「羊年」：紧贴大字左侧，像海报的落款
        znX = right - tw - znTs * 0.74f;
        znY = compact ? h * 0.074f : h * 0.100f;

        // 两串鞭炮：手机挂在品牌与大字之间的空白处；电视挂在搜索与大字之间
        if (compact) {
            fcX[0] = w * 0.405f;
            fcX[1] = w * 0.492f;
        } else {
            fcX[0] = w * 0.526f;
            fcX[1] = w * 0.568f;
        }
        fcLen[0] = unit * 8.6f;
        fcLen[1] = unit * 6.9f;

        yrShader = new LinearGradient(0, -yrTs * 0.78f, 0, yrTs * 0.24f,
                new int[]{0xE6FFF3C4, 0xD9FFD166, 0xC2E2A03C, 0x99A5661E},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        znShader = new LinearGradient(0, -znTs * 1.15f, 0, znTs * 1.15f,
                new int[]{0xEBFFF0B8, 0xDBFFD166, 0xBBD08F35},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        bodyShader = new LinearGradient(0, -unit * 0.25f, 0, unit * 0.25f,
                new int[]{0xFFF25440, 0xFFDB2B20, 0xFF9C1612},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        bandShader = new LinearGradient(0, -unit * 0.25f, 0, unit * 0.25f,
                new int[]{0xFFFFEDAA, 0xFFE9B54C, 0xFFB07720},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        glowShader = new RadialGradient(0, 0, unit * 0.52f,
                new int[]{0x99FFD166, 0x33FF9A3C, 0x00FF9A3C},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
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

        // ---- 静态海报层：金色大字 + 鞭炮
        drawPoster(canvas);
        drawFirecrackers(canvas);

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

        // 竖排「羊年」——衬线粗体，像春联落款
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create("serif", Typeface.BOLD));
        paint.setTextSize(znTs);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSkewX(0.04f);
        float y1 = -znTs * 0.56f + znTs * 0.35f;
        float y2 = znTs * 0.54f + znTs * 0.35f;

        canvas.save();
        canvas.translate(znX, znY);
        canvas.rotate(-8f);
        paint.setShader(znShader);
        canvas.drawText("羊", 0f, y1, paint);
        canvas.drawText("年", 0f, y2, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1.2f, znTs * 0.030f));
        paint.setColor(0x44FFE9A8);
        canvas.drawText("羊", 0f, y1, paint);
        canvas.drawText("年", 0f, y2, paint);
        canvas.restore();

        paint.setTextSkewX(0f);
        paint.setLetterSpacing(0f);
    }

    // ================================================================ firecrackers

    private void drawFirecrackers(Canvas canvas) {
        drawFirecrackerString(canvas, fcX[0], fcLen[0], FC_COUNT_A);
        drawFirecrackerString(canvas, fcX[1], fcLen[1], FC_COUNT_B);
    }

    private void drawFirecrackerString(Canvas canvas, float topX, float totalLen, int count) {
        float u = unit;
        float sway = u * 0.16f;
        float mainL = u * 1.30f;
        float mainW = u * 0.50f;
        float bottomY = totalLen - u * 0.42f - mainL;   // 底部竖挂大鞭炮的顶端
        float cordEndY = bottomY + mainL * 0.22f;       // 挂绳没入大鞭炮

        // 金色挂绳（轻微弧线）
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(1.8f, u * 0.06f));
        paint.setColor(0xE6E8B24A);
        Path cord = new Path();
        cord.moveTo(topX, 0f);
        cord.cubicTo(topX + sway, cordEndY * 0.34f, topX - sway, cordEndY * 0.68f, topX, cordEndY);
        canvas.drawPath(cord, paint);

        // 顶部金珠 + 红结
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xCCFFD166);
        canvas.drawCircle(topX, u * 0.16f, u * 0.11f, paint);
        paint.setColor(0xFFD4281F);
        tmpRect.set(topX - u * 0.13f, u * 0.26f, topX + u * 0.13f, u * 0.52f);
        canvas.drawRoundRect(tmpRect, u * 0.07f, u * 0.07f, paint);
        paint.setColor(0xAAFFE08A);
        canvas.drawRect(topX - u * 0.13f, u * 0.37f, topX + u * 0.13f, u * 0.40f, paint);

        // 左右交错的鞭炮筒（红筒金边）
        float L = u * 1.02f;
        float W = u * 0.36f;
        float startY = u * 0.46f;
        float step = u * 0.78f;
        for (int i = 0; i < count; i++) {
            float yc = startY + i * step;
            float t = cordEndY > 0f ? Math.min(1f, yc / cordEndY) : 0f;
            float xo = topX + 3f * t * (1f - t) * (1f - 2f * t) * sway;
            boolean right = (i % 2 == 0);
            canvas.save();
            canvas.translate(xo, yc);
            canvas.rotate(right ? 32f : 148f);
            drawCracker(canvas, -W * 0.10f, L, W);
            canvas.restore();
        }

        // 底部竖挂的大鞭炮
        canvas.save();
        canvas.translate(topX, bottomY);
        canvas.rotate(90f);
        drawCracker(canvas, 0f, mainL, mainW);
        canvas.restore();

        // 炮芯火花：暖色光晕 + 放射金线 + 白芯
        float tipY = bottomY + mainL;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(glowShader);
        canvas.drawCircle(topX, tipY, u * 0.52f, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int k = 0; k < 8; k++) {
            double a = Math.toRadians(k * 45.0 + 12.0);
            float len = u * (k % 2 == 0 ? 0.36f : 0.24f);
            float x1 = topX + (float) Math.cos(a) * u * 0.06f;
            float y1 = tipY + (float) Math.sin(a) * u * 0.06f;
            float x2 = topX + (float) Math.cos(a) * len;
            float y2 = tipY + (float) Math.sin(a) * len;
            paint.setStrokeWidth(Math.max(1.6f, u * 0.055f));
            paint.setColor(k % 2 == 0 ? 0xFFFFE08A : 0xFFFFB347);
            canvas.drawLine(x1, y1, x2, y2, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xCCFFFFFF);
        canvas.drawCircle(topX, tipY, Math.max(1.8f, u * 0.075f), paint);
    }

    /** 一节鞭炮：从 startX 起沿 +x 方向延伸的红色圆筒，两端与中段有金色箍带。 */
    private void drawCracker(Canvas canvas, float startX, float len, float wid) {
        float r = wid * 0.36f;
        float half = wid * 0.5f;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(bodyShader);
        tmpRect.set(startX, -half, startX + len, half);
        canvas.drawRoundRect(tmpRect, r, r, paint);

        paint.setShader(bandShader);
        float cap = wid * 0.22f;
        float cr = wid * 0.2f;
        tmpRect.set(startX, -half, startX + cap, half);
        canvas.drawRoundRect(tmpRect, cr, cr, paint);
        tmpRect.set(startX + len - cap, -half, startX + len, half);
        canvas.drawRoundRect(tmpRect, cr, cr, paint);
        float bw = len * 0.10f;
        canvas.drawRect(startX + len * 0.24f, -half, startX + len * 0.24f + bw, half, paint);
        canvas.drawRect(startX + len * 0.66f, -half, startX + len * 0.66f + bw, half, paint);
        paint.setShader(null);

        // 筒身高光
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(1f, wid * 0.07f));
        paint.setColor(0x55FFF5E6);
        float hy = -wid * 0.27f;
        canvas.drawLine(startX + wid * 0.34f, hy, startX + len - wid * 0.34f, hy, paint);
        paint.setStyle(Paint.Style.FILL);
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
