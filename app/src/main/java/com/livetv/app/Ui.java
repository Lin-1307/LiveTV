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
import android.util.DisplayMetrics;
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

/** Shared visual language, taken from the reference 云视TV home design. */
public final class Ui {
    private Ui() {}

    // 全局主题色板：默认深色；AppTheme.apply() 会按当前主题重写为深色 / 浅色对应值。
    public static int BG = 0xFF0F0F14;
    public static int BG_DEEP = 0xFF0B0B0E;
    public static int CARD = 0xFF181B22;
    public static int CARD_HOVER = 0xFF202530;
    public static int PANEL = 0xFF12151C;
    public static int NAV_BG = 0xFF0B0D12;
    public static int ACTIVE = 0xFF1E2A3A;
    public static int ACTIVE_STROKE = 0xFF2F4B6E;
    public static int ACCENT = 0xFF3B82F6;
    public static int TEXT_PRIMARY = 0xFFEEF3F9;
    public static int TEXT_TITLE = 0xFFE3EAF2;
    public static int TEXT_SOFT = 0xFFD6E0EB;
    public static int TEXT_MUTED = 0xFF8B9EB5;
    public static int TEXT_DIM = 0xFF7F92AA;
    public static int TEXT_FAINT = 0xFF657B93;
    public static int ICON_BG = 0xFF1E293B;
    public static int ICON_TEXT = 0xFF9BB9DF;
    public static int ICON_TEXT_LIGHT = 0xFF8BB0E0;
    public static int PILL_BG = 0xFF1E2530;
    public static final int WHITE = 0xFFFFFFFF;

    /** 按主题重写 UI 色板（深色恢复原始值，浅色换白底深字，2027新年换墨青底 + 鎏金强调 + 朱砂选中）。 */
    static void applyTheme(int kind) {
        if (kind == AppTheme.KIND_LIGHT) {
            BG = 0xFFF1F5F9;
            BG_DEEP = 0xFFE9EEF5;
            CARD = 0xFFFFFFFF;
            CARD_HOVER = 0xFFEAF2FF;
            PANEL = 0xFFFFFFFF;
            NAV_BG = 0xFFE9EEF5;
            ACTIVE = 0xFFDCEAFF;
            ACTIVE_STROKE = 0xFF8FC0FF;
            ACCENT = 0xFF1677FF;
            TEXT_PRIMARY = 0xFF0F172A;
            TEXT_TITLE = 0xFF172033;
            TEXT_SOFT = 0xFF1E293B;
            TEXT_MUTED = 0xFF56657A;
            TEXT_DIM = 0xFF5B6B80;
            TEXT_FAINT = 0xFF64748B;
            ICON_BG = 0xFFE2E8F0;
            ICON_TEXT = 0xFF1D4ED8;
            ICON_TEXT_LIGHT = 0xFF1D4ED8;
            PILL_BG = 0xFFE2E8F0;
        } else if (kind == AppTheme.KIND_NEW_YEAR) {
            // 国风「朱砂鎏金 · 青绿山水」：墨青底 + 鎏金强调 + 朱砂选中
            BG = 0xFF0C1517;
            BG_DEEP = 0xFF070D0F;
            CARD = 0xFF112024;
            CARD_HOVER = 0xFF1C3236;
            PANEL = 0xFF112024;
            NAV_BG = 0xFF0A1214;
            ACTIVE = 0xFF5A1D18;
            ACTIVE_STROKE = 0xFFD9A84E;
            ACCENT = 0xFFE8B54F;
            TEXT_PRIMARY = 0xFFFFF4E2;
            TEXT_TITLE = 0xFFFCE9C8;
            TEXT_SOFT = 0xFFEAD9BD;
            TEXT_MUTED = 0xFFC0AE90;
            TEXT_DIM = 0xFFAE9A7C;
            TEXT_FAINT = 0xFF94805F;
            ICON_BG = 0xFF1C3438;
            ICON_TEXT = 0xFFF0C36A;
            ICON_TEXT_LIGHT = 0xFFE9B44C;
            PILL_BG = 0xFF1B3034;
        } else {
            BG = 0xFF0F0F14;
            BG_DEEP = 0xFF0B0B0E;
            CARD = 0xFF181B22;
            CARD_HOVER = 0xFF202530;
            PANEL = 0xFF12151C;
            NAV_BG = 0xFF0B0D12;
            ACTIVE = 0xFF1E2A3A;
            ACTIVE_STROKE = 0xFF2F4B6E;
            ACCENT = 0xFF3B82F6;
            TEXT_PRIMARY = 0xFFEEF3F9;
            TEXT_TITLE = 0xFFE3EAF2;
            TEXT_SOFT = 0xFFD6E0EB;
            TEXT_MUTED = 0xFF8B9EB5;
            TEXT_DIM = 0xFF7F92AA;
            TEXT_FAINT = 0xFF657B93;
            ICON_BG = 0xFF1E293B;
            ICON_TEXT = 0xFF9BB9DF;
            ICON_TEXT_LIGHT = 0xFF8BB0E0;
            PILL_BG = 0xFF1E2530;
        }
    }

