package com.livetv.app;

import android.content.Context;

import java.util.HashMap;
import java.util.Map;

/**
 * 全局应用主题（首页 / 影视 / 直播 / 设置 / 搜索弹窗 / 所有对话框 + 全屏播放器）。
 *
 * 主题来源与播放器一致：{@link PlaybackPrefs#getThemeMode()}（跟随系统 / 深色 / 浅色 / 2027新年）。
 * 界面全部以代码构建且原本写死为深色：{@link #apply(Context)} 在 Activity onCreate（构建任何视图之前）
 * 把当前主题落到 {@link Ui} / {@link VodTheme} 的色板；各界面里用 {@link #c(int)} 包裹的深色字面量
 * 在浅色模式下按 {@link #LIGHT_MAP} 换成浅色对应值，在 2027 新年主题下按 {@link #NEWYEAR_MAP}
 * 换成国风「朱砂鎏金 · 青绿山水」的墨青 / 鎏金 / 朱砂对应值，深色模式下原样返回。
 */
final class AppTheme {
    static final int KIND_DARK = PlayerPalette.KIND_DARK;
    static final int KIND_LIGHT = PlayerPalette.KIND_LIGHT;
    static final int KIND_NEW_YEAR = PlayerPalette.KIND_NEW_YEAR;

    private static int kind = KIND_DARK;
    private static final Map<Integer, Integer> LIGHT_MAP = new HashMap<>();
    private static final Map<Integer, Integer> NEWYEAR_MAP = new HashMap<>();

    private AppTheme() {}

    private static void map(int dark, int lightColor) {
        LIGHT_MAP.put(dark, lightColor);
    }

    /** 2027 新年主题（国风：墨青底 + 鎏金强调 + 朱砂选中）下的对应色。 */
    private static void ny(int dark, int festiveColor) {
        NEWYEAR_MAP.put(dark, festiveColor);
    }

