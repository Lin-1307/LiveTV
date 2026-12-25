package com.livetv.app;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Top status bar: dynamic time/date, signal bars, battery and the right-side profile pill. */
public class StatusBarView extends LinearLayout {
    private final TextView timeView;
    private final TextView dateView;
    private final TextView batteryText;
    private final BatteryView batteryView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshTimeAndBattery();
            handler.postDelayed(this, 10_000);
        }
    };

    public StatusBarView(Context c) {
        super(c);
        setOrientation(VERTICAL);
        // Vertical gradient approximating rgba(0,0,0,.7) -> rgba(0,0,0,.2), plus transparent fallback.
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{AppTheme.c(0xB3000000), AppTheme.c(0x22000000)});
        setBackground(bg);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = Ui.dp(c, 28);
        row.setPadding(padH, Ui.dp(c, 12), padH, Ui.dp(c, 12));
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        timeView = Ui.tv(c, "00:00", 19f, AppTheme.c(0xFFEAEEF2), 600);
        timeView.setLetterSpacing(0.02f);
        left.addView(timeView);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = Ui.dp(c, 16);
        dateView = Ui.tv(c, "", 14.5f, AppTheme.c(0xFF9AA6B2), 400);
        left.addView(dateView, dlp);
        row.addView(left, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout right = new LinearLayout(c);
        right.setOrientation(HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL);

        SignalView signal = new SignalView(c);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(c, 22), Ui.dp(c, 20));
        right.addView(signal, slp);

        batteryText = Ui.tv(c, "82%", 12.5f, AppTheme.c(0xFFB0C8E0), 500);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        blp.leftMargin = Ui.dp(c, 22);
        right.addView(batteryText, blp);

        batteryView = new BatteryView(c);
        LinearLayout.LayoutParams bvlp = new LinearLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 13));
        bvlp.leftMargin = Ui.dp(c, 6);
        right.addView(batteryView, bvlp);

        // Right-side pill: avatar + name, like .user-profile in the reference.
        LinearLayout profile = new LinearLayout(c);
        profile.setOrientation(HORIZONTAL);
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.setBackground(Ui.round(AppTheme.c(0x14FFFFFF), 40, c));
        profile.setPadding(Ui.dp(c, 7), Ui.dp(c, 5), Ui.dp(c, 14), Ui.dp(c, 5));
        TextView avatar = Ui.label(c, "A", 13f, Color.WHITE, 600);
        GradientDrawable avBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{AppTheme.c(0xFF3A6EA5), AppTheme.c(0xFF1E3B5C)});
        avBg.setShape(GradientDrawable.OVAL);
        avatar.setBackground(avBg);
        profile.addView(avatar, new LayoutParams(Ui.dp(c, 32), Ui.dp(c, 32)));
        TextView name = Ui.tv(c, "Alex", 13f, AppTheme.c(0xFFD0DAE8), 400);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = Ui.dp(c, 10);
        profile.addView(name, nlp);

        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        plp.leftMargin = Ui.dp(c, 24);
        right.addView(profile, plp);

        row.addView(right, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        View divider = new View(c);
        divider.setBackgroundColor(AppTheme.c(0x0DFFFFFF));
        addView(divider, new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(c, 1))));

        refreshTimeAndBattery();
    }

    private void refreshTimeAndBattery() {
        long now = System.currentTimeMillis();
        timeView.setText(Ui.clock(now));
        dateView.setText(Ui.dateCn(now));
        int pct = 82;
        try {
            Intent b = getContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                boolean present = b.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false);
                if (present && level >= 0 && scale > 0) {
                    pct = Math.round(level * 100f / scale);
                }
            }
        } catch (Throwable ignored) {}
        batteryText.setText(pct + "%");
        batteryView.setPercent(pct);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    /** Four rounded signal bars, matching .signal span in the HTML. */
    static class SignalView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] heights = {6, 10, 14, 18};
        private final int[] alphas = {178, 178, 178, 76};

        SignalView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            float w = 4f * density;
            float gap = 4f * density;
            float total = heights.length * w + (heights.length - 1) * gap;
            float x = (getWidth() - total) / 2f;
            float bottom = getHeight() / 2f + 9f * density;
            for (int i = 0; i < heights.length; i++) {
                paint.setColor(AppTheme.light() ? Color.argb(alphas[i], 0x47, 0x55, 0x69)
                        : Color.argb(alphas[i], 0xB0, 0xC8, 0xE0));
                float h = heights[i] * density;
                float left = x + i * (w + gap);
                canvas.drawRoundRect(new RectF(left, bottom - h, left + w, bottom), w / 2f, w / 2f, paint);
            }
        }
    }

    /** Outlined battery with a fill bar, like .battery-level in the HTML. */
    static class BatteryView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int percent = 82;

        BatteryView(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
        }

        void setPercent(int p) {
            percent = Math.max(0, Math.min(100, p));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = getResources().getDisplayMetrics().density;
            float stroke = 1.5f * d;
            paint.setColor(AppTheme.c(0xFFB0C8E0));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            RectF body = new RectF(stroke / 2f, stroke / 2f, getWidth() - 5f * d, getHeight() - stroke / 2f);
            canvas.drawRoundRect(body, 3f * d, 3f * d, paint);
            paint.setStyle(Paint.Style.FILL);
            RectF nub = new RectF(getWidth() - 4f * d, getHeight() * 0.3f, getWidth(), getHeight() * 0.7f);
            canvas.drawRoundRect(nub, 1f * d, 1f * d, paint);
            float innerPad = stroke + 1f * d;
            float fillW = (body.width() - 2 * innerPad) * (percent / 100f);
            if (fillW > 0) {
                RectF fill = new RectF(body.left + innerPad, body.top + innerPad, body.left + innerPad + fillW, body.bottom - innerPad);
                paint.setColor(AppTheme.c(0xFFB0C8E0));
                canvas.drawRoundRect(fill, 1.5f * d, 1.5f * d, paint);
            }
        }
    }
}
