package com.livetv.app;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;

import java.util.Locale;

/**
 * Wraps ExoPlayer's default bandwidth meter and also tracks the live transfer rate in a
 * short rolling window so the player UI can show "缓冲速度 1.2 MB/s" while connecting / buffering.
 */
@UnstableApi
public final class SpeedMeter implements BandwidthMeter, TransferListener {

    private final DefaultBandwidthMeter delegate;
    private long windowStartMs = 0L;
    private long windowBytes = 0L;
    private long liveBytesPerSec = 0L;
    private long lastBytesMs = 0L;
    private boolean sawBytes = false;

    public SpeedMeter(Context c) {
        delegate = new DefaultBandwidthMeter.Builder(c.getApplicationContext()).build();
    }

    @Override
    public long getBitrateEstimate() {
        return delegate.getBitrateEstimate();
    }

    @Override
    public TransferListener getTransferListener() {
        return this;
    }

    @Override
    public void addEventListener(Handler eventHandler, EventListener eventListener) {
        delegate.addEventListener(eventHandler, eventListener);
    }

    @Override
    public void removeEventListener(EventListener eventListener) {
        delegate.removeEventListener(eventListener);
    }

    @Override
    public void onTransferInitializing(DataSource source, DataSpec dataSpec, boolean isNetwork) {
        delegate.onTransferInitializing(source, dataSpec, isNetwork);
    }

    @Override
    public synchronized void onTransferStart(DataSource source, DataSpec dataSpec, boolean isNetwork) {
        delegate.onTransferStart(source, dataSpec, isNetwork);
    }

    @Override
    public synchronized void onBytesTransferred(DataSource source, DataSpec dataSpec, boolean isNetwork, int bytesTransferred) {
        delegate.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred);
        long now = SystemClock.elapsedRealtime();
        if (windowStartMs == 0L || now - windowStartMs > 1500L) {
            windowStartMs = now;
            windowBytes = 0L;
        }
        windowBytes += Math.max(0, bytesTransferred);
        lastBytesMs = now;
        sawBytes = true;
        long dt = now - windowStartMs;
        if (dt >= 400L && windowBytes > 0L) {
            liveBytesPerSec = windowBytes * 1000L / dt;
            windowStartMs = now;
            windowBytes = 0L;
        }
    }

    @Override
    public synchronized void onTransferEnd(DataSource source, DataSpec dataSpec, boolean isNetwork) {
        delegate.onTransferEnd(source, dataSpec, isNetwork);
    }

    /** Current transfer speed as a short label such as "356 KB/s" or "1.2 MB/s". */
    public synchronized String speedText() {
        long now = SystemClock.elapsedRealtime();
        if (!sawBytes) return "0 KB/s";
        if (now - lastBytesMs > 1500L) return "0 KB/s";
        if (liveBytesPerSec <= 0L && windowBytes > 0L && windowStartMs > 0L) {
            long dt = Math.max(1L, now - windowStartMs);
            return format(windowBytes * 1000L / dt);
        }
        return format(liveBytesPerSec);
    }

    public static String format(long bytesPerSec) {
        if (bytesPerSec <= 0L) return "0 KB/s";
        if (bytesPerSec >= 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
        if (bytesPerSec >= 100L * 1024L) {
            return Math.round(bytesPerSec / 1024.0) + " KB/s";
        }
        return String.format(Locale.ROOT, "%.1f KB/s", bytesPerSec / 1024.0);
    }
}