    static {
        // ---- 背景 / 面板 / 卡片
        map(0xFF0B0E14, 0xFFE9EEF5); // Vod BG / window
        ny(0xFF0B0E14, 0xFF0C1517);
        map(0xFF0F0F14, 0xFFF1F5F9); // Ui BG
        ny(0xFF0F0F14, 0xFF0C1517);
        map(0xFF0B0B0E, 0xFFE9EEF5); // Ui BG_DEEP
        ny(0xFF0B0B0E, 0xFF070D0F);
        map(0xFF0B0D12, 0xFFE9EEF5); // Ui NAV_BG
        ny(0xFF0B0D12, 0xFF0A1214);
        map(0xFF181B22, 0xFFFFFFFF); // Ui CARD
        ny(0xFF181B22, 0xFF112024);
        map(0xFF202530, 0xFFEAF2FF); // Ui CARD_HOVER
        ny(0xFF202530, 0xFF1C3236);
        map(0xFF12151C, 0xFFFFFFFF); // Ui PANEL / detail card / settings card
        ny(0xFF12151C, 0xFF112024);
        map(0xFF141A24, 0xFFFFFFFF); // Vod PANEL
        ny(0xFF141A24, 0xFF112024);
        map(0xFF1B2330, 0xFFE8EEF7); // Vod PANEL2
        ny(0xFF1B2330, 0xFF1A2F33);
        map(0xFF0C0D10, 0xFFDDE4EE); // live video placeholder
        ny(0xFF0C0D10, 0xFF071012);
        map(0xFF172231, 0xFFFFFFFF); // search card top
        ny(0xFF172231, 0xFF1B3438);
        map(0xFF11161F, 0xFFF1F5F9); // search card bottom
        ny(0xFF11161F, 0xFF0D1A1D);
        map(0xFF10151F, 0xFFFFFFFF); // search input
        ny(0xFF10151F, 0xFF0E1B1E);
        map(0xFF1B202A, 0xFFFFFFFF); // episode chip
        ny(0xFF1B202A, 0xFF172B2E);
        map(0xFF1A2230, 0xFFE8EEF7); // poster box placeholder
        ny(0xFF1A2230, 0xFF1A2F33);
        map(0xFF101722, 0xFFCBD5E1); // poster gradient dark stop
        ny(0xFF101722, 0xFF112024);
        map(0xFF1D2A3D, 0xFFE2E8F0); // poster gradient light stop
        ny(0xFF1D2A3D, 0xFF2A4D4A);

        // ---- 中性胶囊 / 图标底 / 选中态
        map(0xFF1E2530, 0xFFE2E8F0); // Ui PILL_BG / info time / setting value
        ny(0xFF1E2530, 0xFF1B3034);
        map(0xFF1E293B, 0xFFE2E8F0); // Ui ICON_BG / icon tiles
        ny(0xFF1E293B, 0xFF1C3438);
        map(0xFF1E2A3A, 0xFFDCEAFF); // Ui ACTIVE / tag bg
        ny(0xFF1E2A3A, 0xFF5A1D18);
        map(0xFF2F4B6E, 0xFF8FC0FF); // Ui ACTIVE_STROKE
        ny(0xFF2F4B6E, 0xFFD9A84E);
        map(0x332F4B6E, 0x331E293B); // search card stroke
        ny(0x332F4B6E, 0x55D9A84E);
        map(0xFF222C3A, 0xFFE2E8F0); // key bg
        ny(0xFF222C3A, 0xFF1A2F33);
        map(0xFF344155, 0xFFCBD5E1); // key border
        ny(0xFF344155, 0xFF8A6A32);
        map(0xFF16233A, 0xFFD6E4F7); // Vod GLOW
        ny(0xFF16233A, 0xFF1B4B4A);

        // ---- 文本
        map(0xFFEEF3F9, 0xFF0F172A);
        ny(0xFFEEF3F9, 0xFFFFF4E2);
        map(0xFFE3EAF2, 0xFF172033);
        ny(0xFFE3EAF2, 0xFFFCE9C8);
        map(0xFFE8EDF5, 0xFF0F172A);
        ny(0xFFE8EDF5, 0xFFFFF4E2);
        map(0xFFEAEEF2, 0xFF0F172A);
        ny(0xFFEAEEF2, 0xFFFFF2DD);
        map(0xFFD6E0EB, 0xFF1E293B);
        ny(0xFFD6E0EB, 0xFFEAD9BD);
        map(0xFFD0DAE8, 0xFF1E293B);
        ny(0xFFD0DAE8, 0xFFE6D3B4);
        map(0xFFCBD5E1, 0xFF1E293B);
        ny(0xFFCBD5E1, 0xFFDFCBA9);
        map(0xFFC4D2E2, 0xFF334155);
        ny(0xFFC4D2E2, 0xFFD6C2A2);
        map(0xFFC9D4E3, 0xFF334155);
        ny(0xFFC9D4E3, 0xFFD2BE9E);
        map(0xFFB9C8DA, 0xFF334155);
        ny(0xFFB9C8DA, 0xFFCBB796);
        map(0xFFB4C2D4, 0xFF334155);
        ny(0xFFB4C2D4, 0xFFC7B392);
        map(0xFFCFE3FF, 0xFF1D4ED8);
        ny(0xFFCFE3FF, 0xFFFFD98A);
        map(0xFF9AA9BC, 0xFF56657A);
        ny(0xFF9AA9BC, 0xFFBFAC8C);
        map(0xFF9AA6B2, 0xFF475569);
        ny(0xFF9AA6B2, 0xFFBBA888);
        map(0xFF92A5BC, 0xFF475569);
        ny(0xFF92A5BC, 0xFFB7A484);
        map(0xFF8B9EB5, 0xFF56657A);
        ny(0xFF8B9EB5, 0xFFBFAC8C);
        map(0xFF8A9BB0, 0xFF56657A);
        ny(0xFF8A9BB0, 0xFFBBA888);
        map(0xFF8A97AB, 0xFF56657A);
        ny(0xFF8A97AB, 0xFFBFAC8C);
        map(0xFF7F92AA, 0xFF56657A);
        ny(0xFF7F92AA, 0xFFB09D7D);
        map(0xFF657B93, 0xFF64748B);
        ny(0xFF657B93, 0xFF94805F);
        map(0xFFB0C1D6, 0xFF475569);
        ny(0xFFB0C1D6, 0xFFD8C4A4);
        map(0xFFB0C8E0, 0xFF475569);
        ny(0xFFB0C8E0, 0xFFDCC8A8);
        map(0xFFB3C7E5, 0xFF1677FF);
        ny(0xFFB3C7E5, 0xFFFFD166);
        map(0xFF9BB9DF, 0xFF1D4ED8);
        ny(0xFF9BB9DF, 0xFFFFD98A);
        map(0xFF8BB0E0, 0xFF1D4ED8);
        ny(0xFF8BB0E0, 0xFFFFD98A);
        map(0xFF8BB0E5, 0xFF1D4ED8);
        ny(0xFF8BB0E5, 0xFFFFD98A);

        // ---- 强调色 / 状态色（2027 新年：金色强调，状态色保持绿 / 琥珀 / 红语义不变）
        map(0xFF3B82F6, 0xFF1677FF); // Ui ACCENT
        ny(0xFF3B82F6, 0xFFE8B54F);
        map(0xFF3EA6FF, 0xFF1677FF); // Vod ACCENT
        ny(0xFF3EA6FF, 0xFFE8B54F);
        map(0xFF6DC2FF, 0xFF3B82F6); // ACCENT_BRIGHT
        ny(0xFF6DC2FF, 0xFFFFD98A);
        map(0xFFB9E0FF, 0xFF9CC9FF); // ACCENT_RING
        ny(0xFFB9E0FF, 0xFFFFE9B0);
        map(0xFF04121F, 0xFFFFFFFF); // ACCENT_DARK (text on accent fill)
        ny(0xFF04121F, 0xFF17272A);
        map(0xFF5AB7FF, 0xFF1677FF); // primary button focus fill
        ny(0xFF5AB7FF, 0xFFF0C36A);
        map(0xFFD3EBFF, 0xFF9CC9FF); // primary button focus stroke
        ny(0xFFD3EBFF, 0xFFFFF4D0);
        map(0xFF3DDC97, 0xFF16A36A); // OK
        map(0xFFFFB020, 0xFFD97706); // WARN
        map(0xFFFF5C5C, 0xFFDC2626); // BAD
        map(0x2E3DDC97, 0x2616A36A);
        map(0x593DDC97, 0x5916A36A);
        map(0x2EFFB020, 0x26D97706);
        map(0x59FFB020, 0x59D97706);
        map(0x26FF5C5C, 0x26DC2626);
        map(0x8CFF5C5C, 0x8CDC2626);
        map(0x2E8A97AB, 0x2656657A);
        ny(0x2E8A97AB, 0x2EBFAC8C);
        map(0x598A97AB, 0x5956657A);
        ny(0x598A97AB, 0x59BFAC8C);
        map(0x663EA6FF, 0x401677FF); // ACCENT_SOFT
        ny(0x663EA6FF, 0x66E8B54F);

        // ---- 边框 / 分隔 / 半透明叠层
        map(0x14FFFFFF, 0x1F0F172A); // BORDER
        ny(0x14FFFFFF, 0x33E8B54F);
        map(0x0DFFFFFF, 0x140F172A); // BORDER_SOFT
        ny(0x0DFFFFFF, 0x1FE8B54F);
        map(0x0FFFFFFF, 0x1A0F172A); // DIVIDER
        ny(0x0FFFFFFF, 0x24E8B54F);
        map(0x12FFFFFF, 0x1A0F172A);
        ny(0x12FFFFFF, 0x1FE8B54F);
        map(0x26FFFFFF, 0x1F0F172A);
        ny(0x26FFFFFF, 0x33E8B54F);
        map(0x33FFFFFF, 0x330F172A);
        ny(0x33FFFFFF, 0x40E8B54F);
        map(0x2EFFFFFF, 0x331677FF); // poster letter
        ny(0x2EFFFFFF, 0x40FFD166);
        map(0x8CBFD6F2, 0x8C1677FF); // detail poster letter
        ny(0x8CBFD6F2, 0x99FFD166);
        map(0x553BA6FF, 0x401677FF); // live logo shadow
        ny(0x553BA6FF, 0x66E8B54F);
        map(0x80000000, 0xB3FFFFFF); // placeholder title pill
        ny(0x80000000, 0x990C1517);
        map(0xB3000000, 0xCCFFFFFF); // status bar top gradient
        ny(0xB3000000, 0xB3070D0F);
        map(0x22000000, 0x33FFFFFF);
        ny(0x22000000, 0x33070D0F);
        map(0xFF3A6EA5, 0xFF60A5FA); // status avatar gradient
        ny(0xFF3A6EA5, 0xFFE0A93B);
        map(0xFF1E3B5C, 0xFF2563EB);
        ny(0xFF1E3B5C, 0xFF9C5A1C);
    }

