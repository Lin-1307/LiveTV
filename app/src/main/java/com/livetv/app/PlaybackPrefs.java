package com.livetv.app;

import android.content.Context;
import android.content.SharedPreferences;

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
                return new int[]{4000, 16000, 900, 1500};
            case 2:
                return new int[]{15000, 60000, 3000, 5000};
            default:
                return new int[]{8000, 35000, 1500, 2500};
        }
    }

    public void resetDefaults() {
        sp.edit()
                .remove(K_ASPECT)
                .remove(K_DECODER)
                .remove(K_BUFFER)
                .remove(K_FAILOVER)
                .remove(K_SPEED)
                .remove(K_THEME)
                .apply();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
