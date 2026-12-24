package com.livetv.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Shared visual language, taken from the reference 云视界 home design. */
public final class Ui {
    private Ui() {}

    public static final int BG = 0xFF0F0F14;
    public static final int BG_DEEP = 0xFF0B0B0E;
    public static final int CARD = 0xFF181B22;
    public static final int CARD_HOVER = 0xFF202530;
    public static final int PANEL = 0xFF12151C;
    public static final int NAV_BG = 0xFF0B0D12;
    public static final int ACTIVE = 0xFF1E2A3A;
    public static final int ACTIVE_STROKE = 0xFF2F4B6E;
    public static final int ACCENT = 0xFF3B82F6;
    public static final int TEXT_PRIMARY = 0xFFEEF3F9;
    public static final int TEXT_TITLE = 0xFFE3EAF2;
    public static final int TEXT_SOFT = 0xFFD6E0EB;
    public static final int TEXT_MUTED = 0xFF8B9EB5;
    public static final int TEXT_DIM = 0xFF7F92AA;
    public static final int TEXT_FAINT = 0xFF657B93;
    public static final int ICON_BG = 0xFF1E293B;
    public static final int ICON_TEXT = 0xFF9BB9DF;
    public static final int ICON_TEXT_LIGHT = 0xFF8BB0E0;
    public static final int PILL_BG = 0xFF1E2530;
    public static final int WHITE = 0xFFFFFFFF;

    private static final Map<Integer, Typeface> FONT_CACHE = new HashMap<>();
    private static Typeface interRegular;

    /** True on phone-sized screens in either orientation (smallest width < 600dp). */
    public static boolean isCompact(Context c) {
        return c.getResources().getConfiguration().smallestScreenWidthDp < 600;
    }

