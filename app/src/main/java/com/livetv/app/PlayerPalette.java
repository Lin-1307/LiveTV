package com.livetv.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * 播放器配色：直播 / 影视全屏播放器的控制条、选集面板、加载 / 错误遮罩、手势 HUD，
 * 以及播放器内弹出的 AppDialog（倍速 / 清晰度 / 主题等选择框）。
 *
 * 四种模式：「跟随系统」读取系统深色模式；「深色」保持原有深蓝玻璃风格；「浅色」使用白底深字配色；
 * 「2027新年」使用国风「朱砂鎏金 · 青绿山水」配色：墨青底 + 鎏金强调 + 朱砂选中（固定深色风格，不随系统切换）。
 * 该主题通过 {@link AppTheme} 全局生效：首页 / 影视 / 直播 / 设置 / 搜索弹窗 / 所有对话框与播放器共用同一套
 * 主题选择；本类负责全屏播放器控制条、选集面板、加载 / 错误遮罩、手势 HUD 及 AppDialog 的配色。
 */
final class PlayerPalette {
    static final int KIND_DARK = 0;
    static final int KIND_LIGHT = 1;
    static final int KIND_NEW_YEAR = 2;

    private static PlayerPalette DARK;
    private static PlayerPalette LIGHT;
    private static PlayerPalette NEW_YEAR;

    final int kind;
    final boolean light;

    // ---- shared basics
    final int backdrop;
    final int text, soft, muted, hint, faint;
    final int accent, accentText, accentDark, accentRing, accentSoft;

    // ---- control bars
    final int barTopStart, barTopEnd, barBottomStart, barBottomEnd;
    final int pillBg, pillStroke, pillText;
    final int touchBg, touchStroke, touchText, touchPressedText;

    // ---- progress / loading / error
    final int progressTint, progressBg, progressBuffer;
    final int loadingOverlay, errorOverlay, overlayTitle, overlayDetail, overlayHint;

    // ---- episode sheet / popups / HUD
    final int panelScrim, panelCard, panelStroke;
    final int panelCountBg, panelCountText;
    final int chipBg, chipStroke, chipText, chipSelectedBg, chipSelectedStroke, chipSelectedText;
    final int popupBg, popupStroke, popupIconBg, popupIconText, popupSub;
    final int hudBg, hudStroke, hudTitle, hudValue, hudTrack;

    // ---- dialogs (AppDialog)
    final int dialogTop, dialogBottom, dialogStroke;
    final int dialogRowBg, dialogRowStroke, dialogRowSelBg, dialogRowSelStroke;
    final int dialogInputBg, dialogInputStroke;
    final int dialogButtonBg, dialogButtonStroke;
    final int dialogPrimaryFocus, dialogPrimaryFocusStroke;

