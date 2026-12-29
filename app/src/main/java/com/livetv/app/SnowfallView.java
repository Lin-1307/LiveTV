package com.livetv.app;

import android.content.Context;
import android.graphics.Bitmap;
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
 * 2027 新年主题背景装饰层（始终位于内容下方，不拦截焦点 / 触摸）。
 *
 * <p>国风「朱砂鎏金 · 青绿山水」：</p>
 * <ul>
 *   <li>静态底图（首次测量时缓存为 Bitmap）：金红旭日、三层青绿远山与金线山脊、山间三层小塔、
 *       右侧梅花枝、毛笔鎏金「新年快乐」、朱红「福」印章、宋体金色「二〇二七」与回纹金线；</li>
 *   <li>逐帧轻量动画：轻摆的朱红宫灯与流苏、缓缓飘移的祥云、山间流动的云雾；</li>
 *   <li>对称六角雪花与细雪（保持原样不变）。</li>
 * </ul>
 * 其他主题下不会创建本视图。手机（compact）与电视横屏各自计算版面位置。
 */
class SnowfallView extends View {

    // ---- 雪花 / 细雪（原样保留）
    private static final int FLAKE_COUNT = 26;
    private static final int DOT_COUNT = 20;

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
    private final int[] dotAlpha = new int[DOT_COUNT];

    private final float[] lineX = new float[15];
    private final float[] lineY = new float[15];
    private final float[] lineX2 = new float[15];
    private final float[] lineY2 = new float[15];

    // ---- 版面几何（px，onSizeChanged 重新计算）
    private boolean compact;
    private float U;             // 装饰基准 ≈ min(w,h)（手机竖屏 / 电视横屏均为 1080）
    private float bandH;         // 底部山水带高度
    private float baseLine;      // 山水带基准线 y

    // 题字 / 纪年 / 印章
    private float nyCx, nyCy, nyTs;        // 毛笔「新年快乐」
    private float numCx, numCy, numTs;     // 金色「二〇二七」
    private float sealCx, sealCy, sealSize;
    private Shader nyShader;
    private Shader numShader;

    // 宫灯
    private float lanAx, lanCord, lanRx, lanRy;

    // 祥云
    private static final int CLOUD_COUNT = 3;
    private final float[] cloudX = new float[CLOUD_COUNT];
    private final float[] cloudY = new float[CLOUD_COUNT];
    private final float[] cloudS = new float[CLOUD_COUNT];
    private final float[] cloudPhase = new float[CLOUD_COUNT];
    private final int[] cloudAlpha = new int[CLOUD_COUNT];
    private final Path[] cloudFill = new Path[CLOUD_COUNT];
    private final Path[] cloudCurls = new Path[CLOUD_COUNT];

    // 山岚
    private Shader mistShader;
    private float mistW, mistH;

    // 静态底图缓存
    private Bitmap artCache;
    private Path tmpPath;