    /** True while the current configuration is portrait (narrower than tall). */
    public static boolean isPortrait(Context c) {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    /** Touch control button used by the phone player bars (not focusable, so D-pad skips it). */
    public static TextView touchButton(Context c, String text) {
        TextView b = new TextView(c);
        b.setText(text);
        b.setTextSize(14f);
        b.setTypeface(font(c, 600));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(touchBtnBg(c));
        b.setPadding(dp(c, 12), dp(c, 11), dp(c, 12), dp(c, 11));
        b.setFocusable(false);
        b.setClickable(true);
        return b;
    }

    public static StateListDrawable touchBtnBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(0x553EA6FF, 22, 0xCC3EA6FF, 1.4f, c));
        s.addState(new int[]{android.R.attr.state_enabled}, roundStroke(0x331E293B, 22, 0x40FFFFFF, 1f, c));
        s.addState(new int[]{}, roundStroke(0x331E293B, 22, 0x40FFFFFF, 1f, c));
        return s;
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static float dpf(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static int sp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, c.getResources().getDisplayMetrics()));
    }

    public static Typeface font(Context c, int weight) {
        Integer key = weight;
        Typeface cached = FONT_CACHE.get(key);
        if (cached != null) return cached;
        Typeface result;
        try {
            if (interRegular == null) {
                interRegular = Typeface.createFromAsset(c.getApplicationContext().getAssets(), "fonts/Inter.ttf");
            }
            if (Build.VERSION.SDK_INT >= 28) {
                result = Typeface.create(interRegular, weight, false);
            } else {
                result = Typeface.create(interRegular, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
            }
        } catch (Throwable t) {
            result = Typeface.create(Typeface.SANS_SERIF, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
        }
        FONT_CACHE.put(key, result);
        return result;
    }

    public static GradientDrawable round(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dpf(c, radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(int color, float radiusDp, int strokeColor, float strokeDp, Context c) {
        GradientDrawable d = round(color, radiusDp, c);
        d.setStroke(Math.max(1, Math.round(dpf(c, strokeDp))), strokeColor);
        return d;
    }

    public static GradientDrawable gradient(int[] colors, GradientDrawable.Orientation orientation, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable(orientation, colors);
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dpf(c, radiusDp));
        return d;
    }

    public static GradientDrawable gradientStroke(int[] colors, GradientDrawable.Orientation orientation, float radiusDp, int strokeColor, float strokeDp, Context c) {
        GradientDrawable d = gradient(colors, orientation, radiusDp, c);
        d.setStroke(Math.max(1, Math.round(dpf(c, strokeDp))), strokeColor);
        return d;
    }

    /** 24dp card with focus/hover feedback. */
    public static StateListDrawable cardBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(CARD_HOVER, 24, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(CARD_HOVER, 24, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 24, ACTIVE_STROKE, 1.2f, c));
        s.addState(new int[]{}, roundStroke(CARD, 24, 0x14FFFFFF, 1f, c));
        return s;
    }

    /** Foreground focus ring for clipped cards (preview card). */
    public static StateListDrawable focusBorder(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(0x00000000, 24, ACCENT, 3.2f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(0x00000000, 24, ACCENT, 3.2f, c));
        s.addState(new int[]{}, round(0x00000000, 24, c));
        return s;
    }

    /** 16dp inner card (guide cards, movie cards). */
    public static StateListDrawable smallCardBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(CARD_HOVER, 16, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(CARD_HOVER, 16, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 16, ACTIVE_STROKE, 1.2f, c));
        s.addState(new int[]{}, roundStroke(CARD, 16, 0x0DFFFFFF, 1f, c));
        return s;
    }

    /** Channel list row: active + focused states from the reference design. */
    public static StateListDrawable channelItemBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(ACTIVE, 16, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(ACTIVE, 16, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 16, ACTIVE_STROKE, 1.2f, c));
        s.addState(new int[]{}, roundStroke(0x00000000, 16, 0x00000000, 1f, c));
        return s;
    }

    /** Bottom navigation items. */
    public static StateListDrawable navItemBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(ACTIVE, 30, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(ACTIVE, 30, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 30, ACTIVE_STROKE, 1.0f, c));
        s.addState(new int[]{}, round(0x00000000, 30, c));
        return s;
    }

    /** Setting rows / category rows / dialog option pills. */
    public static StateListDrawable rowBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(ACTIVE, 14, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(ACTIVE, 14, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 14, ACTIVE_STROKE, 1.2f, c));
        s.addState(new int[]{}, roundStroke(0x00000000, 14, 0x00000000, 1f, c));
        return s;
    }

    public static StateListDrawable chipBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(ACTIVE, 30, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(ACTIVE, 30, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 30, ACTIVE_STROKE, 1.2f, c));
        s.addState(new int[]{}, roundStroke(PILL_BG, 30, 0x14FFFFFF, 1f, c));
        return s;
    }

    public static ColorStateList interactiveTextColor(int normal, int focused) {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{android.R.attr.state_selected},
                        new int[]{}
                },
                new int[]{focused, focused, focused, normal});
    }

    public static TextView tv(Context c, CharSequence text, float sizeSp, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setTypeface(font(c, weight));
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    public static TextView multiTv(Context c, CharSequence text, float sizeSp, int color, int weight) {
        TextView t = tv(c, text, sizeSp, color, weight);
        t.setSingleLine(false);
        return t;
    }

    public static TextView label(Context c, CharSequence text, float sizeSp, int color, int weight) {
        TextView t = tv(c, text, sizeSp, color, weight);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    public static View divider(Context c, int color) {
        View v = new View(c);
        v.setBackgroundColor(color);
        return v;
    }

    public static View vspace(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new android.widget.LinearLayout.LayoutParams(1, dp(c, dp)));
        return v;
    }

    public static View hspace(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new android.widget.LinearLayout.LayoutParams(dp(c, dp), 1));
        return v;
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
    }

    private static final String[] WEEK = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};

    public static String clock(long millis) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(millis));
    }

    public static String dateCn(long millis) {
        Date d = new Date(millis);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTime(d);
        // Follow the reference: "4月15日 周二"
        String w = WEEK[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        return (cal.get(java.util.Calendar.MONTH) + 1) + "月" + cal.get(java.util.Calendar.DAY_OF_MONTH) + "日 " + w;
    }

    public static String hhmm(long millis) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(millis));
    }

    public static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static int argb(int a, int r, int g, int b) {
        return Color.argb(a, r, g, b);
    }
}