    private PlayerPalette(int kind) {
        this.kind = kind;
        this.light = kind == KIND_LIGHT;
        if (light) {
            // 播放界面背景固定纯黑（不随浅色主题变亮），加载 / 错误提示同样显示在黑底上
            backdrop = 0xFF000000;
            text = 0xFF0F172A;
            soft = 0xFF334155;
            muted = 0xFF56657A;
            hint = 0xFF475569;
            faint = 0xFF94A3B8;
            accent = 0xFF1677FF;
            accentText = 0xFF1D4ED8;
            accentDark = 0xFFFFFFFF;
            accentRing = 0xFF9CC9FF;
            accentSoft = 0x401677FF;

            barTopStart = 0xF2FFFFFF;
            barTopEnd = 0x00FFFFFF;
            barBottomStart = 0x00FFFFFF;
            barBottomEnd = 0xF2FFFFFF;
            pillBg = 0xF2FFFFFF;
            pillStroke = 0x331E293B;
            pillText = 0xFF1D4ED8;
            touchBg = 0xF2FFFFFF;
            touchStroke = 0x331E293B;
            touchText = 0xFF0F172A;
            touchPressedText = 0xFFFFFFFF;

            progressTint = 0xFF1677FF;
            progressBg = 0x331E293B;
            progressBuffer = 0x661677FF;
            loadingOverlay = 0x99000000;
            errorOverlay = 0xCC000000;
            overlayTitle = 0xFFFFFFFF;
            overlayDetail = 0xFFD6E0EB;
            overlayHint = 0xFF9CC9FF;

            panelScrim = 0x66101A2B;
            panelCard = 0xFFF8FAFC;
            panelStroke = 0x331E293B;
            panelCountBg = 0xFFE2E8F0;
            panelCountText = 0xFF334155;
            chipBg = 0xFFFFFFFF;
            chipStroke = 0x331E293B;
            chipText = 0xFF334155;
            chipSelectedBg = 0xFFDCEAFF;
            chipSelectedStroke = 0x661677FF;
            chipSelectedText = 0xFF0B4FC4;
            popupBg = 0xF7FFFFFF;
            popupStroke = 0x331E293B;
            popupIconBg = 0xFFE2E8F0;
            popupIconText = 0xFF1D4ED8;
            popupSub = 0xFF475569;
            hudBg = 0xF2FFFFFF;
            hudStroke = 0x661677FF;
            hudTitle = 0xFF5B6B80;
            hudValue = 0xFF0F172A;
            hudTrack = 0x331677FF;

            dialogTop = 0xFFFFFFFF;
            dialogBottom = 0xFFF1F5F9;
            dialogStroke = 0x331E293B;
            dialogRowBg = 0xFFFFFFFF;
            dialogRowStroke = 0x1F0F172A;
            dialogRowSelBg = 0xFFE3EEFF;
            dialogRowSelStroke = 0x661677FF;
            dialogInputBg = 0xFFFFFFFF;
            dialogInputStroke = 0x330F172A;
            dialogButtonBg = 0xFFF1F5F9;
            dialogButtonStroke = 0x331E293B;
            dialogPrimaryFocus = 0xFF0B63CE;
            dialogPrimaryFocusStroke = 0xFF9CC9FF;
        } else if (kind == KIND_NEW_YEAR) {
            // ---- 2027 新年主题（国风「朱砂鎏金 · 青绿山水」）：墨青底 + 鎏金强调 + 朱砂选中，暗色风格
            // 播放界面背景固定纯黑
            backdrop = 0xFF000000;
            text = 0xFFFFF4E2;
            soft = 0xFFEAD9BD;
            muted = 0xFFC0AE90;
            hint = 0xFFC0AE90;
            faint = 0xFF94805F;
            accent = 0xFFE8B54F;
            accentText = 0xFFFFD98A;
            accentDark = 0xFF17272A;
            accentRing = 0xFFFFE9B0;
            accentSoft = 0x66E8B54F;

            barTopStart = 0xD90C1517;
            barTopEnd = 0x000C1517;
            barBottomStart = 0x000C1517;
            barBottomEnd = 0xE6070D0F;
            pillBg = 0xFF1B3034;
            pillStroke = 0x33E8B54F;
            pillText = 0xFFFFD98A;
            touchBg = 0x4D17272A;
            touchStroke = 0x59E8B54F;
            touchText = 0xFFFFF4E2;
            touchPressedText = 0xFF17272A;

            progressTint = 0xFFE8B54F;
            progressBg = 0x40E8B54F;
            progressBuffer = 0x99E8B54F;
            loadingOverlay = 0x99000000;
            errorOverlay = 0xCC000000;
            overlayTitle = 0xFFFFF4E2;
            overlayDetail = 0xFFEAD9BD;
            overlayHint = 0xFFFFD98A;

            panelScrim = 0x99000000;
            panelCard = 0xFF112024;
            panelStroke = 0x40E8B54F;
            panelCountBg = 0xFF1B3034;
            panelCountText = 0xFFFFD98A;
            chipBg = 0xFF172B2E;
            chipStroke = 0x26E8B54F;
            chipText = 0xFFD6C2A2;
            chipSelectedBg = 0xFF5A1D18;
            chipSelectedStroke = 0xFFE8B54F;
            chipSelectedText = 0xFFFFD98A;
            popupBg = 0xF2112024;
            popupStroke = 0x40E8B54F;
            popupIconBg = 0xFF1C3438;
            popupIconText = 0xFFFFD98A;
            popupSub = 0xFFFFD98A;
            hudBg = 0xF2112024;
            hudStroke = 0x66E8B54F;
            hudTitle = 0xFFC0AE90;
            hudValue = 0xFFFFF4E2;
            hudTrack = 0x40E8B54F;

            dialogTop = 0xFF1B3438;
            dialogBottom = 0xFF0D1A1D;
            dialogStroke = 0x59E8B54F;
            dialogRowBg = 0xFF142629;
            dialogRowStroke = 0x1FE8B54F;
            dialogRowSelBg = 0xFF5A1D18;
            dialogRowSelStroke = 0x80E8B54F;
            dialogInputBg = 0xFF0E1B1E;
            dialogInputStroke = 0x40E8B54F;
            dialogButtonBg = 0xFF1B3034;
            dialogButtonStroke = 0x1FE8B54F;
            dialogPrimaryFocus = 0xFFF0C36A;
            dialogPrimaryFocusStroke = 0xFFFFF4D0;
        } else {
            backdrop = 0xFF000000;
            text = 0xFFFFFFFF;
            soft = 0xFFD6E0EB;
            muted = 0xFF9FB2C8;
            hint = 0xFF9FB2C8;
            faint = 0xFF657B93;
            accent = 0xFF3EA6FF;
            accentText = 0xFF9CC4FF;
            accentDark = 0xFF04121F;
            accentRing = 0xFFB9E0FF;
            accentSoft = 0x663EA6FF;

            barTopStart = 0xD9000000;
            barTopEnd = 0x00000000;
            barBottomStart = 0x00000000;
            barBottomEnd = 0xE6000000;
            pillBg = 0xFF1E2A3A;
            pillStroke = 0x00000000;
            pillText = 0xFF9CC4FF;
            touchBg = 0x331E293B;
            touchStroke = 0x40FFFFFF;
            touchText = 0xFFFFFFFF;
            touchPressedText = 0xFF04121F;

            progressTint = 0xFF3EA6FF;
            progressBg = 0x45FFFFFF;
            progressBuffer = 0x993EA6FF;
            loadingOverlay = 0x66000000;
            errorOverlay = 0x99000000;
            overlayTitle = 0xFFFFFFFF;
            overlayDetail = 0xFFB7C6D8;
            overlayHint = 0xFF8BB0E5;

            panelScrim = 0x99000000;
            panelCard = 0xFF12151C;
            panelStroke = 0x332F4B6E;
            panelCountBg = 0xFF1E2530;
            panelCountText = 0xFF9BB9DF;
            chipBg = 0xFF1B202A;
            chipStroke = 0x14FFFFFF;
            chipText = 0xFFC4D2E2;
            chipSelectedBg = 0xFF2F4B6E;
            chipSelectedStroke = 0xFF2F4B6E;
            chipSelectedText = 0xFF9BB9DF;
            popupBg = 0xF212151C;
            popupStroke = 0x332F4B6E;
            popupIconBg = 0xFF1E293B;
            popupIconText = 0xFF9BB9DF;
            popupSub = 0xFF8BB0E5;
            hudBg = 0xF2141A24;
            hudStroke = 0x403EA6FF;
            hudTitle = 0xFF8A97AB;
            hudValue = 0xFFE8EDF5;
            hudTrack = 0x33FFFFFF;

            dialogTop = 0xFF172231;
            dialogBottom = 0xFF11161F;
            dialogStroke = 0x332F4B6E;
            dialogRowBg = 0xFF171E29;
            dialogRowStroke = 0x14FFFFFF;
            dialogRowSelBg = 0xFF16283F;
            dialogRowSelStroke = 0x663EA6FF;
            dialogInputBg = 0xFF10151F;
            dialogInputStroke = 0x33FFFFFF;
            dialogButtonBg = 0xFF1B2330;
            dialogButtonStroke = 0x14FFFFFF;
            dialogPrimaryFocus = 0xFF5AB7FF;
            dialogPrimaryFocusStroke = 0xFFD3EBFF;
        }
    }

