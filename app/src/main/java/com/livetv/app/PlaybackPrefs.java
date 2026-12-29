package com.livetv.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Persistent playback preferences shown in 设置. */
public class PlaybackPrefs {
    private static final String FILE = "livetv_settings";
    private static final String K_ASPECT = "aspect";
    private static final String K_DECODER = "decoder";
    private static final String K_BUFFER = "buffer";
    private static final String K_FAILOVER = "failover";
    private static final String K_LAST_CHANNEL = "last_channel";
    private static final String K_LAST_TAB = "last_tab";
    private static final String K_SPEED = "play_speed";
    private static final String K_THEME = "player_theme";
    /** 已记住"硬解会蓝屏 / 不出画面、必须软解"的直播线路（channelId|urlHash）。 */
    private static final String K_SOFT_LINES = "soft_lines";
    /** 离线下载目录：0 手机 / 内部存储公共 Download 目录（默认）/ 2 自定义目录（含 U盘 / 存储卡等外接存储）。 */
    private static final String K_DOWNLOAD_DIR_MODE = "download_dir_mode";
    /** 自定义下载目录的绝对路径（选择 U盘 / 存储卡时保存为 <U盘根目录>/云视TV）。 */
    private static final String K_DOWNLOAD_DIR_CUSTOM = "download_dir_custom";
    /** 电视端「直播模式」：开机自动进入直播界面，打开应用也默认进入「直播」（默认关闭）。 */
    private static final String K_LIVE_MODE = "live_mode";

    public static final int DOWNLOAD_DIR_PUBLIC = 0;
    /** 旧版本（v1.0.30 及更早）的「应用专属目录」取值，已移除该选项；读到 1 时按默认 Download 目录处理。 */
    private static final int LEGACY_DOWNLOAD_DIR_APP = 1;
    public static final int DOWNLOAD_DIR_CUSTOM = 2;

    /** 应用主题：跟随系统 / 深色（默认，保持原有观感）/ 浅色 / 2027新年主题（红金节庆）。 */
    public static final int THEME_SYSTEM = 0;
    public static final int THEME_DARK = 1;
    public static final int THEME_LIGHT = 2;
    public static final int THEME_NEW_YEAR = 3;
    public static final String[] THEME_LABELS = {"跟随系统", "深色", "浅色", "2027新年"};