    private static final String NY_TEXT = "新年快乐";
    /** 农历丁未年（2027）的国风纪年写法。 */
    private static final String NUM_TEXT = "二〇二七";
    private static Typeface brushTypeface;
    private static boolean brushTried;
    private static Typeface serifBold;
    private static boolean serifTried;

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
        tmpPath = new Path();
        for (int i = 0; i < CLOUD_COUNT; i++) {
            cloudFill[i] = new Path();
            cloudCurls[i] = new Path();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        compact = Ui.isCompact(getContext());

        U = Math.min(w, h);
        bandH = Math.min(h * 0.20f, U * 0.30f);
        baseLine = h - bandH;

        // ---- 题字 / 纪年 / 印章（手机放在品牌右侧的页眉留白里；电视放在顶部中间留白处）
        if (compact) {
            nyCx = w * 0.420f;
            nyCy = h * 0.074f;
            nyTs = U * 0.060f;
            numCx = w * 0.858f;
            numCy = h * 0.072f;
            numTs = U * 0.052f;
            sealSize = U * 0.040f;
            sealCx = nyCx + 2.05f * nyTs + sealSize * 0.72f;
            sealCy = nyCy + nyTs * 0.08f;
            // 宫灯：挂在品牌与纪年之间的页眉空隙（流苏落在「当前源」与「搜索」之间）
            lanAx = w * 0.648f;
            lanCord = U * 0.072f;
            lanRx = U * 0.040f;
            lanRy = U * 0.047f;
            // 祥云
            cloudX[0] = w * 0.20f; cloudY[0] = h * 0.285f; cloudS[0] = U * 0.036f; cloudAlpha[0] = 150;
            cloudX[1] = w * 0.86f; cloudY[1] = h * 0.905f; cloudS[1] = U * 0.032f; cloudAlpha[1] = 132;
            cloudX[2] = w * 0.38f; cloudY[2] = h * 0.955f; cloudS[2] = U * 0.026f; cloudAlpha[2] = 112;
        } else {
            nyCx = w * 0.520f;
            nyCy = h * 0.106f;
            nyTs = U * 0.105f;
            numCx = w * 0.792f;
            numCy = h * 0.102f;
            numTs = U * 0.074f;
            sealSize = U * 0.052f;
            sealCx = nyCx + 2.05f * nyTs + sealSize * 0.72f;
            sealCy = nyCy + nyTs * 0.12f;
            // 宫灯：挂在右侧屏幕边缘，流苏垂到右下方留白处
            lanAx = w - w * 0.042f;
            lanCord = U * 0.125f;
            lanRx = U * 0.060f;
            lanRy = U * 0.072f;
            // 祥云
            cloudX[0] = w * 0.115f; cloudY[0] = h * 0.62f; cloudS[0] = U * 0.048f; cloudAlpha[0] = 160;
            cloudX[1] = w * 0.895f; cloudY[1] = h * 0.84f; cloudS[1] = U * 0.038f; cloudAlpha[1] = 140;
            cloudX[2] = w * 0.44f; cloudY[2] = h * 0.93f; cloudS[2] = U * 0.030f; cloudAlpha[2] = 118;
        }
        for (int i = 0; i < CLOUD_COUNT; i++) {
            cloudPhase[i] = 0.9f + i * 2.1f;
            buildCloud(cloudFill[i], cloudCurls[i], cloudS[i]);
        }

        nyShader = new LinearGradient(0, -nyTs * 0.86f, 0, nyTs * 0.16f,
                new int[]{0xFFFFFEF6, 0xFFFFF2C4, 0xFFFAD983, 0xFFE7B357},
                new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        numShader = new LinearGradient(0, -numTs * 0.86f, 0, numTs * 0.14f,
                new int[]{0xFFFFF4CC, 0xFFFFDB84, 0xFFDFA046, 0xFFAE6E2C},
                new float[]{0f, 0.36f, 0.74f, 1f}, Shader.TileMode.CLAMP);

        mistW = w * 0.56f;
        mistH = U * 0.030f;
        mistShader = new LinearGradient(0, 0, mistW, 0,
                new int[]{0x00FFE9D0, 0x26FFE9D0, 0x00FFE9D0},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);

        buildArtCache(w, h);
    }

    // ================================================================ static art cache

    private void buildArtCache(int w, int h) {
        if (artCache != null) {
            artCache.recycle();
            artCache = null;
        }
        if (w <= 0 || h <= 0) return;
        try {
            artCache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            artCache = null;
            return;
        }
        Canvas cv = new Canvas(artCache);
        drawSunAndMountains(cv, w, h);
        drawPlumBranch(cv, w, h);
        drawHeaderArt(cv, w, h);
        resetPaint();
    }

    private void resetPaint() {
        paint.setShader(null);
        paint.clearShadowLayer();
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setLetterSpacing(0f);
        paint.setTextSkewX(0f);
        paint.setTypeface(Typeface.DEFAULT);
    }

    /** 金红旭日 + 三层青绿远山（金线山脊）+ 山间三层小塔。 */
    private void drawSunAndMountains(Canvas cv, int w, int h) {
        Paint p = paint;
        // ---- 旭日：暖金到朱红的渐变圆日，外圈柔和光晕
        float sunR = bandH * 0.78f;
        float sunCx = w * (compact ? 0.80f : 0.70f);
        float sunCy = baseLine - bandH * 0.22f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(sunCx, sunCy, sunR * 1.45f,
                new int[]{0x26FFC66E, 0x00FFC66E}, null, Shader.TileMode.CLAMP));
        cv.drawCircle(sunCx, sunCy, sunR * 1.45f, p);
        p.setShader(new RadialGradient(sunCx, sunCy, sunR,
                new int[]{0xF2E88F42, 0xCCA83A22, 0x55B8341E, 0x00B8341E},
                new float[]{0f, 0.42f, 0.76f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(sunCx, sunCy, sunR, p);
        p.setShader(null);
        // 日轮金边
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.4f, U * 0.0024f));
        p.setColor(0x77FFE2A0);
        cv.drawCircle(sunCx, sunCy, sunR * 0.90f, p);
        p.setStyle(Paint.Style.FILL);

        final float b = bandH;
        // ---- 远山（青绿偏亮，山脊金线）
        drawRidge(cv, w, b,
                new float[]{-0.04f, 0.05f, 0.13f, 0.21f, 0.30f, 0.38f, 0.46f, 0.55f, 0.63f, 0.72f, 0.80f, 0.89f, 0.97f, 1.04f},
                new float[]{0.10f, 0.46f, 0.28f, 0.58f, 0.32f, 0.74f, 0.42f, 0.30f, 0.62f, 0.96f, 0.50f, 0.34f, 0.54f, 0.28f},
                baseLine + b * 0.18f, 0xFF35636C, 0xFF1D3D45, 0xA6E9C27A);
        // ---- 山间小塔（立在中景山脊上）
        if (compact) {
            drawPagoda(cv, w * 0.57f, baseLine + b * 0.50f - b * 0.60f + U * 0.004f, U * 0.082f);
        } else {
            drawPagoda(cv, w * 0.57f, baseLine + b * 0.50f - b * 0.58f + U * 0.004f, U * 0.086f);
        }
        // ---- 中景山
        drawRidge(cv, w, b,
                new float[]{-0.04f, 0.06f, 0.14f, 0.23f, 0.32f, 0.40f, 0.49f, 0.57f, 0.66f, 0.75f, 0.84f, 0.92f, 1.04f},
                new float[]{0.16f, 0.40f, 0.20f, 0.56f, 0.26f, 0.46f, 0.22f, 0.58f, 0.34f, 0.24f, 0.50f, 0.30f, 0.20f},
                baseLine + b * 0.50f, 0xFF234850, 0xFF122A2F, 0x80E9C27A);
        // ---- 近景山（墨青）
        drawRidge(cv, w, b,
                new float[]{-0.04f, 0.08f, 0.18f, 0.30f, 0.42f, 0.55f, 0.66f, 0.78f, 0.90f, 1.04f},
                new float[]{0.10f, 0.30f, 0.16f, 0.38f, 0.18f, 0.34f, 0.14f, 0.30f, 0.18f, 0.12f},
                baseLine + b * 0.86f, 0xFF173238, 0xFF0A1417, 0x55E9C27A);
    }

    private void drawRidge(Canvas cv, int w, float band, float[] fx, float[] fh, float base,
                           int topColor, int bottomColor, int rimColor) {
        int n = fx.length;
        float[] xs = new float[n];
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = fx[i] * w;
            ys[i] = base - fh[i] * band;
        }
        Paint p = paint;
        Path path = tmpPath;
        path.reset();
        smoothLine(path, xs, ys);
        path.lineTo(w * 1.06f, base + band * 2f);
        path.lineTo(-w * 0.06f, base + band * 2f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, base - band * 1.05f, 0, base + band * 0.55f,
                topColor, bottomColor, Shader.TileMode.CLAMP));
        cv.drawPath(path, p);
        p.setShader(null);
        // 山脊金线
        path.reset();
        smoothLine(path, xs, ys);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, U * 0.0026f));
        p.setColor(rimColor);
        cv.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
    }

    private static void smoothLine(Path p, float[] xs, float[] ys) {
        int n = xs.length;
        p.moveTo(xs[0], ys[0]);
        for (int i = 0; i < n - 1; i++) {
            float x0 = xs[Math.max(0, i - 1)], y0 = ys[Math.max(0, i - 1)];
            float x1 = xs[i], y1 = ys[i];
            float x2 = xs[i + 1], y2 = ys[i + 1];
            float x3 = xs[Math.min(n - 1, i + 2)], y3 = ys[Math.min(n - 1, i + 2)];
            p.cubicTo(x1 + (x2 - x0) / 6f, y1 + (y2 - y0) / 6f,
                    x2 - (x3 - x1) / 6f, y2 - (y3 - y1) / 6f, x2, y2);
        }
    }

    /** 三层飞檐小塔（国风剪影 + 金色檐口线 + 塔刹）。 */
    private void drawPagoda(Canvas cv, float cx, float baseY, float hgt) {
        Paint p = paint;
        float[] halfW = {0.34f, 0.27f, 0.21f};
        float[] botY = {0.00f, 0.25f, 0.48f};
        float[] topY = {0.19f, 0.43f, 0.65f};
        // 塔身 + 底座
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF15313A);
        for (int i = 0; i < 3; i++) {
            float hw = hgt * halfW[i];
            cv.drawRect(cx - hw, baseY - hgt * topY[i], cx + hw, baseY - hgt * botY[i], p);
        }
        cv.drawRect(cx - hgt * 0.44f, baseY - hgt * 0.05f, cx + hgt * 0.44f, baseY, p);
        // 飞檐（两侧翘角）
        p.setColor(0xFF0D2027);
        for (int i = 0; i < 3; i++) {
            float ew = hgt * (halfW[i] + 0.17f);
            float yRoof = baseY - hgt * topY[i];
            Path eave = tmpPath;
            eave.reset();
            eave.moveTo(cx - ew, yRoof - hgt * 0.050f);
            eave.quadTo(cx - ew * 0.45f, yRoof + hgt * 0.040f, cx, yRoof + hgt * 0.046f);
            eave.quadTo(cx + ew * 0.45f, yRoof + hgt * 0.040f, cx + ew, yRoof - hgt * 0.050f);
            eave.quadTo(cx + ew * 0.42f, yRoof - hgt * 0.022f, cx + hgt * 0.055f, yRoof - hgt * 0.080f);
            eave.lineTo(cx - hgt * 0.055f, yRoof - hgt * 0.080f);
            eave.quadTo(cx - ew * 0.42f, yRoof - hgt * 0.022f, cx - ew, yRoof - hgt * 0.050f);
            eave.close();
            cv.drawPath(eave, p);
        }
        // 金色檐口线
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.3f, hgt * 0.020f));
        p.setColor(0xB3E9C27A);
        for (int i = 0; i < 3; i++) {
            float ew = hgt * (halfW[i] + 0.17f);
            float yRoof = baseY - hgt * topY[i];
            Path l = tmpPath;
            l.reset();
            l.moveTo(cx - ew * 0.98f, yRoof - hgt * 0.046f);
            l.quadTo(cx - ew * 0.45f, yRoof + hgt * 0.036f, cx, yRoof + hgt * 0.042f);
            l.quadTo(cx + ew * 0.45f, yRoof + hgt * 0.036f, cx + ew * 0.98f, yRoof - hgt * 0.046f);
            cv.drawPath(l, p);
        }
        // 塔刹
        p.setStrokeWidth(Math.max(1.6f, hgt * 0.028f));
        p.setColor(0xCCE9C27A);
        float spireBase = baseY - hgt * 0.745f;
        cv.drawLine(cx, spireBase, cx, spireBase - hgt * 0.17f, p);
        p.setStyle(Paint.Style.FILL);
        cv.drawCircle(cx, spireBase - hgt * 0.045f, hgt * 0.026f, p);
        cv.drawCircle(cx, spireBase - hgt * 0.105f, hgt * 0.020f, p);
        cv.drawCircle(cx, spireBase - hgt * 0.160f, hgt * 0.024f, p);
    }

    /** 右侧梅花枝：墨褐枝干 + 金线 + 胭脂红五瓣梅花与花苞。 */
    private void drawPlumBranch(Canvas cv, int w, int h) {
        float ay = compact ? h * 0.590f : h * 0.525f;
        float ax = w + U * 0.035f;
        Paint p = paint;

        Path main = tmpPath;
        main.reset();
        main.moveTo(ax, ay);
        main.cubicTo(ax - U * 0.050f, ay + U * 0.032f, ax - U * 0.085f, ay - U * 0.004f, ax - U * 0.125f, ay + U * 0.028f);
        main.cubicTo(ax - U * 0.152f, ay + U * 0.052f, ax - U * 0.184f, ay + U * 0.030f, ax - U * 0.215f, ay + U * 0.050f);
        main.cubicTo(ax - U * 0.240f, ay + U * 0.066f, ax - U * 0.262f, ay + U * 0.052f, ax - U * 0.285f, ay + U * 0.068f);

        Path t1 = new Path();
        t1.moveTo(ax - U * 0.085f, ay - U * 0.002f);
        t1.cubicTo(ax - U * 0.098f, ay + U * 0.048f, ax - U * 0.122f, ay + U * 0.105f, ax - U * 0.150f, ay + U * 0.140f);

        Path t2 = new Path();
        t2.moveTo(ax - U * 0.125f, ay + U * 0.028f);
        t2.cubicTo(ax - U * 0.140f, ay - U * 0.028f, ax - U * 0.168f, ay - U * 0.075f, ax - U * 0.196f, ay - U * 0.112f);

        Path t3 = new Path();
        t3.moveTo(ax - U * 0.215f, ay + U * 0.050f);
        t3.cubicTo(ax - U * 0.228f, ay + U * 0.080f, ax - U * 0.248f, ay + U * 0.100f, ax - U * 0.264f, ay + U * 0.106f);

        // 枝干：深褐 + 金线勾边
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0xFF6B3D22);
        p.setStrokeWidth(Math.max(3f, U * 0.0115f));
        cv.drawPath(main, p);
        p.setStrokeWidth(Math.max(2f, U * 0.0075f));
        cv.drawPath(t1, p);
        cv.drawPath(t2, p);
        cv.drawPath(t3, p);
        p.setColor(0x99E3B465);
        p.setStrokeWidth(Math.max(1.3f, U * 0.0026f));
        cv.drawPath(main, p);
        cv.drawPath(t1, p);
        cv.drawPath(t2, p);
        cv.drawPath(t3, p);
        p.setStyle(Paint.Style.FILL);

        // 花朵（相对枝干起点，以 U 为单位）
        float[][] open = {
                {-0.050f, 0.022f, 1.10f, 12f},
                {-0.070f, -0.034f, 0.95f, 40f},
                {-0.100f, 0.058f, 1.20f, -18f},
                {-0.128f, 0.108f, 1.00f, 22f},
                {-0.150f, 0.142f, 0.82f, 5f},
                {-0.142f, -0.032f, 1.05f, 55f},
                {-0.172f, -0.078f, 0.95f, -10f},
                {-0.198f, -0.112f, 0.80f, 30f},
                {-0.160f, 0.040f, 1.10f, 70f},
                {-0.212f, 0.052f, 1.00f, 15f},
                {-0.246f, 0.088f, 0.90f, -25f},
                {-0.283f, 0.068f, 1.00f, 45f},
        };
        float rb = U * 0.026f;
        for (float[] f : open) {
            drawBlossom(cv, ax + f[0] * U, ay + f[1] * U, rb * f[2], f[3], true);
        }
        float[][] buds = {
                {-0.092f, 0.094f, 0.52f},
                {-0.232f, 0.030f, 0.56f},
                {-0.190f, -0.046f, 0.50f},
                {-0.118f, -0.072f, 0.50f},
        };
        for (float[] f : buds) {
            drawBlossom(cv, ax + f[0] * U, ay + f[1] * U, rb * f[2], 0f, false);
        }
    }

    private void drawBlossom(Canvas cv, float cx, float cy, float r, float rotDeg, boolean open) {
        Paint p = paint;
        p.setShader(null);
        if (!open) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFD8455A);
            cv.drawCircle(cx, cy, r * 0.52f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.2f, r * 0.10f));
            p.setColor(0x99E3B465);
            cv.drawCircle(cx, cy, r * 0.52f, p);
            p.setStyle(Paint.Style.FILL);
            return;
        }
        double rot = Math.toRadians(rotDeg);
        for (int i = 0; i < 5; i++) {
            double a = rot + i * (2 * Math.PI / 5.0);
            float px = cx + (float) Math.cos(a) * r * 0.62f;
            float py = cy + (float) Math.sin(a) * r * 0.62f;
            p.setShader(new RadialGradient(px, py, r * 0.60f,
                    new int[]{0xFFFF8A90, 0xFFDF4159, 0xFFB3243E},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            cv.drawCircle(px, py, r * 0.56f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.0f, r * 0.055f));
            p.setColor(0x66FFD9A0);
            cv.drawCircle(px, py, r * 0.55f, p);
            p.setStyle(Paint.Style.FILL);
        }
        // 花蕊
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.0f, r * 0.070f));
        p.setColor(0xCCFFD166);
        for (int i = 0; i < 8; i++) {
            double a = rot + i * Math.PI / 4.0 + 0.2;
            cv.drawLine(cx, cy, cx + (float) Math.cos(a) * r * 0.42f, cy + (float) Math.sin(a) * r * 0.42f, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFE08A);
        cv.drawCircle(cx, cy, r * 0.17f, p);
    }

    /** 页眉题字：毛笔鎏金「新年快乐」+ 朱红「福」印章 + 宋体金色「二〇二七」与回纹金线。 */
    private void drawHeaderArt(Canvas cv, int w, int h) {
        Paint p = paint;
        // ---- 毛笔「新年快乐」：逐字轻微高低 / 倾角错落，深红投影 + 鎏金渐变 + 细描边
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(brushTypeface(getContext()));
        p.setTextSize(nyTs);
        p.setTextAlign(Paint.Align.CENTER);
        float step = nyTs * 1.03f;
        cv.save();
        cv.translate(nyCx, nyCy + nyTs * 0.34f);
        cv.rotate(-5f);
        final float[] dy = {0f, 0.035f, -0.02f, 0.02f};
        final float[] rot = {-3.5f, 1.5f, -1.5f, 2.5f};
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < 4; i++) {
                float cx = (i - 1.5f) * step;
                cv.save();
                cv.translate(cx, dy[i] * nyTs);
                cv.rotate(rot[i]);
                if (pass == 0) {
                    p.setStyle(Paint.Style.FILL);
                    p.setShader(nyShader);
                    p.setShadowLayer(nyTs * 0.075f, nyTs * 0.04f, nyTs * 0.06f, 0xCC3A0808);
                    cv.drawText(NY_TEXT, i, i + 1, 0f, 0f, p);
                    p.clearShadowLayer();
                } else {
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.1f, nyTs * 0.016f));
                    p.setColor(0x88FFE7A8);
                    cv.drawText(NY_TEXT, i, i + 1, 0f, 0f, p);
                }
                cv.restore();
            }
        }
        cv.restore();

        // ---- 朱红「福」印章（落款印）
        cv.save();
        cv.translate(sealCx, sealCy);
        cv.rotate(-4f);
        float ss = sealSize;
        RectF sr = new RectF(-ss / 2f, -ss / 2f, ss / 2f, ss / 2f);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setShadowLayer(ss * 0.08f, 0, ss * 0.06f, 0xAA1A0404);
        p.setShader(new LinearGradient(0, -ss / 2f, 0, ss / 2f, 0xFFE2473A, 0xFF9E1B15, Shader.TileMode.CLAMP));
        cv.drawRoundRect(sr, ss * 0.16f, ss * 0.16f, p);
        p.clearShadowLayer();
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.4f, ss * 0.060f));
        p.setColor(0xE6FFE0A6);
        RectF sin = new RectF(sr.left + ss * 0.10f, sr.top + ss * 0.10f, sr.right - ss * 0.10f, sr.bottom - ss * 0.10f);
        cv.drawRoundRect(sin, ss * 0.10f, ss * 0.10f, p);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(serifBold(getContext()));
        p.setTextSize(ss * 0.64f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xFFFFF0C4);
        Paint.FontMetrics sfm = p.getFontMetrics();
        cv.drawText("福", 0f, -(sfm.ascent + sfm.descent) / 2f - ss * 0.005f, p);
        cv.restore();

        // ---- 宋体金色「二〇二七」
        p.setShader(null);
        p.setTypeface(serifBold(getContext()));
        p.setTextSize(numTs);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(0.03f);
        cv.save();
        cv.translate(numCx, numCy + numTs * 0.34f);
        cv.rotate(-3f);
        p.setStyle(Paint.Style.FILL);
        p.setShader(numShader);
        p.setShadowLayer(numTs * 0.07f, numTs * 0.035f, numTs * 0.05f, 0xCC2A0806);
        cv.drawText(NUM_TEXT, 0f, 0f, p);
        p.clearShadowLayer();
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.2f, numTs * 0.020f));
        p.setColor(0x66FFE7B0);
        cv.drawText(NUM_TEXT, 0f, 0f, p);
        cv.restore();
        p.setLetterSpacing(0f);

        // ---- 纪年下方回纹金线
        float lineY = numCy + numTs * 0.78f;
        drawMeanderLine(cv, numCx, lineY, numTs * 1.86f, numTs * 0.20f);
    }

    /** 回纹金线：中间细金线，两端各一枚回字纹方框。 */
    private void drawMeanderLine(Canvas cv, float cx, float y, float halfW, float unit) {
        Paint p = paint;
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.3f, unit * 0.16f));
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setColor(0xAAE9B44C);
        float u = unit;
        // 左端回纹
        float lx = cx - halfW;
        RectF lr = new RectF(lx, y - u * 0.62f, lx + u * 1.24f, y + u * 0.62f);
        cv.drawRect(lr, p);
        RectF lr2 = new RectF(lx + u * 0.32f, y - u * 0.26f, lx + u * 0.92f, y + u * 0.26f);
        cv.drawRect(lr2, p);
        // 右端回纹（镜像）
        float rx = cx + halfW;
        RectF rr = new RectF(rx - u * 1.24f, y - u * 0.62f, rx, y + u * 0.62f);
        cv.drawRect(rr, p);
        RectF rr2 = new RectF(rx - u * 0.92f, y - u * 0.26f, rx - u * 0.32f, y + u * 0.26f);
        cv.drawRect(rr2, p);
        // 主线（两端回纹内侧相接）
        cv.drawLine(lx + u * 1.24f, y, rx - u * 1.24f, y, p);
        // 中间菱形点
        p.setStyle(Paint.Style.FILL);
        Path d = tmpPath;
        d.reset();
        float dm = u * 0.36f;
        d.moveTo(cx, y - dm);
        d.lineTo(cx + dm, y);
        d.lineTo(cx, y + dm);
        d.lineTo(cx - dm, y);
        d.close();
        cv.drawPath(d, p);
        p.setStyle(Paint.Style.FILL);
        p.setStrokeCap(Paint.Cap.ROUND);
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

    /** 宋体粗体（用于纪年「二〇二七」、印章「福」、宫灯「福」）。 */
    private static Typeface serifBold(Context c) {
        if (!serifTried) {
            serifTried = true;
            try {
                serifBold = Typeface.create("serif", Typeface.BOLD);
            } catch (Throwable t) {
                serifBold = Typeface.DEFAULT_BOLD;
            }
        }
        return serifBold != null ? serifBold : Typeface.DEFAULT_BOLD;
    }

    // ================================================================ lifecycle

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (startAt == 0L) startAt = SystemClock.uptimeMillis();
        if (artCache == null && getWidth() > 0 && getHeight() > 0) buildArtCache(getWidth(), getHeight());
        updateRunning();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        if (artCache != null) {
            artCache.recycle();
            artCache = null;
        }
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

    // ================================================================ draw

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || U <= 0f) return;
        Context c = getContext();
        float t = (SystemClock.uptimeMillis() - startAt) / 1000f;

        // ---- 1. 静态国风底图（旭日 / 青绿山水 / 小塔 / 梅枝 / 题字 / 印章 / 纪年）
        if (artCache != null && !artCache.isRecycled()) canvas.drawBitmap(artCache, 0f, 0f, null);

        // ---- 2. 山岚流动
        drawMist(canvas, w, t);

        // ---- 3. 祥云飘移
        drawClouds(canvas, t);

        // ---- 4. 宫灯轻摆
        drawLantern(canvas, t);

        resetPaint();
        // ---- 5. 动态层：细雪（保持原样）
        float dotR = Math.max(1.2f, Ui.dpf(c, 0.85f));
        for (int i = 0; i < DOT_COUNT; i++) {
            float y = (dotY[i] + t * dotSpeed[i]) % 1.06f;
            float x = (dotX[i] + (float) Math.sin(t * 0.35f + i) * 0.012f) * w;
            paint.setColor(Color.argb(dotAlpha[i], 255, 244, 224));
            canvas.drawCircle(x, (y - 0.03f) * h, dotR, paint);
        }

        // ---- 6. 对称六角雪花（保持原样）：3 条主轴 + 每个轴两端各一对分枝（共 15 条线）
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
            for (int k = 0; k < 15; k++) {
                canvas.drawLine(lineX[k], lineY[k], lineX2[k], lineY2[k], paint);
            }
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, sw * 0.9f, paint);
            paint.setStyle(Paint.Style.STROKE);
        }

        if (running) postInvalidateOnAnimation();
    }

    // ================================================================ mist

    private void drawMist(Canvas canvas, int w, float t) {
        if (mistShader == null || mistW <= 0f) return;
        float[] baseY = {baseLine - bandH * 0.06f, baseLine + bandH * 0.30f, baseLine + bandH * 0.62f};
        float[] speed = {0.030f, -0.020f, 0.012f};
        float[] offs = {0.15f, 0.62f, 0.88f};
        for (int i = 0; i < 3; i++) {
            float phase = ((t * speed[i] + offs[i]) % 1f + 1f) % 1f;
            float x = (phase * 1.66f - 0.60f) * w;
            float bh = mistH * (i == 1 ? 0.85f : 1f);
            paint.setShader(mistShader);
            canvas.drawRoundRect(new RectF(x, baseY[i] - bh / 2f, x + mistW, baseY[i] + bh / 2f), bh / 2f, bh / 2f, paint);
        }
        paint.setShader(null);
    }

    // ================================================================ clouds

    /** 祥云几何：三个圆润云团 + 两侧飘尾（填充路径），以及云团内的卷云纹（描边路径）。 */
    private static void buildCloud(Path fill, Path curls, float s) {
        fill.reset();
        curls.reset();
        fill.addCircle(0f, 0f, s, Path.Direction.CW);
        fill.addCircle(-0.95f * s, 0.32f * s, 0.62f * s, Path.Direction.CW);
        fill.addCircle(1.02f * s, 0.36f * s, 0.56f * s, Path.Direction.CW);
        fill.addRoundRect(new RectF(-1.50f * s, 0.36f * s, 1.50f * s, 0.88f * s), 0.26f * s, 0.26f * s, Path.Direction.CW);
        // 右飘尾（向上卷起）
        fill.moveTo(1.42f * s, 0.56f * s);
        fill.cubicTo(2.05f * s, 0.72f * s, 2.72f * s, 0.64f * s, 3.28f * s, 0.30f * s);
        fill.cubicTo(2.80f * s, 0.42f * s, 2.24f * s, 0.44f * s, 1.62f * s, 0.26f * s);
        fill.close();
        // 左飘尾
        fill.moveTo(-1.46f * s, 0.56f * s);
        fill.cubicTo(-1.95f * s, 0.66f * s, -2.45f * s, 0.76f * s, -2.88f * s, 1.00f * s);
        fill.cubicTo(-2.45f * s, 0.94f * s, -2.00f * s, 0.92f * s, -1.52f * s, 0.86f * s);
        fill.close();
        // 卷云纹
        curls.addArc(new RectF(-0.68f * s, -0.68f * s, 0.68f * s, 0.68f * s), -20f, 258f);
        curls.addArc(new RectF(-0.30f * s, -0.30f * s, 0.30f * s, 0.30f * s), 170f, 228f);
        curls.addArc(new RectF(-1.32f * s, -0.02f * s, -0.62f * s, 0.68f * s), 120f, 228f);
        curls.addArc(new RectF(0.74f * s, 0.08f * s, 1.30f * s, 0.64f * s), 40f, 215f);
    }

    private void drawClouds(Canvas canvas, float t) {
        Paint p = paint;
        resetPaint();
        for (int i = 0; i < CLOUD_COUNT; i++) {
            float s = cloudS[i];
            float dx = (float) Math.sin(t * 0.20f + cloudPhase[i]) * s * 0.60f;
            float dy = (float) Math.sin(t * 0.42f + cloudPhase[i] * 1.7f) * s * 0.10f;
            canvas.save();
            canvas.translate(cloudX[i] + dx, cloudY[i] + dy);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(26, 240, 200, 124));
            canvas.drawPath(cloudFill[i], p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, U * 0.0024f));
            p.setColor(Color.argb(cloudAlpha[i], 233, 196, 122));
            canvas.drawPath(cloudFill[i], p);
            canvas.drawPath(cloudCurls[i], p);
            canvas.restore();
        }
    }

    // ================================================================ lantern

    private void drawLantern(Canvas canvas, float t) {
        resetPaint();
        Paint p = paint;
        float rx = lanRx, ry = lanRy;
        float ax = lanAx, cord = lanCord;
        float sway = (float) Math.sin(t * 0.72f) * 2.0f + (float) Math.sin(t * 1.31f + 0.8f) * 0.6f;
        canvas.save();
        canvas.rotate(sway, ax, 0f);

        // 暖光晕
        float glowR = rx * 2.7f;
        float gcy = cord + ry * 1.45f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(gcy > 0 ? ax : ax, gcy, glowR,
                new int[]{0x44FF6A3A, 0x14FF6A3A, 0x00FF6A3A},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(ax, gcy, glowR, p);
        p.setShader(null);

        // 挂绳
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, U * 0.003f));
        p.setColor(0xFFD9A85C);
        canvas.drawLine(ax, -6f, ax, cord + ry * 0.08f, p);
        p.setStyle(Paint.Style.FILL);

        // 上金盖
        RectF capTop = new RectF(ax - rx * 0.50f, cord - ry * 0.10f, ax + rx * 0.50f, cord + ry * 0.12f);
        p.setShader(new LinearGradient(0, capTop.top, 0, capTop.bottom,
                new int[]{0xFFFFE7A8, 0xFFD99A3A, 0xFF9A6222}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(capTop, rx * 0.10f, rx * 0.10f, p);
        p.setShader(null);

        float top = cord + ry * 0.06f;
        float cy = top + ry;
        float bot = top + ry * 2f;
        // 灯身
        RectF body = new RectF(ax - rx, cy - ry, ax + rx, cy + ry);
        p.setShader(new RadialGradient(ax - rx * 0.12f, cy - ry * 0.22f, rx * 1.45f,
                new int[]{0xFFFF8B55, 0xFFEF4A2C, 0xFFB9241A, 0xFF78100F},
                new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawOval(body, p);
        p.setShader(null);

        // 灯骨（经线）
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.2f, rx * 0.035f));
        p.setColor(0x55FFD98A);
        float[] ribs = {0.34f, 0.68f};
        for (float k : ribs) {
            canvas.drawOval(new RectF(ax - rx * k, cy - ry, ax + rx * k, cy + ry), p);
        }
        canvas.drawLine(ax, cy - ry, ax, cy + ry, p);
        // 灯身上下金箍
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, bot - ry * 0.08f, 0, bot + ry * 0.15f,
                new int[]{0xFFFFE7A8, 0xFFD99A3A, 0xFF9A6222}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(new RectF(ax - rx * 0.46f, bot - ry * 0.07f, ax + rx * 0.46f, bot + ry * 0.13f),
                rx * 0.09f, rx * 0.09f, p);
        canvas.drawRoundRect(new RectF(ax - rx * 0.50f, top - ry * 0.06f, ax + rx * 0.50f, top + ry * 0.10f),
                rx * 0.09f, rx * 0.09f, p);
        p.setShader(null);

        // 灯身鎏金「福」
        p.setTypeface(serifBold(getContext()));
        p.setTextSize(ry * 1.0f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setShader(new LinearGradient(0, cy - ry * 0.5f, 0, cy + ry * 0.5f,
                new int[]{0xFFFFF6D2, 0xFFFFD46A, 0xFFE09A34}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        p.setShadowLayer(ry * 0.05f, 0f, ry * 0.03f, 0x881F0403);
        Paint.FontMetrics fm = p.getFontMetrics();
        canvas.drawText("福", ax, cy - (fm.ascent + fm.descent) / 2f, p);
        p.clearShadowLayer();
        p.setShader(null);

        // 流苏：金珠 + 红结 + 扇形垂穗（随摆动延迟轻晃）
        float ty0 = bot + ry * 0.13f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFD98A);
        canvas.drawCircle(ax, ty0 + rx * 0.10f, rx * 0.11f, p);
        p.setColor(0xFFD8452E);
        canvas.drawCircle(ax, ty0 + rx * 0.31f, rx * 0.15f, p);
        float tStart = ty0 + rx * 0.42f;
        float tLen = ry * 1.95f;
        float lag = (float) Math.sin(t * 1.5f + 0.6f) * rx * 0.16f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.6f, rx * 0.075f));
        Path strand = tmpPath;
        for (int i = -3; i <= 3; i++) {
            float f = i / 3f;
            float ex = ax + f * rx * 0.34f + lag * (0.5f + 0.5f * Math.abs(f));
            float ey = tStart + tLen * (1f - 0.10f * Math.abs(f));
            float mx = ax + (ex - ax) * 0.35f - lag * 0.30f;
            float my = tStart + (ey - tStart) * 0.55f;
            strand.reset();
            strand.moveTo(ax + f * rx * 0.10f, tStart);
            strand.quadTo(mx, my, ex, ey);
            p.setColor((i & 1) == 0 ? 0xE6E9B44C : 0xCCD8452E);
            canvas.drawPath(strand, p);
        }
        canvas.restore();
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    // ================================================================ snowflake geometry（保持原样）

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
            float len = rad * 0.36f;
            // 每个轴的两端都画分枝，保证雪花中心对称：
            // 分枝相对「该端朝外的方向」各偏转 ±60°（远端与近端的外向角相差 180°），
            // 这样两端的分枝都朝外张开，而不是一端朝外、一端横着/朝内。
            for (int end = -1; end <= 1; end += 2) {
                double outA = a + (end > 0 ? 0.0 : Math.PI);
                float bx = cx + dx * rad * 0.58f * end;
                float by = cy + dy * rad * 0.58f * end;
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    double ba = outA + sgn * Math.PI / 3.0;
                    lineX[idx] = bx;
                    lineY[idx] = by;
                    lineX2[idx] = bx + (float) Math.cos(ba) * len;
                    lineY2[idx] = by + (float) Math.sin(ba) * len;
                    idx++;
                }
            }
        }
    }
}