    static PlayerPalette resolve(Context c) {
        int mode = new PlaybackPrefs(c).getThemeMode();
        if (mode == PlaybackPrefs.THEME_LIGHT) return light();
        if (mode == PlaybackPrefs.THEME_NEW_YEAR) return newYear();
        if (mode == PlaybackPrefs.THEME_DARK) return dark();
        int ui = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return ui == Configuration.UI_MODE_NIGHT_YES ? dark() : light();
    }

    /** 所有界面（首页 / 设置 / 播放器）弹出的 AppDialog 统一跟随应用主题。 */
    static PlayerPalette forDialog(Context c) {
        return resolve(c);
    }

    private static synchronized PlayerPalette dark() {
        if (DARK == null) DARK = new PlayerPalette(KIND_DARK);
        return DARK;
    }

    private static synchronized PlayerPalette light() {
        if (LIGHT == null) LIGHT = new PlayerPalette(KIND_LIGHT);
        return LIGHT;
    }

    private static synchronized PlayerPalette newYear() {
        if (NEW_YEAR == null) NEW_YEAR = new PlayerPalette(KIND_NEW_YEAR);
        return NEW_YEAR;
    }

    // ================================================================ player drawables

    GradientDrawable topBarBg() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{barTopStart, barTopEnd});
    }

    GradientDrawable bottomBarBg() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{barBottomStart, barBottomEnd});
    }

    GradientDrawable pillBg(Context c) {
        return Ui.roundStroke(pillBg, 16, pillStroke, 1f, c);
    }

    GradientDrawable hudBg(Context c) {
        return Ui.roundStroke(hudBg, 16, hudStroke, 1.1f, c);
    }

    StateListDrawable touchBtnBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(accent, 22, accentRing, 1.4f, c));
        s.addState(new int[]{},
                Ui.roundStroke(touchBg, 22, touchStroke, 1f, c));
        return s;
    }

    ColorStateList touchBtnText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{touchPressedText, touchText});
    }

    void styleTouchButton(TextView b) {
        if (b == null) return;
        b.setTextColor(touchBtnText());
        b.setBackground(touchBtnBg(b.getContext()));
    }

    /** 电视端底栏可聚焦按钮（倍速 / 清晰度）：聚焦时高亮描边，与选集面板选项同一套配色。 */
    void styleTvBarButton(TextView b) {
        if (b == null) return;
        Context c = b.getContext();
        b.setFocusable(true);
        b.setClickable(true);
        b.setFocusableInTouchMode(false);
        b.setBackground(episodeChipBg(c));
        b.setTextColor(episodeChipText());
    }

    TextView touchButton(Context c, String text) {
        TextView b = new TextView(c);
        b.setText(text);
        Ui.textSize(b, 14f);
        b.setTypeface(Ui.font(c, 600));
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 12), Ui.dp(c, 11));
        b.setFocusable(false);
        b.setClickable(true);
        styleTouchButton(b);
        return b;
    }

    // ================================================================ episode chips

    StateListDrawable episodeChipBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(accent, 12, accentRing, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(accent, 12, accentRing, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_selected},
                Ui.roundStroke(chipSelectedBg, 12, chipSelectedStroke, 1.4f, c));
        s.addState(new int[]{},
                Ui.roundStroke(chipBg, 12, chipStroke, 1f, c));
        return s;
    }

    ColorStateList episodeChipText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{android.R.attr.state_selected},
                        new int[]{}
                },
                new int[]{accentDark, accentDark, chipSelectedText, chipText});
    }

    // ================================================================ dialog drawables

    GradientDrawable dialogCardBg(Context c) {
        return Ui.gradientStroke(new int[]{dialogTop, dialogBottom},
                GradientDrawable.Orientation.TOP_BOTTOM, 22, dialogStroke, 1.2f, c);
    }

    StateListDrawable dialogRowBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(accent, 12, accentRing, 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(accent, 12, accentRing, 2f, c));
        s.addState(new int[]{android.R.attr.state_selected},
                Ui.roundStroke(dialogRowSelBg, 12, dialogRowSelStroke, 1.4f, c));
        s.addState(new int[]{},
                Ui.roundStroke(dialogRowBg, 12, dialogRowStroke, 1f, c));
        return s;
    }

    ColorStateList dialogRowText(boolean selected, boolean mark) {
        int normal = mark ? (selected ? accent : 0x00000000)
                : (selected ? text : soft);
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{accentDark, accentDark, normal});
    }

    StateListDrawable dialogInputBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(dialogInputBg, 12, accent, 1.6f, c));
        s.addState(new int[]{},
                Ui.roundStroke(dialogInputBg, 12, dialogInputStroke, 1f, c));
        return s;
    }

    StateListDrawable dialogCloseBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(accent, 10, accentRing, 1.6f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(accent, 10, accentRing, 1.6f, c));
        s.addState(new int[]{},
                Ui.roundStroke(dialogButtonBg, 10, dialogButtonStroke, 1f, c));
        return s;
    }

    ColorStateList dialogCloseText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{accentDark, accentDark, muted});
    }

    StateListDrawable primaryBtnBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(dialogPrimaryFocus, 10, dialogPrimaryFocusStroke, 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(dialogPrimaryFocus, 10, dialogPrimaryFocusStroke, 2f, c));
        s.addState(new int[]{},
                Ui.roundStroke(accent, 10, 0x00000000, 1f, c));
        return s;
    }

    StateListDrawable secondaryBtnBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                Ui.roundStroke(accent, 10, accentRing, 2f, c));
        s.addState(new int[]{android.R.attr.state_pressed},
                Ui.roundStroke(accent, 10, accentRing, 2f, c));
        s.addState(new int[]{android.R.attr.state_selected},
                Ui.roundStroke(dialogRowSelBg, 10, accentSoft, 1.2f, c));
        s.addState(new int[]{},
                Ui.roundStroke(dialogButtonBg, 10, dialogButtonStroke, 1f, c));
        return s;
    }

    ColorStateList secondaryBtnText() {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{accentDark, accentDark, text});
    }
}
