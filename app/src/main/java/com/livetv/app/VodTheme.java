package com.livetv.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.TextView;

/**
 * Visual language for the 影视 tab, taken from 视频UI.html:
 * deep navy background with a soft top-left glow, #141a24 panels, 999px style pills,
 * #3ea6ff accent and ok/warn/bad status colours for sources and line health.
 */
final class VodTheme {
    private VodTheme() {}

    // 全局主题色板：默认深色；AppTheme.apply() 会按当前主题重写为深色 / 浅色对应值。
    static int BG = 0xFF0B0E14;
    static int GLOW = 0xFF16233A;
    static int PANEL = 0xFF141A24;
    static int PANEL2 = 0xFF1B2330;
    static int TEXT = 0xFFE8EDF5;
    static int MUTED = 0xFF8A97AB;
    static int SOFT = 0xFFC4D2E2;
    static int FAINT = 0xFF657B93;
    static int ACCENT = 0xFF3EA6FF;
    static int ACCENT_BRIGHT = 0xFF6DC2FF;
    static int ACCENT_RING = 0xFFB9E0FF;
    static int ACCENT_DARK = 0xFF04121F;
    static int OK = 0xFF3DDC97;
    static int WARN = 0xFFFFB020;
    static int BAD = 0xFFFF5C5C;
    static int UNKNOWN = 0xFF8A97AB;

    static int KEY_BG = 0xFF222C3A;
    static int KEY_BORDER = 0xFF344155;
    static int KEY_TEXT = 0xFFC9D4E3;

    static int BORDER = 0x14FFFFFF;       // rgba(255,255,255,.08)
    static int BORDER_SOFT = 0x0DFFFFFF;  // rgba(255,255,255,.05)
    static int ACCENT_SOFT = 0x663EA6FF;  // accent 40%
    static int DIVIDER = 0x0FFFFFFF;      // subtle row divider

    static int OK_BG = 0x2E3DDC97, OK_STROKE = 0x593DDC97;
    static int WARN_BG = 0x2EFFB020, WARN_STROKE = 0x59FFB020;
    static int BAD_BG = 0x26FF5C5C, BAD_STROKE = 0x8CFF5C5C;

    private static int themeKind = AppTheme.KIND_DARK;

