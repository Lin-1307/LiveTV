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
    public static final int ASPECT = 7;
    public static final int DECODER = 8;
    public static final int BUFFER = 9;
    public static final int REFRESH = 10;
    public static final int RESET = 11;
    public static final int INFO = 12;
    public static final int BACK = 13;
    public static final int CHIP = 14;
    public static final int FALLBACK = 15;
    public static final int LIST = 16;
    public static final int THEME = 17;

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
                rect.set(3f, 5.5f, 21f, 18.5f);
                canvas.drawRoundRect(rect, 2.4f, 2.4f, stroke);
                canvas.drawLine(9f, 5.5f, 9f, 18.5f, stroke);
                canvas.drawLine(15f, 5.5f, 15f, 18.5f, stroke);
                break;
            }
            case DECODER: {
                rect.set(6.5f, 6.5f, 17.5f, 17.5f);
                canvas.drawRoundRect(rect, 2.2f, 2.2f, stroke);
                canvas.drawLine(9.6f, 12f, 11.4f, 13.8f, stroke);
                canvas.drawLine(11.4f, 13.8f, 14.6f, 10.2f, stroke);
                for (int i = 0; i < 3; i++) {
                    float y = 9.2f + i * 2.8f;
                    canvas.drawLine(3.2f, y, 5.2f, y, stroke);
                    canvas.drawLine(18.8f, y, 20.8f, y, stroke);
                }
                break;
            }
            case BUFFER: {
                canvas.drawLine(4f, 7.5f, 20f, 7.5f, stroke);
                canvas.drawLine(4f, 12f, 16f, 12f, stroke);
                canvas.drawLine(4f, 16.5f, 12f, 16.5f, stroke);
                break;
            }
            case REFRESH: {
                rect.set(4.2f, 4.2f, 19.8f, 19.8f);
                canvas.drawArc(rect, -60f, 300f, false, stroke);
                path.reset();
                path.moveTo(19.6f, 3.4f);
                path.lineTo(19.6f, 8.4f);
                path.lineTo(14.6f, 8.4f);
                canvas.drawPath(path, stroke);
                break;
            }
            case RESET: {
                rect.set(4.2f, 4.2f, 19.8f, 19.8f);
                canvas.drawArc(rect, 120f, 300f, false, stroke);
                path.reset();
                path.moveTo(4.4f, 20.6f);
                path.lineTo(4.4f, 15.6f);
                path.lineTo(9.4f, 15.6f);
                canvas.drawPath(path, stroke);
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
            case FALLBACK: {
                // two opposite arrows: switch to backup line
                canvas.drawLine(4.5f, 8.5f, 19.5f, 8.5f, stroke);
                canvas.drawLine(15.8f, 4.8f, 19.5f, 8.5f, stroke);
                canvas.drawLine(15.8f, 12.2f, 19.5f, 8.5f, stroke);
                canvas.drawLine(4.5f, 15.5f, 19.5f, 15.5f, stroke);
                canvas.drawLine(8.2f, 11.8f, 4.5f, 15.5f, stroke);
                canvas.drawLine(8.2f, 19.2f, 4.5f, 15.5f, stroke);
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
                // 明暗主题：半实心圆 + 外侧光芒
                canvas.drawCircle(12f, 12f, 5.2f, stroke);
                rect.set(6.8f, 6.8f, 17.2f, 17.2f);
                path.reset();
                path.addArc(rect, 90f, 180f);
                path.close();
                canvas.drawPath(path, fill);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    float x1 = (float) (12 + Math.cos(a) * 7.4);
                    float y1 = (float) (12 + Math.sin(a) * 7.4);
                    float x2 = (float) (12 + Math.cos(a) * 9.4);
                    float y2 = (float) (12 + Math.sin(a) * 9.4);
                    canvas.drawLine(x1, y1, x2, y2, stroke);
                }
                break;
            }
            default:
                break;
        }
        canvas.restore();
    }
}