    private static final Map<Integer, Typeface> FONT_CACHE = new HashMap<>();
    private static Typeface interRegular;

    /** True on phone-sized screens in either orientation (smallest width < 600dp). */
    public static boolean isCompact(Context c) {
        return c.getResources().getConfiguration().smallestScreenWidthDp < 600;
    }

    /** 电视 / 大屏（非 compact）控件与间距整体放大倍数：按钮、图标、内边距随之变大。 */
    public static final float TV_DP_SCALE = 1.2f;

    /** 电视 / 大屏（非 compact）统一字体放大倍数：sp 文本整体变大，沙发观看距离下也清晰。 */
    public static final float TV_FONT_SCALE = 1.2f;

    /** 非手机（电视 / 平板）返回放大倍数，手机 compact 返回 1（保持原有尺寸不变）。 */
    private static float tvScale(Context c) {
        return isCompact(c) ? 1f : TV_DP_SCALE;
    }

    /**
     * 应用内实际生效的文字倍率：电视 / 大屏固定 1.2×（不叠乘系统字体缩放，避免系统 fontScale 偏大的
     * 电视盒子上导航标签、弹窗文字被撑出屏幕）；手机（compact）跟随系统字体缩放。
     */
    public static float textScale(Context c) {
        if (!isCompact(c)) return TV_FONT_SCALE;
        float fs = c.getResources().getConfiguration().fontScale;
        return fs > 0.1f ? fs : 1f;
    }

    /**
     * 把设计稿中的 sp 数值换算为实际像素。直接按 density × {@link #textScale} 计算并调用
     * setTextSize(PX)，不依赖 DisplayMetrics.scaledDensity（高版本系统会忽略对它的改写）。
     */
    public static float spToPx(Context c, float sizeSp) {
        return sizeSp * c.getResources().getDisplayMetrics().density * textScale(c);
    }

    /** 按应用统一文字倍率设置 TextView 字号；替代直接 setTextSize(SP)，电视端不会被系统字体缩放撑大。 */
    public static void textSize(TextView t, float sizeSp) {
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, spToPx(t.getContext(), sizeSp));
    }

    /** True while the current configuration is portrait (narrower than tall). */
    public static boolean isPortrait(Context c) {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    public static int dp(Context c, float v) {
        return Math.round(v * tvScale(c) * c.getResources().getDisplayMetrics().density);
    }

    public static float dpf(Context c, float v) {
        return v * tvScale(c) * c.getResources().getDisplayMetrics().density;
    }

    public static int sp(Context c, float v) {
        return Math.round(spToPx(c, v));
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
        s.addState(new int[]{}, roundStroke(CARD, 24, AppTheme.c(0x14FFFFFF), 1f, c));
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

    /** 直角聚焦描边：直播预览画面去除圆角框后，聚焦时只画一圈直角高亮边（不裁剪画面）。 */
    public static StateListDrawable focusBorderSharp(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(0x00000000, 0, ACCENT, 3.2f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(0x00000000, 0, ACCENT, 3.2f, c));
        s.addState(new int[]{}, round(0x00000000, 0, c));
        return s;
    }

    /** 16dp inner card (guide cards, movie cards). */
    public static StateListDrawable smallCardBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, roundStroke(CARD_HOVER, 16, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, roundStroke(CARD_HOVER, 16, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, roundStroke(ACTIVE, 16, ACTIVE_STROKE, 1.2f, c));
        s.addState(new int[]{}, roundStroke(CARD, 16, AppTheme.c(0x0DFFFFFF), 1f, c));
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
        s.addState(new int[]{}, roundStroke(PILL_BG, 30, AppTheme.c(0x14FFFFFF), 1f, c));
        return s;
    }

    public static ColorStateList interactiveTextColor(int normal, int focused) {
        // 浅色主题里胶囊 / 行聚焦时是浅蓝底（ACTIVE = #DCEAFF），白字会看不清，所有状态统一用普通深色文字；
        // 深色与 2027 新年主题聚焦 / 按下时是深色底，用高亮白字。
        if (AppTheme.light()) {
            return new ColorStateList(new int[][]{new int[]{}}, new int[]{normal});
        }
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
        textSize(t, sizeSp);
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