    /** 按主题重写色板（深色恢复原始值，浅色换白底深字 / 蓝强调，2027新年换墨青底 / 青绿山岚 / 鎏金强调）。 */
    static void applyTheme(int kind) {
        themeKind = kind;
        if (kind == AppTheme.KIND_LIGHT) {
            BG = 0xFFE9EEF5;
            GLOW = 0xFFD6E4F7;
            PANEL = 0xFFFFFFFF;
            PANEL2 = 0xFFE8EEF7;
            TEXT = 0xFF0F172A;
            MUTED = 0xFF56657A;
            SOFT = 0xFF334155;
            FAINT = 0xFF64748B;
            ACCENT = 0xFF1677FF;
            ACCENT_BRIGHT = 0xFF3B82F6;
            ACCENT_RING = 0xFF9CC9FF;
            ACCENT_DARK = 0xFFFFFFFF;
            OK = 0xFF16A36A;
            WARN = 0xFFD97706;
            BAD = 0xFFDC2626;
            UNKNOWN = 0xFF56657A;
            KEY_BG = 0xFFE2E8F0;
            KEY_BORDER = 0xFFCBD5E1;
            KEY_TEXT = 0xFF334155;
            BORDER = 0x1F0F172A;
            BORDER_SOFT = 0x140F172A;
            ACCENT_SOFT = 0x401677FF;
            DIVIDER = 0x1A0F172A;
            OK_BG = 0x2616A36A;
            OK_STROKE = 0x5916A36A;
            WARN_BG = 0x26D97706;
            WARN_STROKE = 0x59D97706;
            BAD_BG = 0x26DC2626;
            BAD_STROKE = 0x8CDC2626;
        } else if (kind == AppTheme.KIND_NEW_YEAR) {
            // ---- 2027 新年主题（国风「朱砂鎏金 · 青绿山水」）：墨青底 + 青绿山岚 + 鎏金强调
            BG = 0xFF0C1517;
            GLOW = 0xFF1B4B4A;
            PANEL = 0xFF112024;
            PANEL2 = 0xFF1A2F33;
            TEXT = 0xFFFFF4E2;
            MUTED = 0xFFC0AE90;
            SOFT = 0xFFEAD9BD;
            FAINT = 0xFF94805F;
            ACCENT = 0xFFE8B54F;
            ACCENT_BRIGHT = 0xFFFFD98A;
            ACCENT_RING = 0xFFFFE9B0;
            ACCENT_DARK = 0xFF17272A;
            OK = 0xFF3DDC97;
            WARN = 0xFFFFB020;
            BAD = 0xFFFF5C5C;
            UNKNOWN = 0xFFBFAC8C;
            KEY_BG = 0xFF1A2F33;
            KEY_BORDER = 0xFF8A6A32;
            KEY_TEXT = 0xFFEAD9BD;
            BORDER = 0x33E8B54F;
            BORDER_SOFT = 0x1FE8B54F;
            ACCENT_SOFT = 0x66E8B54F;
            DIVIDER = 0x24E8B54F;
            OK_BG = 0x2E3DDC97;
            OK_STROKE = 0x593DDC97;
            WARN_BG = 0x2EFFB020;
            WARN_STROKE = 0x59FFB020;
            BAD_BG = 0x26FF5C5C;
            BAD_STROKE = 0x8CFF5C5C;
        } else {
            BG = 0xFF0B0E14;
            GLOW = 0xFF16233A;
            PANEL = 0xFF141A24;
            PANEL2 = 0xFF1B2330;
            TEXT = 0xFFE8EDF5;
            MUTED = 0xFF8A97AB;
            SOFT = 0xFFC4D2E2;
            FAINT = 0xFF657B93;
            ACCENT = 0xFF3EA6FF;
            ACCENT_BRIGHT = 0xFF6DC2FF;
            ACCENT_RING = 0xFFB9E0FF;
            ACCENT_DARK = 0xFF04121F;
            OK = 0xFF3DDC97;
            WARN = 0xFFFFB020;
            BAD = 0xFFFF5C5C;
            UNKNOWN = 0xFF8A97AB;
            KEY_BG = 0xFF222C3A;
            KEY_BORDER = 0xFF344155;
            KEY_TEXT = 0xFFC9D4E3;
            BORDER = 0x14FFFFFF;
            BORDER_SOFT = 0x0DFFFFFF;
            ACCENT_SOFT = 0x663EA6FF;
            DIVIDER = 0x0FFFFFFF;
            OK_BG = 0x2E3DDC97;
            OK_STROKE = 0x593DDC97;
            WARN_BG = 0x2EFFB020;
            WARN_STROKE = 0x59FFB020;
            BAD_BG = 0x26FF5C5C;
            BAD_STROKE = 0x8CFF5C5C;
        }
    }

    static final int STATUS_OK = 0;
    static final int STATUS_WARN = 1;
    static final int STATUS_BAD = 2;
    static final int STATUS_UNKNOWN = 3;

    private static final ColorMatrixColorFilter GRAY_FILTER;