    /** 当前配置下应为浅色主题（读取设置 + 系统深色模式）。 */
    static boolean isLight(Context c) {
        return resolveKind(c) == KIND_LIGHT;
    }

    /** 当前配置下应使用哪套主题（深色 / 浅色 / 2027新年）。 */
    static int resolveKind(Context c) {
        return PlayerPalette.resolve(c).kind;
    }

    /** 最近一次 apply() 生效是否浅色主题（2027 新年主题为暗色风格，返回 false）。 */
    static boolean light() {
        return kind == KIND_LIGHT;
    }

    /** 最近一次 apply() 生效是否为 2027 新年主题。 */
    static boolean festive() {
        return kind == KIND_NEW_YEAR;
    }

    /** 最近一次 apply() 生效的主题类型（{@link #KIND_DARK} / {@link #KIND_LIGHT} / {@link #KIND_NEW_YEAR}）。 */
    static int kind() {
        return kind;
    }

    /** 深色字面量 → 当前主题下的颜色（深色原样返回，浅色 / 2027 新年查表）。 */
    static int c(int dark) {
        if (kind == KIND_LIGHT) {
            Integer v = LIGHT_MAP.get(dark);
            return v == null ? dark : v;
        }
        if (kind == KIND_NEW_YEAR) {
            Integer v = NEWYEAR_MAP.get(dark);
            return v == null ? dark : v;
        }
        return dark;
    }

    /** 原先写死为纯白的主文字色（标题 / 输入文字）：浅色下换成深墨色，2027 新年换成暖白。 */
    static int ink() {
        if (kind == KIND_LIGHT) return 0xFF0F172A;
        if (kind == KIND_NEW_YEAR) return 0xFFFFF4E2;
        return 0xFFFFFFFF;
    }

    /** 在构建任何界面之前调用：把主题落到 Ui / VodTheme 色板。 */
    static void apply(Context c) {
        kind = resolveKind(c);
        Ui.applyTheme(kind);
        VodTheme.applyTheme(kind);
    }
}
