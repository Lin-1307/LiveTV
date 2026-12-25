package com.livetv.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Locale;

/**
 * 手机全屏播放触摸手势（仅 compact 生效，电视端不拦截，仍走原有遥控器手势）：
 * - 横屏：左半屏上下滑动 = 亮度；右半屏上下滑动 = 音量；水平滑动 = 影视快进 / 快退（松开后跳转），
 *   直播播放器不拦截，仍由原逻辑左右滑动换台；
 * - 任一方向（影视竖屏 / 横屏均可）：按住屏幕不动约 0.4 秒 = 3x 倍速播放，松开立即恢复设置倍速；
 *   按住后若明显移动则取消加速并恢复，不误触发其他手势；
 * 长按 3x 加速全程静默生效，不弹出任何提示 / 浮层 / 对话框（仅倍速标签随之变化）；
 * 亮度 / 音量 / 快进快退结束时在屏幕中央短暂显示跟随播放器主题的 HUD。
 */
public class PhoneGestureHelper {
    private static final String TAG = "LiveTV";
    private static final int MODE_NONE = 0;
    private static final int MODE_GIVEUP = 1;
    private static final int MODE_BRIGHT = 2;
    private static final int MODE_VOLUME = 3;
    private static final int MODE_SEEK = 4;
    private static final int MODE_TURBO = 5;

    /** 水平滑动整屏宽度对应的快进 / 快退时长。 */
    private static final float SEEK_MAX_MS_PER_SCREEN = 90000f;
    private static final float BRIGHT_MIN = 0.02f;
    /** 长按触发 3x 的倍速。 */
    private static final float TURBO_SPEED = 3.0f;

    public interface Callbacks {
        /** 当前是否允许触摸手势（如选集面板打开时禁用）。 */
        boolean gesturesEnabled();

        /** 当前是否允许水平滑动快进 / 快退（直播返回 false）。 */
        boolean allowSeek();

        long currentPositionMs();

        long durationMs();

        /** 松手后提交快进 / 快退（目标位置，相对起点的毫秒差）。 */
        void onSeekCommit(long targetMs, int deltaMs);

        /** 当前是否允许按住 3x（正在播放且未暂停 / 未出错）。 */
        boolean canTurbo();

        /** 长按不动触发：切到 3.0x 播放；返回是否成功。 */
        boolean enterTurbo();

        /** 松开 / 取消 / 移动：恢复用户设置的倍速。 */
        void exitTurbo();
    }

    private final Activity act;
    private final View root;
    private final boolean seekMode;
    private final Callbacks cb;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private final int holdTimeout;
    private final float holdCancelSlop;

    private int mode = MODE_NONE;
    private boolean claimed = false;
    private boolean holdPending = false;
    private boolean turboActive = false;
    private float downX, downY;
    private int deltaMs = 0;
    private long startPos = 0L, duration = 0L, targetMs = 0L;
    private float startBrightness = 0.5f;
    private int startVolume = 0, maxVolume = 1;

    private PlayerPalette palette;
    private LinearLayout hud;
    private TextView hudTitle, hudValue;
    private ProgressBar hudBar;

