package com.livetv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Small vector-style glyph icons drawn with Canvas (no extra drawable resources needed). */
public class IconView extends View {
    public static final int TV = 0;
    public static final int FILM = 1;
    public static final int CHANNELS = 2;
    public static final int SETTINGS = 3;
    public static final int SEARCH = 4;
    public static final int FILTER = 5;
    public static final int PLAY = 6;
    /** 画面比例：屏幕 + 对角缩放箭头 */
    public static final int ASPECT = 7;
    /** 解码方式：芯片 + 播放三角 */
    public static final int DECODER = 8;
    /** 缓冲策略：沙漏 */
    public static final int BUFFER = 9;
    /** 刷新直播源：电视机 + 刷新箭头 */
    public static final int REFRESH = 10;
    /** 恢复默认设置：环形回退箭头 + 中心点 */
    public static final int RESET = 11;
    public static final int INFO = 12;
    public static final int BACK = 13;
    public static final int CHIP = 14;
    /** 自动切换备用线路：一路分叉成主 / 备两条输出 */
    public static final int FAILOVER = 15;
    public static final int LIST = 16;
    /** 应用主题：调色板 + 颜料点 */
    public static final int THEME = 17;
    /** 当前直播源：广播发射塔 + 信号波 */
    public static final int LIVE_SOURCE = 18;
    /** 影视采集源：胶片盘 */
    public static final int VOD_SOURCE = 19;
    /** 刷新影视配置：胶片画框 + 刷新箭头 */
    public static final int REFRESH_VOD = 20;
    /** 检查更新：下载托盘 + 向下箭头 */
    public static final int UPDATE = 21;
    /** 关于云视TV：云朵 + 信息 i */
    public static final int ABOUT = 22;

    private final int icon;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private int color = AppTheme.c(0xFF9BB9DF);

