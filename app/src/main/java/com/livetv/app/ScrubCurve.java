package com.livetv.app;

import java.util.Locale;

/**
 * 电视遥控器长按 ← / → 快退 / 快进的速度曲线。
 *
 * <p>每次长按从按下时刻重新计时，速度随按住时间<strong>线性增长</strong>：
 * v(t) = BASE_SPEED + ACCEL_PER_SEC * t（t 为按住秒数，达到 MAX_SPEED 后封顶）。
 * 累计移动时长按 ∫v(t)dt = BASE_SPEED*t + 0.5*ACCEL_PER_SEC*t² 直接计算，
 * 因此每 40ms 刷新一次即可得到平滑、线性的加速过程，不会像固定步进那样跳变。</p>
 */
final class ScrubCurve {
    private ScrubCurve() {}

    /** 按下后多久算长按（毫秒）。 */
    static final long START_DELAY_MS = 380L;
    /** 长按期间刷新目标位置 / 进度的间隔。 */
    static final long TICK_MS = 40L;

    /** 刚开始长按时的倍速。 */
    static final double BASE_SPEED = 4.0;
    /** 每按住 1 秒，速度线性增加的倍速（长按递增更快：按住 1 秒约 28x，3 秒约 76x）。 */
    static final double ACCEL_PER_SEC = 24.0;
    /** 速度上限（约按住 24.8 秒达到）。 */
    static final double MAX_SPEED = 600.0;

    private static double capSeconds() {
        return (MAX_SPEED - BASE_SPEED) / ACCEL_PER_SEC;
    }

    /** 按住 heldMs 毫秒后，相对按下时的起点应移动的媒体时长（毫秒，>= 0）。 */
    static double distanceMs(long heldMs) {
        if (heldMs <= 0L) return 0.0;
        double t = heldMs / 1000.0;
        double tMax = capSeconds();
        if (t <= tMax) {
            return (BASE_SPEED * t + 0.5 * ACCEL_PER_SEC * t * t) * 1000.0;
        }
        double capped = (BASE_SPEED * tMax + 0.5 * ACCEL_PER_SEC * tMax * tMax) * 1000.0;
        return capped + MAX_SPEED * (t - tMax) * 1000.0;
    }

    /** 按住 heldMs 毫秒时的瞬时快进倍速。 */
    static double speedAt(long heldMs) {
        if (heldMs <= 0L) return BASE_SPEED;
        return Math.min(MAX_SPEED, BASE_SPEED + ACCEL_PER_SEC * (heldMs / 1000.0));
    }

    /** 形如 "12x" / "38.5x" 的倍速标签，用于快进 / 快退浮层。 */
    static String speedLabel(long heldMs) {
        double s = speedAt(heldMs);
        if (s >= 100.0 || Math.abs(s - Math.rint(s)) < 0.05) {
            return Math.round(s) + "x";
        }
        return String.format(Locale.ROOT, "%.1fx", s);
    }
}