    /** 影视播放倍速档位（默认 1.0x 原速）。 */
    public static final float[] SPEED_VALUES = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f};
    public static final String[] SPEED_LABELS = {"0.5x · 慢放", "0.75x", "1.0x · 原速", "1.25x", "1.5x", "2.0x", "3.0x"};

    public static final String[] ASPECT_LABELS = {"自适应 (16:9)", "铺满屏幕", "裁切铺满"};
    public static final String[] DECODER_LABELS = {"自动 · 硬解优先", "兼容 · 软解优先"};
    public static final String[] BUFFER_LABELS = {"快速起播", "标准", "流畅优先"};

    private final SharedPreferences sp;

    public PlaybackPrefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public int getAspect() {
        return clamp(sp.getInt(K_ASPECT, 0), 0, 2);
    }

    public void setAspect(int v) {
        sp.edit().putInt(K_ASPECT, clamp(v, 0, 2)).apply();
    }

    public int getDecoder() {
        return clamp(sp.getInt(K_DECODER, 0), 0, 1);
    }

    public void setDecoder(int v) {
        sp.edit().putInt(K_DECODER, clamp(v, 0, 1)).apply();
    }

    public int getBuffer() {
        return clamp(sp.getInt(K_BUFFER, 1), 0, 2);
    }

    public void setBuffer(int v) {
        sp.edit().putInt(K_BUFFER, clamp(v, 0, 2)).apply();
    }

    public boolean isAutoFailover() {
        return sp.getBoolean(K_FAILOVER, true);
    }

    public void setAutoFailover(boolean v) {
        sp.edit().putBoolean(K_FAILOVER, v).apply();
    }

    public String getLastChannelId() {
        return sp.getString(K_LAST_CHANNEL, null);
    }

    public void setLastChannelId(String id) {
        if (id != null) sp.edit().putString(K_LAST_CHANNEL, id).apply();
    }

    /** Home modes: 0 = 直播 menu, 1 = 推荐 (default after a fresh install). */
    public int getLastTab() {
        return sp.getInt(K_LAST_TAB, 1) == 0 ? 0 : 1;
    }

    public void setLastTab(int tab) {
        sp.edit().putInt(K_LAST_TAB, tab == 0 ? 0 : 1).apply();
    }

    /** 影视播放倍速（只接受 SPEED_VALUES 中的档位，默认 1.0x）。 */
    public float getSpeed() {
        float v = sp.getFloat(K_SPEED, 1.0f);
        for (float s : SPEED_VALUES) {
            if (Math.abs(s - v) < 0.001f) return s;
        }
        return 1.0f;
    }

    public void setSpeed(float v) {
        float pick = 1.0f;
        for (float s : SPEED_VALUES) {
            if (Math.abs(s - v) < 0.001f) {
                pick = s;
                break;
            }
        }
        sp.edit().putFloat(K_SPEED, pick).apply();
    }

    /** 应用主题：0 跟随系统 / 1 深色 / 2 浅色 / 3 2027新年主题（默认）。 */
    public int getThemeMode() {
        return clamp(sp.getInt(K_THEME, THEME_NEW_YEAR), THEME_SYSTEM, THEME_NEW_YEAR);
    }

    public void setThemeMode(int v) {
        sp.edit().putInt(K_THEME, clamp(v, THEME_SYSTEM, THEME_NEW_YEAR)).apply();
    }

    /** Resize mode for androidx.media3.ui.AspectRatioFrameLayout. */
    public int resizeMode() {
        switch (getAspect()) {
            case 1:
                return androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL;
            case 2:
                return androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            default:
                return androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT;
        }
    }

    public boolean isSoftwareDecoder() {
        return getDecoder() == 1;
    }

    /** minBufferMs, maxBufferMs, bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs */
    public int[] bufferProfile() {
        switch (getBuffer()) {
            case 0:
                // 快速起播：缓冲到 0.5s 立即起播，同时保留 2.5s 最低缓冲 / 20s 最大预读，避免刚起播就卡顿
                return new int[]{2500, 20000, 500, 1000};
            case 2:
                // 流畅优先：更深的预读缓冲（15s~90s），弱网 / 高峰时段更耐卡顿
                return new int[]{15000, 90000, 1200, 2500};
            default:
                // 标准（默认）：0.8s 即起播，最长预读 50s，兼顾起播速度与抗卡顿
                return new int[]{8000, 50000, 800, 1500};
        }
    }

    /** 该直播线路之前用硬解出现过蓝屏 / 无画面，已记住下次直接用软解起播。 */
    public boolean isSoftPreferred(String key) {
        if (key == null || key.isEmpty()) return false;
        Set<String> set = sp.getStringSet(K_SOFT_LINES, null);
        return set != null && set.contains(key);
    }

    /** 记住一条必须软解的直播线路（最多保留 32 条，自动淘汰最旧的）。 */
    public void markSoftPreferred(String key) {
        if (key == null || key.isEmpty()) return;
        Set<String> old = sp.getStringSet(K_SOFT_LINES, null);
        java.util.List<String> items = new java.util.ArrayList<>();
        if (old != null) items.addAll(old);
        if (items.contains(key)) return;
        items.add(key);
        while (items.size() > 32) items.remove(0);
        sp.edit().putStringSet(K_SOFT_LINES, new HashSet<>(items)).apply();
    }

    public void clearSoftPreferred() {
        sp.edit().remove(K_SOFT_LINES).apply();
    }

    public int getDownloadDirMode() {
        // 只保留 手机 Download（0）与 自定义目录 / U盘（2）；旧的 1（应用专属目录）按默认目录处理
        int v = sp.getInt(K_DOWNLOAD_DIR_MODE, DOWNLOAD_DIR_PUBLIC);
        return v == DOWNLOAD_DIR_CUSTOM ? DOWNLOAD_DIR_CUSTOM : DOWNLOAD_DIR_PUBLIC;
    }

    public void setDownloadDirMode(int v) {
        sp.edit().putInt(K_DOWNLOAD_DIR_MODE, v == DOWNLOAD_DIR_CUSTOM ? DOWNLOAD_DIR_CUSTOM : DOWNLOAD_DIR_PUBLIC).apply();
    }

    public String getCustomDownloadDir() {
        return sp.getString(K_DOWNLOAD_DIR_CUSTOM, "");
    }

    public void setCustomDownloadDir(String path) {
        sp.edit().putString(K_DOWNLOAD_DIR_CUSTOM, path == null ? "" : path.trim()).apply();
    }

    /** 电视端「直播模式」：开机自启并直接进入电视直播界面（仅电视端设置页可见，默认关闭）。 */
    public boolean getLiveMode() {
        return sp.getBoolean(K_LIVE_MODE, false);
    }

    public void setLiveMode(boolean v) {
        sp.edit().putBoolean(K_LIVE_MODE, v).apply();
    }

    public void resetDefaults() {
        sp.edit()
                .remove(K_ASPECT)
                .remove(K_DECODER)
                .remove(K_BUFFER)
                .remove(K_FAILOVER)
                .remove(K_SPEED)
                .remove(K_THEME)
                .remove(K_SOFT_LINES)
                .remove(K_DOWNLOAD_DIR_MODE)
                .remove(K_DOWNLOAD_DIR_CUSTOM)
                .remove(K_LIVE_MODE)
                .apply();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