    private final Runnable hudHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (hud != null) hud.setVisibility(View.GONE);
        }
    };

    private final Runnable holdRunnable = new Runnable() {
        @Override
        public void run() {
            if (!holdPending || mode != MODE_NONE || !Ui.isCompact(act)) return;
            holdPending = false;
            if (cb == null || !cb.gesturesEnabled() || !cb.canTurbo()) return;
            if (cb.enterTurbo()) {
                turboActive = true;
                mode = MODE_TURBO;
                claimed = true;
                // 长按 3x 静默生效：不弹 HUD / 提示 / 对话框
                Log.w(TAG, "phone gesture hold 3x start");
            }
        }
    };

    public PhoneGestureHelper(Activity act, View root, boolean seekMode, Callbacks cb) {
        this.act = act;
        this.root = root;
        this.seekMode = seekMode;
        this.cb = cb;
        this.touchSlop = Math.max(1, ViewConfiguration.get(act).getScaledTouchSlop());
        this.holdTimeout = Math.max(320, ViewConfiguration.getLongPressTimeout());
        this.holdCancelSlop = touchSlop * 1.6f;
    }

    /** 仅手机模式（smallestScreenWidthDp < 600）且横屏时启用亮度 / 音量 / 进度手势。 */
    public boolean isActive() {
        return Ui.isCompact(act)
                && act.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /** 隐藏 HUD 并取消进行中的长按 / 3x 加速（退出播放器等场景可调用）。 */
    public void dismiss() {
        cancelHoldPending();
        mode = MODE_NONE;
        claimed = false;
        if (turboActive) {
            endTurbo();
            Log.w(TAG, "phone gesture hold 3x cancel (dismiss)");
        }
        handler.removeCallbacks(hudHideRunnable);
        if (hud != null) hud.setVisibility(View.GONE);
    }

    /**
     * 取消待触发的长按与正在进行的 3x 加速（切集 / 暂停 / 出错时调用），恢复调用方设置的倍速。
     * 与 {@link #dismiss()} 不同，不重置其他滑动状态。
     */
    public void cancelTurbo() {
        cancelHoldPending();
        if (mode == MODE_TURBO) {
            // 仍在本次触摸中：吞掉剩余事件，避免松手时误触发点按或切集
            mode = MODE_GIVEUP;
        }
        if (turboActive) {
            endTurbo();
            Log.w(TAG, "phone gesture hold 3x cancel");
        }
        handler.removeCallbacks(hudHideRunnable);
        if (hud != null && mode == MODE_NONE) hud.setVisibility(View.GONE);
    }

    /**
     * 在 root 的 OnTouchListener 中优先调用：返回 true 表示本次事件由此手势处理，
     * 调用方不应再把它交给原来的 GestureDetector（避免同时触发点按 / 切换选集）。
     */
    public boolean onTouchEvent(MotionEvent ev) {
        // 电视端（非 compact）不拦截任何触摸逻辑
        if (!Ui.isCompact(act)) return false;
        final boolean land = isActive();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                cancelHoldPending();
                if (turboActive) endTurbo();
                mode = MODE_NONE;
                claimed = false;
                deltaMs = 0;
                targetMs = 0L;
                downX = ev.getX();
                downY = ev.getY();
                if (cb != null && !cb.gesturesEnabled()) return false;
                if (cb != null && cb.canTurbo()) {
                    holdPending = true;
                    handler.postDelayed(holdRunnable, holdTimeout);
                }
                return false;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                cancelHoldPending();
                if (mode == MODE_TURBO || turboActive) {
                    // 长按加速中落下第二根手指：取消加速并恢复设置倍速
                    endTurbo();
                    mode = MODE_GIVEUP;
                    claimed = true;
                    Log.w(TAG, "phone gesture hold 3x cancel (multi-touch)");
                    return true;
                }
                if (mode == MODE_NONE && !claimed) {
                    if (!land) return false;
                    mode = MODE_GIVEUP;
                    return false;
                }
                // 多指触摸：放弃本次手势，不提交快进 / 快退；后续事件也不再交给原 GestureDetector
                handler.removeCallbacks(hudHideRunnable);
                if (hud != null) hud.setVisibility(View.GONE);
                mode = MODE_GIVEUP;
                return claimed;
            }

            case MotionEvent.ACTION_MOVE: {
                if (mode == MODE_GIVEUP) return claimed;
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (mode == MODE_TURBO) {
                    float dist = Math.max(Math.abs(dx), Math.abs(dy));
                    if (dist > holdCancelSlop) {
                        // 按住后明显移动：视为不再“按住不动”，取消加速并恢复设置倍速
                        endTurbo();
                        mode = MODE_GIVEUP;
                        Log.w(TAG, "phone gesture hold 3x cancel (moved " + Math.round(dist) + "px)");
                    }
                    return true;
                }
                if (mode == MODE_NONE) {
                    float ax = Math.abs(dx), ay = Math.abs(dy);
                    float max = Math.max(ax, ay);
                    if (holdPending && max >= touchSlop) cancelHoldPending();
                    if (max < touchSlop) return false;
                    if (!land) return false;
                    if (ax > ay * 1.2f) {
                        if (seekMode && cb != null && cb.allowSeek()) {
                            duration = cb.durationMs();
                            if (duration > 0) {
                                startPos = Math.max(0L, Math.min(duration, cb.currentPositionMs()));
                                mode = MODE_SEEK;
                                claimed = true;
                            } else {
                                mode = MODE_GIVEUP;
                                return false;
                            }
                        } else {
                            mode = MODE_GIVEUP;
                            return false;
                        }
                    } else if (ay > ax * 1.2f) {
                        if (downX < screenWidth() * 0.5f) {
                            mode = MODE_BRIGHT;
                            startBrightness = currentBrightness();
                        } else {
                            mode = MODE_VOLUME;
                            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
                            maxVolume = Math.max(1, am == null ? 1 : am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                            startVolume = am == null ? 0 : am.getStreamVolume(AudioManager.STREAM_MUSIC);
                        }
                        claimed = true;
                    } else {
                        return false; // 斜向：等方向更明确再决定
                    }
                }
                if (!claimed) return false;
                float scale = Math.max(1f, screenHeight() * 0.8f);
                if (mode == MODE_BRIGHT) {
                    float v = clamp(startBrightness - dy / scale, BRIGHT_MIN, 1f);
                    applyBrightness(v);
                    int pct = Math.round(v * 100f);
                    showHud("亮度", pct + "%", pct * 10);
                } else if (mode == MODE_VOLUME) {
                    int idx = clampInt(Math.round(startVolume - dy / scale * maxVolume), 0, maxVolume);
                    applyVolume(idx);
                    int pct = Math.round(idx * 100f / maxVolume);
                    showHud("音量", pct + "%", pct * 10);
                } else if (mode == MODE_SEEK) {
                    deltaMs = Math.round(dx / Math.max(1, screenWidth()) * SEEK_MAX_MS_PER_SCREEN);
                    targetMs = Math.max(0L, Math.min(duration, startPos + deltaMs));
                    int absSec = Math.max(1, Math.round(Math.abs(deltaMs) / 1000f));
                    String title = (deltaMs >= 0 ? "快进 +" : "快退 -") + absSec + " 秒";
                    int prog = (int) Math.max(0L, Math.min(1000L, targetMs * 1000L / duration));
                    showHud(title, fmtTime(targetMs) + " / " + fmtTime(duration), prog);
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                cancelHoldPending();
                if (mode == MODE_TURBO) {
                    mode = MODE_NONE;
                    claimed = false;
                    endTurbo();
                    Log.w(TAG, "phone gesture hold 3x end");
                    return true;
                }
                boolean wasClaimed = claimed;
                int m = mode;
                mode = MODE_NONE;
                claimed = false;
                if (turboActive) endTurbo();
                if (!wasClaimed) return false;
                if (m == MODE_SEEK) {
                    boolean moved = Math.abs(deltaMs) >= 1000;
                    if (moved && cb != null) {
                        cb.onSeekCommit(targetMs, deltaMs);
                        Log.w(TAG, "phone gesture seek target=" + targetMs + " delta=" + deltaMs);
                    }
                } else if (m == MODE_BRIGHT) {
                    Log.w(TAG, "phone gesture brightness=" + Math.round(currentBrightness() * 100f) + "%");
                } else if (m == MODE_VOLUME) {
                    AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
                    Log.w(TAG, "phone gesture volume=" + (am == null ? -1 : am.getStreamVolume(AudioManager.STREAM_MUSIC)) + "/" + maxVolume);
                }
                hideHudSoon();
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                cancelHoldPending();
                if (mode == MODE_TURBO) {
                    mode = MODE_NONE;
                    claimed = false;
                    endTurbo();
                    Log.w(TAG, "phone gesture hold 3x cancel");
                    return true;
                }
                boolean wasClaimed = claimed;
                mode = MODE_NONE;
                claimed = false;
                if (turboActive) endTurbo();
                handler.removeCallbacks(hudHideRunnable);
                if (hud != null) hud.setVisibility(View.GONE);
                return wasClaimed;
            }
        }
        return false;
    }

    private void cancelHoldPending() {
        holdPending = false;
        handler.removeCallbacks(holdRunnable);
    }

    private void endTurbo() {
        if (!turboActive) return;
        turboActive = false;
        if (cb != null) cb.exitTurbo();
    }

    // ---------------------------------------------------------------- brightness / volume

    private float currentBrightness() {
        try {
            WindowManager.LayoutParams lp = act.getWindow().getAttributes();
            if (lp.screenBrightness >= 0f) return clamp(lp.screenBrightness, BRIGHT_MIN, 1f);
            int sb = Settings.System.getInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
            return clamp(sb / 255f, BRIGHT_MIN, 1f);
        } catch (Throwable t) {
            return 0.5f;
        }
    }

    private void applyBrightness(float v) {
        try {
            WindowManager.LayoutParams lp = act.getWindow().getAttributes();
            lp.screenBrightness = clamp(v, BRIGHT_MIN, 1f);
            act.getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }

    private void applyVolume(int idx) {
        try {
            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0);
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- HUD (theme-aware)

    private int screenWidth() {
        int w = root.getWidth();
        return w > 0 ? w : act.getResources().getDisplayMetrics().widthPixels;
    }

    private int screenHeight() {
        int h = root.getHeight();
        return h > 0 ? h : act.getResources().getDisplayMetrics().heightPixels;
    }

    /** 主题切换（跟随系统 / 深色 / 浅色）时就地刷新 HUD 配色。 */
    public void refreshTheme() {
        palette = PlayerPalette.resolve(act);
        if (hud == null) return;
        hud.setBackground(palette.hudBg(act));
        if (hudTitle != null) hudTitle.setTextColor(palette.hudTitle);
        if (hudValue != null) hudValue.setTextColor(palette.hudValue);
        if (hudBar != null) {
            hudBar.setProgressTintList(ColorStateList.valueOf(palette.accent));
            hudBar.setProgressBackgroundTintList(ColorStateList.valueOf(palette.hudTrack));
        }
    }

    private void showHud(String title, String value, int progress) {
        if (!(root instanceof ViewGroup)) return;
        ensureHud();
        if (hud == null) return;
        handler.removeCallbacks(hudHideRunnable);
        hudTitle.setText(title);
        hudValue.setText(value);
        hudBar.setProgress(Math.max(0, Math.min(1000, progress)));
        hud.setVisibility(View.VISIBLE);
    }

    private void hideHudSoon() {
        handler.removeCallbacks(hudHideRunnable);
        handler.postDelayed(hudHideRunnable, 950L);
    }

    private void ensureHud() {
        if (hud != null) return;
        Context c = act;
        hud = new LinearLayout(c);
        hud.setOrientation(LinearLayout.VERTICAL);
        hud.setGravity(Gravity.CENTER);
        hud.setMinimumWidth(Ui.dp(c, 156));
        hud.setPadding(Ui.dp(c, 20), Ui.dp(c, 13), Ui.dp(c, 20), Ui.dp(c, 14));
        hud.setElevation(Ui.dp(c, 8));
        hud.setClickable(false);
        hud.setFocusable(false);
        hud.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        hudTitle = Ui.tv(c, "", 12.5f, 0xFF8A97AB, 500);
        hudTitle.setGravity(Gravity.CENTER);
        hudTitle.setIncludeFontPadding(false);
        hud.addView(hudTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        hudValue = Ui.tv(c, "", 22f, 0xFFE8EDF5, 700);
        hudValue.setGravity(Gravity.CENTER);
        hudValue.setIncludeFontPadding(false);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = Ui.dp(c, 5);
        hud.addView(hudValue, vlp);

        hudBar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        hudBar.setMax(1000);
        hudBar.setProgress(0);
        hudBar.setPadding(0, 0, 0, 0);
        hudBar.setFocusable(false);
        hudBar.setClickable(false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(c, 140), Ui.dp(c, 4));
        blp.topMargin = Ui.dp(c, 9);
        hud.addView(hudBar, blp);

        hud.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        ((ViewGroup) root).addView(hud, lp);
        refreshTheme();
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static String fmtTime(long ms) {
        long total = Math.max(0L, ms) / 1000L;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.ROOT, "%02d:%02d", m, s);
    }
}