    static {
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0f);
        GRAY_FILTER = new ColorMatrixColorFilter(cm);
    }

    static ColorMatrixColorFilter grayFilter() {
        return GRAY_FILTER;
    }

    static String statusLabel(int st) {
        switch (st) {
            case STATUS_OK: return "可用";
            case STATUS_WARN: return "降级";
            case STATUS_BAD: return "不可用";
            default: return "未检测";
        }
    }

    static int statusColor(int st) {
        switch (st) {
            case STATUS_OK: return OK;
            case STATUS_WARN: return WARN;
            case STATUS_BAD: return BAD;
            default: return UNKNOWN;
        }
    }

    static int statusBadgeStyle(int st) {
        if (st == STATUS_OK) return STATUS_OK;
        if (st == STATUS_WARN) return STATUS_WARN;
        if (st == STATUS_BAD) return STATUS_BAD;
        return STATUS_UNKNOWN;
    }

    // ------------------------------------------------------------------ drawables

    /** 0b0e14 with a radial glow (#16233a) placed at 20% width, above the top edge. */
    static GradientDrawable backdrop() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setColors(new int[]{GLOW, BG, BG});
        return g;
    }

    static void placeBackdrop(GradientDrawable g, int w, int h) {
        if (g == null || w <= 0 || h <= 0) return;
        g.setGradientCenter(Math.round(w * 0.2f) / (float) w, -0.1f);
        g.setGradientRadius(Math.max(w * 0.95f, 480f));
    }

    static GradientDrawable round(int color, float radiusDp, Context c) {
        return Ui.round(color, radiusDp, c);
    }

    static GradientDrawable stroke(int color, float radiusDp, int strokeColor, float strokeDp, Context c) {
        return Ui.roundStroke(color, radiusDp, strokeColor, strokeDp, c);
    }

    static GradientDrawable dashStroke(int color, float radiusDp, int strokeColor, float strokeDp,
                                       float dashDp, float gapDp, Context c) {
        GradientDrawable d = Ui.round(color, radiusDp, c);
        d.setStroke(Math.max(1, Ui.dp(c, strokeDp)), strokeColor, Math.max(1f, Ui.dpf(c, dashDp)),
                Math.max(1f, Ui.dpf(c, gapDp)));
        return d;
    }

    static GradientDrawable posterGradient(float radiusDp, Context c) {
        int[] colors = themeKind == AppTheme.KIND_LIGHT
                ? new int[]{0xFFE2E8F0, 0xFFCBD5E1}
                : themeKind == AppTheme.KIND_NEW_YEAR
                ? new int[]{0xFF2A4D4A, 0xFF112024}
                : new int[]{0xFF1D2A3D, 0xFF101722};
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(Ui.dpf(c, radiusDp));
        return d;
    }

    /** Poster bottom preset title scrim: dark theme black scrim, light theme white scrim (dark title text). */
    static GradientDrawable metaGradient() {
        if (themeKind == AppTheme.KIND_LIGHT) {
            return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00FFFFFF, 0xD9FFFFFF, 0xF7FFFFFF});
        }
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x8C000000, 0xE0000000});
    }

    // ------------------------------------------------------------------ category tabs

    static StateListDrawable tabBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(ACCENT, 30, ACCENT_RING, 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(ACCENT, 30, ACCENT_RING, 2f, c));
        s.addState(new int[]{android.R.attr.state_selected}, stroke(PANEL2, 30, ACCENT_SOFT, 1.2f, c));
        s.addState(new int[]{}, stroke(PANEL, 30, 0x00000000, 1f, c));
        return s;
    }

    static ColorStateList tabText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{android.R.attr.state_selected},
                        new int[]{}
                },
                new int[]{ACCENT_DARK, ACCENT_DARK, TEXT, MUTED});
    }

    // ------------------------------------------------------------------ pills / chips

    static StateListDrawable chipBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(ACCENT, 30, ACCENT_RING, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(ACCENT, 30, ACCENT_RING, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, stroke(PANEL2, 30, ACCENT, 1.4f, c));
        s.addState(new int[]{}, stroke(PANEL, 30, BORDER, 1f, c));
        return s;
    }

    static ColorStateList pillText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{android.R.attr.state_selected},
                        new int[]{}
                },
                new int[]{ACCENT_DARK, ACCENT_DARK, TEXT, SOFT});
    }

    // ------------------------------------------------------------------ header source chip

    static StateListDrawable sourceChipBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(PANEL2, 30, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(PANEL2, 30, ACCENT, 1.6f, c));
        s.addState(new int[]{}, stroke(PANEL, 30, 0x00000000, 1f, c));
        return s;
    }

    static ColorStateList sourceChipText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{TEXT, TEXT, MUTED});
    }

    // ------------------------------------------------------------------ buttons

    /** Accent filled button (.btn.primary): dark text, focus ring + slight scale. */
    static StateListDrawable primaryBtnBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(AppTheme.c(0xFF5AB7FF), 10, AppTheme.c(0xFFD3EBFF), 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(AppTheme.c(0xFF5AB7FF), 10, AppTheme.c(0xFFD3EBFF), 2f, c));
        s.addState(new int[]{}, stroke(ACCENT, 10, 0x00000000, 1f, c));
        return s;
    }

    static StateListDrawable secondaryBtnBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(ACCENT, 10, ACCENT_RING, 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(ACCENT, 10, ACCENT_RING, 2f, c));
        s.addState(new int[]{android.R.attr.state_selected}, stroke(PANEL2, 10, ACCENT_SOFT, 1.2f, c));
        s.addState(new int[]{}, stroke(PANEL2, 10, BORDER, 1f, c));
        return s;
    }

    static ColorStateList secondaryBtnText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{ACCENT_DARK, ACCENT_DARK, TEXT});
    }

    /** "显示 1 个不可用" text toggle on the section header. */
    static StateListDrawable toggleBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(ACCENT, 8, ACCENT_RING, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(ACCENT, 8, ACCENT_RING, 1.6f, c));
        s.addState(new int[]{}, stroke(0x00000000, 8, 0x00000000, 1f, c));
        return s;
    }

    static ColorStateList toggleText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{ACCENT_DARK, ACCENT_DARK, ACCENT});
    }

    static StateListDrawable sourceRowBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(PANEL2, 14, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(PANEL2, 14, ACCENT, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected}, stroke(PANEL2, 14, ACCENT_SOFT, 1.4f, c));
        s.addState(new int[]{}, stroke(PANEL, 14, BORDER, 1f, c));
        return s;
    }

    static StateListDrawable kbdBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{}, stroke(KEY_BG, 4, KEY_BORDER, 1f, c));
        return s;
    }

    // ------------------------------------------------------------------ cards

    /** Focus ring / soft border drawn as the card's foreground over poster art. */
    static StateListDrawable cardForeground(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, stroke(0x00000000, 14, ACCENT, 4f, c));
        s.addState(new int[]{android.R.attr.state_pressed}, stroke(0x00000000, 14, ACCENT, 4f, c));
        s.addState(new int[]{}, stroke(0x00000000, 14, BORDER_SOFT, 1f, c));
        return s;
    }

    // ------------------------------------------------------------------ badges

    static void styleBadge(TextView badge, int style, String text) {
        if (badge == null) return;
        if (text == null || text.isEmpty()) {
            badge.setVisibility(View.GONE);
            return;
        }
        badge.setVisibility(View.VISIBLE);
        badge.setText(text);
        Context c = badge.getContext();
        if (style == STATUS_OK) {
            badge.setBackground(stroke(OK_BG, 6, OK_STROKE, 1f, c));
            badge.setTextColor(OK);
        } else if (style == STATUS_WARN) {
            badge.setBackground(stroke(WARN_BG, 6, WARN_STROKE, 1f, c));
            badge.setTextColor(WARN);
        } else if (style == STATUS_BAD) {
            badge.setBackground(dashStroke(BAD_BG, 6, BAD_STROKE, 1f, 2.5f, 2f, c));
            badge.setTextColor(BAD);
        } else {
            badge.setBackground(stroke(AppTheme.c(0x2E8A97AB), 6, AppTheme.c(0x598A97AB), 1f, c));
            badge.setTextColor(UNKNOWN);
        }
    }

    // ------------------------------------------------------------------ focus animation

    /** HTML cards/tabs/buttons grow slightly and lift on focus. */
    static void attachFocusScale(final View v, final float scale, final float liftDp) {
        attachFocusScale(v, scale, liftDp, null);
    }

    static void attachFocusScale(final View v, final float scale, final float liftDp, final Runnable onFocused) {
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                float z = hasFocus ? Ui.dpf(view.getContext(), liftDp) : 0f;
                view.animate().scaleX(hasFocus ? scale : 1f).scaleY(hasFocus ? scale : 1f)
                        .translationZ(z).setDuration(hasFocus ? 180 : 120).start();
                if (hasFocus && onFocused != null) onFocused.run();
            }
        });
    }

    // ------------------------------------------------------------------ text helpers

    /** 云视TV wordmark: 云 white, 视TV one accent colour (matches the logo icon). */
    static CharSequence logo(Context c) {
        SpannableStringBuilder sb = new SpannableStringBuilder("云视TV");
        sb.setSpan(new ForegroundColorSpan(TEXT), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(ACCENT), 1, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    /** "线路体检：12 可用 / 2 降级 / 1 失效 (/ 3 未检测)" with HTML status colours. */
    static CharSequence healthSummary(int ok, int warn, int bad, int unknown) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("线路体检：");
        appendCount(sb, ok, " 可用", OK);
        sb.append(" / ");
        appendCount(sb, warn, " 降级", WARN);
        sb.append(" / ");
        appendCount(sb, bad, " 失效", BAD);
        if (unknown > 0) {
            sb.append(" / ");
            appendCount(sb, unknown, " 未检测", UNKNOWN);
        }
        return sb;
    }

    private static void appendCount(SpannableStringBuilder sb, int n, String label, int color) {
        String num = String.valueOf(n);
        sb.append(num);
        int s = sb.length() - num.length();
        sb.setSpan(new ForegroundColorSpan(color), s, s + num.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(label);
    }
}