    public IconView(Context c, int icon) {
        super(c);
        this.icon = icon;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        setColor(color);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setColor(int c) {
        color = c;
        stroke.setColor(c);
        fill.setColor(c);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int def = Ui.dp(getContext(), 20);
        int w = resolveSize(def, widthMeasureSpec);
        int h = resolveSize(def, heightMeasureSpec);
        int s = Math.min(w, h);
        setMeasuredDimension(s, s);
    }

    /** Filled triangular arrow head with its tip at (tipX, tipY), pointing along (dirX, dirY). */
    private void arrowHead(Canvas canvas, float tipX, float tipY, float dirX, float dirY, float len, float halfW) {
        float bx = tipX - dirX * len;
        float by = tipY - dirY * len;
        float px = -dirY;
        float py = dirX;
        path.reset();
        path.moveTo(tipX, tipY);
        path.lineTo(bx + px * halfW, by + py * halfW);
        path.lineTo(bx - px * halfW, by - py * halfW);
        path.close();
        canvas.drawPath(path, fill);
    }

    /** Circular (clockwise) refresh arrow with a filled arrow head at the arc end. */
    private void refreshArc(Canvas canvas, float cx, float cy, float r, float startDeg, float sweepDeg, float headLen, float headHalf) {
        rect.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(rect, startDeg, sweepDeg, false, stroke);
        double er = Math.toRadians(startDeg + sweepDeg);
        float ex = cx + (float) Math.cos(er) * r;
        float ey = cy + (float) Math.sin(er) * r;
        // clockwise motion direction in screen coordinates
        float dx = (float) -Math.sin(er);
        float dy = (float) Math.cos(er);
        arrowHead(canvas, ex, ey, dx, dy, headLen, headHalf);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float scale = size / 24f;
        float sw = 1.9f * scale;
        stroke.setStrokeWidth(sw);
        canvas.save();
        canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
        canvas.scale(scale, scale);
        switch (icon) {
            case TV: {
                rect.set(2.6f, 4.6f, 21.4f, 17.4f);
                canvas.drawRoundRect(rect, 3.0f, 3.0f, stroke);
                canvas.drawLine(8.2f, 20.8f, 15.8f, 20.8f, stroke);
                canvas.drawLine(12f, 17.4f, 12f, 20.8f, stroke);
                break;
            }
            case FILM: {
                rect.set(2.6f, 4.6f, 21.4f, 19.4f);
                canvas.drawRoundRect(rect, 3.0f, 3.0f, stroke);
                path.reset();
                path.moveTo(10.2f, 9.0f);
                path.lineTo(15.8f, 12.0f);
                path.lineTo(10.2f, 15.0f);
                path.close();
                canvas.drawPath(path, fill);
                break;
            }
            case CHANNELS: {
                canvas.drawCircle(12f, 17.2f, 1.7f, fill);
                rect.set(7.6f, 12.8f, 16.4f, 21.6f);
                canvas.drawArc(rect, 225f, 90f, false, stroke);
                rect.set(3.9f, 9.1f, 20.1f, 25.3f);
                canvas.drawArc(rect, 225f, 90f, false, stroke);
                break;
            }
            case SETTINGS: {
                canvas.drawCircle(12f, 12f, 3.0f, stroke);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i + Math.PI / 8;
                    float x1 = (float) (12 + Math.cos(a) * 6.4);
                    float y1 = (float) (12 + Math.sin(a) * 6.4);
                    float x2 = (float) (12 + Math.cos(a) * 8.8);
                    float y2 = (float) (12 + Math.sin(a) * 8.8);
                    canvas.drawLine(x1, y1, x2, y2, stroke);
                }
                break;
            }
            case SEARCH: {
                canvas.drawCircle(10.4f, 10.4f, 6.2f, stroke);
                canvas.drawLine(15.2f, 15.2f, 20.8f, 20.8f, stroke);
                break;
            }
            case FILTER: {
                path.reset();
                path.moveTo(3.6f, 5f);
                path.lineTo(20.4f, 5f);
                path.lineTo(13.6f, 12.6f);
                path.lineTo(13.6f, 19.2f);
                path.lineTo(10.4f, 17.2f);
                path.lineTo(10.4f, 12.6f);
                path.close();
                canvas.drawPath(path, stroke);
                break;
            }
            case PLAY: {
                path.reset();
                path.moveTo(7.5f, 4.8f);
                path.lineTo(19.2f, 12f);
                path.lineTo(7.5f, 19.2f);
                path.close();
                canvas.drawPath(path, fill);
                break;
            }
            case ASPECT: {
                // 画面比例：屏幕框 + 对角缩放双箭头
                rect.set(2.8f, 5.0f, 21.2f, 19.0f);
                canvas.drawRoundRect(rect, 2.8f, 2.8f, stroke);
                canvas.drawLine(8.8f, 15.2f, 15.2f, 8.8f, stroke);
                canvas.drawLine(15.2f, 8.8f, 11.4f, 8.8f, stroke);
                canvas.drawLine(15.2f, 8.8f, 15.2f, 12.6f, stroke);
                canvas.drawLine(8.8f, 15.2f, 12.6f, 15.2f, stroke);
                canvas.drawLine(8.8f, 15.2f, 8.8f, 11.4f, stroke);
                break;
            }
            case DECODER: {
                // 解码方式：解码芯片 + 播放三角
                rect.set(6.2f, 6.2f, 17.8f, 17.8f);
                canvas.drawRoundRect(rect, 2.2f, 2.2f, stroke);
                canvas.drawLine(9.5f, 3.5f, 9.5f, 6.2f, stroke);
                canvas.drawLine(14.5f, 3.5f, 14.5f, 6.2f, stroke);
                canvas.drawLine(9.5f, 17.8f, 9.5f, 20.5f, stroke);
                canvas.drawLine(14.5f, 17.8f, 14.5f, 20.5f, stroke);
                canvas.drawLine(3.5f, 9.5f, 6.2f, 9.5f, stroke);
                canvas.drawLine(3.5f, 14.5f, 6.2f, 14.5f, stroke);
                canvas.drawLine(17.8f, 9.5f, 20.5f, 9.5f, stroke);
                canvas.drawLine(17.8f, 14.5f, 20.5f, 14.5f, stroke);
                path.reset();
                path.moveTo(10.5f, 9.0f);
                path.lineTo(15.2f, 12.0f);
                path.lineTo(10.5f, 15.0f);
                path.close();
                canvas.drawPath(path, fill);
                break;
            }
            case BUFFER: {
                // 缓冲策略：沙漏
                canvas.drawLine(6.0f, 4.3f, 18.0f, 4.3f, stroke);
                canvas.drawLine(6.0f, 19.7f, 18.0f, 19.7f, stroke);
                path.reset();
                path.moveTo(8.0f, 4.3f);
                path.lineTo(8.0f, 6.2f);
                path.cubicTo(8.0f, 9.2f, 10.0f, 10.8f, 12f, 12f);
                path.cubicTo(10.0f, 13.2f, 8.0f, 14.8f, 8.0f, 17.8f);
                path.lineTo(8.0f, 19.7f);
                path.moveTo(16.0f, 4.3f);
                path.lineTo(16.0f, 6.2f);
                path.cubicTo(16.0f, 9.2f, 14.0f, 10.8f, 12f, 12f);
                path.cubicTo(14.0f, 13.2f, 16.0f, 14.8f, 16.0f, 17.8f);
                path.lineTo(16.0f, 19.7f);
                canvas.drawPath(path, stroke);
                path.reset();
                path.moveTo(9.9f, 18.0f);
                path.lineTo(14.1f, 18.0f);
                path.lineTo(12f, 15.2f);
                path.close();
                canvas.drawPath(path, fill);
                break;
            }
            case REFRESH: {
                // 刷新直播源：电视机 + 屏内刷新箭头
                rect.set(2.8f, 4.8f, 19.2f, 16.6f);
                canvas.drawRoundRect(rect, 2.6f, 2.6f, stroke);
                canvas.drawLine(11f, 16.6f, 11f, 19.5f, stroke);
                canvas.drawLine(7.4f, 19.8f, 14.6f, 19.8f, stroke);
                refreshArc(canvas, 11f, 10.7f, 3.0f, -50f, 290f, 1.7f, 1.05f);
                break;
            }
            case RESET: {
                // 恢复默认设置：整圈回退箭头 + 中心点
                refreshArc(canvas, 12f, 12f, 7.2f, 55f, 285f, 2.3f, 1.55f);
                canvas.drawCircle(12f, 12f, 1.9f, fill);
                break;
            }
            case INFO: {
                canvas.drawCircle(12f, 12f, 8.8f, stroke);
                canvas.drawLine(12f, 11f, 12f, 16.4f, stroke);
                canvas.drawCircle(12f, 7.7f, 1.05f, fill);
                break;
            }
            case BACK: {
                canvas.drawLine(19f, 12f, 5.2f, 12f, stroke);
                canvas.drawLine(11f, 6.2f, 5.2f, 12f, stroke);
                canvas.drawLine(11f, 17.8f, 5.2f, 12f, stroke);
                break;
            }
            case CHIP: {
                rect.set(3.5f, 5.5f, 20.5f, 18.5f);
                canvas.drawRoundRect(rect, 6.5f, 6.5f, stroke);
                canvas.drawLine(8f, 12f, 16f, 12f, stroke);
                break;
            }
            case FAILOVER: {
                // 自动切换备用线路：一路分叉成主 / 备两条输出
                canvas.drawCircle(4.7f, 12f, 1.7f, fill);
                canvas.drawLine(6.4f, 12f, 10.2f, 12f, stroke);
                path.reset();
                path.moveTo(10.2f, 12f);
                path.cubicTo(12.3f, 12f, 12.0f, 7.0f, 14.8f, 7.0f);
                path.lineTo(19.0f, 7.0f);
                path.moveTo(10.2f, 12f);
                path.cubicTo(12.3f, 12f, 12.0f, 17.0f, 14.8f, 17.0f);
                path.lineTo(19.0f, 17.0f);
                canvas.drawPath(path, stroke);
                arrowHead(canvas, 20.6f, 7.0f, 1f, 0f, 2.3f, 1.55f);
                arrowHead(canvas, 20.6f, 17.0f, 1f, 0f, 2.3f, 1.55f);
                break;
            }
            case LIST: {
                canvas.drawCircle(5.4f, 7.2f, 1.3f, fill);
                canvas.drawCircle(5.4f, 12f, 1.3f, fill);
                canvas.drawCircle(5.4f, 16.8f, 1.3f, fill);
                canvas.drawLine(9.4f, 7.2f, 20f, 7.2f, stroke);
                canvas.drawLine(9.4f, 12f, 20f, 12f, stroke);
                canvas.drawLine(9.4f, 16.8f, 20f, 16.8f, stroke);
                break;
            }
            case THEME: {
                // 应用主题：调色板 + 拇指孔 + 三颗颜料点
                path.reset();
                path.moveTo(12f, 3.2f);
                path.cubicTo(6.8f, 3.2f, 3.1f, 7.0f, 3.1f, 11.8f);
                path.cubicTo(3.1f, 16.6f, 6.7f, 20.8f, 10.8f, 20.8f);
                path.cubicTo(12.6f, 20.8f, 13.6f, 19.7f, 13.6f, 18.3f);
                path.cubicTo(13.6f, 17.5f, 13.3f, 17.0f, 13.0f, 16.5f);
                path.cubicTo(12.7f, 16.0f, 12.9f, 15.3f, 13.7f, 15.1f);
                path.cubicTo(14.0f, 15.0f, 14.4f, 15.0f, 14.9f, 15.0f);
                path.lineTo(16.6f, 15.0f);
                path.cubicTo(18.9f, 15.0f, 20.9f, 13.2f, 20.9f, 11.0f);
                path.cubicTo(20.9f, 6.6f, 17.0f, 3.2f, 12f, 3.2f);
                path.close();
                canvas.drawPath(path, stroke);
                canvas.drawCircle(7.9f, 14.0f, 1.55f, stroke);
                canvas.drawCircle(8.3f, 8.6f, 1.15f, fill);
                canvas.drawCircle(12.3f, 7.1f, 1.15f, fill);
                canvas.drawCircle(16.2f, 9.0f, 1.15f, fill);
                break;
            }
            case LIVE_SOURCE: {
                // 当前直播源：广播发射塔 + 两侧信号波
                canvas.drawCircle(12f, 10.4f, 1.6f, fill);
                canvas.drawLine(12f, 21f, 9.2f, 12.4f, stroke);
                canvas.drawLine(12f, 21f, 14.8f, 12.4f, stroke);
                canvas.drawLine(10.2f, 16.4f, 13.8f, 16.4f, stroke);
                rect.set(6.3f, 4.7f, 17.7f, 16.1f);
                canvas.drawArc(rect, 138f, 84f, false, stroke);
                canvas.drawArc(rect, 318f, 84f, false, stroke);
                rect.set(3.3f, 1.7f, 20.7f, 19.1f);
                canvas.drawArc(rect, 136f, 88f, false, stroke);
                canvas.drawArc(rect, 316f, 88f, false, stroke);
                break;
            }
            case VOD_SOURCE: {
                // 影视采集源：胶片盘
                canvas.drawCircle(12f, 12f, 7.6f, stroke);
                canvas.drawCircle(12f, 12f, 1.85f, fill);
                canvas.drawCircle(12f, 7.65f, 1.45f, fill);
                canvas.drawCircle(8.3f, 14.2f, 1.45f, fill);
                canvas.drawCircle(15.7f, 14.2f, 1.45f, fill);
                break;
            }
            case REFRESH_VOD: {
                // 刷新影视配置：胶片画框（齿孔 + 画格）+ 画格内刷新箭头
                rect.set(3.0f, 6.4f, 21.0f, 19.4f);
                canvas.drawRoundRect(rect, 2.4f, 2.4f, stroke);
                for (int i = 0; i < 3; i++) {
                    float y = 9.3f + i * 3.55f;
                    canvas.drawCircle(5.5f, y, 0.8f, fill);
                    canvas.drawCircle(18.5f, y, 0.8f, fill);
                }
                refreshArc(canvas, 12f, 12.9f, 2.95f, -50f, 290f, 1.65f, 1.0f);
                break;
            }
            case UPDATE: {
                // 检查更新：下载托盘 + 向下箭头
                canvas.drawLine(12f, 3.6f, 12f, 14.8f, stroke);
                canvas.drawLine(7.8f, 10.6f, 12f, 14.8f, stroke);
                canvas.drawLine(16.2f, 10.6f, 12f, 14.8f, stroke);
                path.reset();
                path.moveTo(4.4f, 14.8f);
                path.lineTo(4.4f, 18.2f);
                path.cubicTo(4.4f, 19.2f, 5.2f, 20.0f, 6.2f, 20.0f);
                path.lineTo(17.8f, 20.0f);
                path.cubicTo(18.8f, 20.0f, 19.6f, 19.2f, 19.6f, 18.2f);
                path.lineTo(19.6f, 14.8f);
                canvas.drawPath(path, stroke);
                break;
            }
            case ABOUT: {
                // 关于云视TV：云朵 + 信息 i
                path.reset();
                path.moveTo(7.0f, 18.4f);
                path.cubicTo(4.2f, 18.4f, 2.2f, 16.6f, 2.2f, 14.2f);
                path.cubicTo(2.2f, 12.2f, 3.5f, 10.6f, 5.3f, 10.0f);
                path.cubicTo(5.8f, 6.6f, 8.5f, 4.2f, 11.7f, 4.2f);
                path.cubicTo(15.0f, 4.2f, 17.7f, 6.6f, 18.1f, 9.9f);
                path.cubicTo(20.1f, 10.3f, 21.6f, 12.0f, 21.6f, 14.1f);
                path.cubicTo(21.6f, 16.6f, 19.6f, 18.4f, 16.9f, 18.4f);
                path.close();
                canvas.drawPath(path, stroke);
                canvas.drawCircle(12f, 8.9f, 1.05f, fill);
                canvas.drawLine(12f, 11.4f, 12f, 15.2f, stroke);
                break;
            }
            default:
                break;
        }
        canvas.restore();
    }
}
