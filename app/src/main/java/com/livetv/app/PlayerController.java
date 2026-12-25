package com.livetv.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.PlayerView;

import java.io.IOException;

/**
 * Owns one ExoPlayer attached to a PlayerView, with automatic backup-line failover,
 * loading/playing/error state reporting, a connect watchdog and preference-driven
 * aspect / decode / buffer configuration.
 *
 * On this Amlogic box the hardware H.264 decoder stalls (no first frame, no error) on some
 * streams (e.g. the High-profile lines of the Tencent CDRM CDN). When a line has buffered
 * data but still no picture after a few seconds, the watchdog transparently rebuilds the
 * player with software-first decoders and retries the same line before moving on.
 */
@UnstableApi
public class PlayerController {
    public enum State { IDLE, LOADING, PLAYING, ERROR }

    public interface Listener {
        /** Called on the main thread whenever loading / playing / error state changes. */
        void onPlayerState(State state, Channel channel, int lineIndex, int lineCount, String detail);
    }

    private static final String TAG = "LiveTV";
    /** A line that has not started rendering within this window is treated as failed. */
    private static final long LINE_TIMEOUT_MS = 10_000L;
    private static final long WATCHDOG_STEP_MS = 2_000L;
    /** Data buffered but still no decoded picture after this long → retry with software decoders. */
    private static final long SOFTWARE_RETRY_AFTER_MS = 4_000L;

    private final Context appCtx;
    private final PlayerView playerView;
    private final Listener listener;
    private final PlaybackPrefs prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Player.Listener playerListener;
    private final AnalyticsListener analyticsListener;

    private ExoPlayer player;
    private SpeedMeter speedMeter;
    private Channel channel;
    private int lineIndex = 0;
    private State state = State.IDLE;
    private String detail = "";
    private boolean released = false;
    private int attemptToken = 0;
    private boolean firstFrameSeen = false;
    private boolean pausedByUser = false;
    private Runnable watchdog;
    /** True when the current player instance prefers software decoders (preference or fallback). */
    private boolean softwareForced = false;
    /** True when the current line was already retried once with software decoders. */
    private boolean softwareTriedThisLine = false;
    /** Live player speed (normal 1.0x; 3.0x while the phone hold-to-accelerate gesture is active). */
    private float playbackSpeed = 1.0f;

    public PlayerController(Context c, PlayerView view, Listener listener) {
        this.appCtx = c.getApplicationContext();
        this.playerView = view;
        this.listener = listener;
        this.prefs = new PlaybackPrefs(c);
        this.playerView.setUseController(false);
        this.playerView.setShutterBackgroundColor(0xFF000000);
        this.playerView.setResizeMode(prefs.resizeMode());
        this.playerListener = new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (released) return;
                Log.w(TAG, "playbackState=" + playbackState + " playWhenReady=" + (player != null && player.getPlayWhenReady())
                        + " isPlaying=" + (player != null && player.isPlaying()));
                if (playbackState == Player.STATE_BUFFERING) {
                    if (!pausedByUser && state != State.LOADING) {
                        notifyState(State.LOADING, "缓冲中…");
                    }
                } else if (playbackState == Player.STATE_READY) {
                    if (!pausedByUser && state != State.PLAYING) {
                        notifyState(State.PLAYING, "");
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    handleFailure("直播流已结束");
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (released) return;
                Log.w(TAG, "isPlaying=" + isPlaying + " state=" + state + " line=" + (lineIndex + 1));
                if (isPlaying && !pausedByUser && state != State.PLAYING) {
                    notifyState(State.PLAYING, "");
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (released) return;
                String msg = error.getErrorCodeName();
                if (error.getCause() != null && error.getCause().getMessage() != null) {
                    msg = msg + " · " + shorten(error.getCause().getMessage());
                }
                Log.w(TAG, "onPlayerError " + error.getErrorCodeName() + " : " + error.getMessage(), error);
                handleFailure(msg);
            }
        };
        this.analyticsListener = new AnalyticsListener() {
            @Override
            public void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
                firstFrameSeen = true;
                Log.w(TAG, "first frame rendered (" + (softwareForced ? "software" : "hardware") + "), since start "
                        + (System.currentTimeMillis() - eventTime.realtimeMs) + "ms");
            }

            @Override
            public void onVideoDecoderInitialized(EventTime eventTime, String decoderName, long initializationDurationMs) {
                Log.w(TAG, "decoder=" + decoderName + " init=" + initializationDurationMs + "ms");
            }

            @Override
            public void onVideoInputFormatChanged(EventTime eventTime, Format format, @Nullable DecoderReuseEvaluation decoderReuseEvaluation) {
                Log.w(TAG, "video format " + format.width + "x" + format.height + " " + format.sampleMimeType
                        + " " + format.codecs + " " + format.bitrate);
            }

            @Override
            public void onLoadError(EventTime eventTime, LoadEventInfo loadEventInfo, MediaLoadData mediaLoadData, IOException error, boolean wasCanceled) {
                Log.w(TAG, "load error " + loadEventInfo.uri + " : " + error + " canceled=" + wasCanceled);
            }

            @Override
            public void onLoadCompleted(EventTime eventTime, LoadEventInfo loadEventInfo, MediaLoadData mediaLoadData) {
                Log.w(TAG, "load ok " + loadEventInfo.uri + " " + loadEventInfo.loadDurationMs + "ms bytes=" + loadEventInfo.bytesLoaded);
            }
        };
        rebuildPlayer(false);
    }

    /** (Re)creates the ExoPlayer instance, optionally forcing software-first decoders. */
    private void rebuildPlayer(boolean forceSoftware) {
        cancelWatchdog();
        if (player != null) {
            try {
                player.removeListener(playerListener);
                player.removeAnalyticsListener(analyticsListener);
                playerView.setPlayer(null);
                player.release();
            } catch (Throwable t) {
                Log.w(TAG, "old player release error", t);
            }
            player = null;
        }
        softwareForced = prefs.isSoftwareDecoder() || forceSoftware;
        speedMeter = new SpeedMeter(appCtx);
        player = PlayerFactory.create(appCtx, prefs, forceSoftware, speedMeter);
        playerView.setResizeMode(prefs.resizeMode());
        player.addListener(playerListener);
        player.addAnalyticsListener(analyticsListener);
        playerView.setPlayer(player);
        if (Math.abs(playbackSpeed - 1.0f) > 0.001f) {
            try {
                player.setPlaybackSpeed(playbackSpeed);
            } catch (Throwable t) {
                Log.w(TAG, "apply playbackSpeed after rebuild failed", t);
            }
        }
        Log.w(TAG, "player rebuilt (software=" + softwareForced + ", speed=" + playbackSpeed + ")");
    }

    private static String shorten(String s) {
        if (s == null) return "";
        s = s.trim();
        return s.length() > 46 ? s.substring(0, 46) + "…" : s;
    }

    public void play(Channel ch) {
        if (released || player == null) return;
        if (ch != channel && softwareForced && !prefs.isSoftwareDecoder()) {
            // The previous channel needed the software fallback; start the new one on hardware again.
            rebuildPlayer(false);
            state = State.IDLE;
        }
        channel = ch;
        pausedByUser = false;
        lineIndex = 0;
        softwareTriedThisLine = false;
        if (ch == null || ch.urls.isEmpty()) {
            notifyState(State.ERROR, "没有可用的直播线路");
            return;
        }
        startCurrentLine(null);
    }

    private void startCurrentLine(String customDetail) {
        if (released || player == null || channel == null) return;
        pausedByUser = false;
        cancelWatchdog();
        if (lineIndex < 0) lineIndex = 0;
        if (lineIndex >= channel.urls.size()) lineIndex = channel.urls.size() - 1;
        final int token = ++attemptToken;
        String url = channel.urls.get(lineIndex);
        firstFrameSeen = false;
        Log.w(TAG, "--- start " + channel.name + " (" + channel.id + ") line " + (lineIndex + 1) + "/"
                + channel.urls.size() + (softwareForced ? " [software]" : " [hardware]") + " : " + url);
        String loadingText = customDetail != null ? customDetail
                : "正在连接线路 " + (lineIndex + 1) + "/" + channel.urls.size() + "…";
        notifyState(State.LOADING, loadingText);
        try {
            HlsMediaSource.Factory hls = new HlsMediaSource.Factory(PlayerFactory.httpFactory())
                    .setAllowChunklessPreparation(true);
            MediaSource source = hls.createMediaSource(MediaItem.fromUri(url));
            player.setMediaSource(source, true);
            player.prepare();
            player.setPlayWhenReady(true);
        } catch (Throwable t) {
            Log.e(TAG, "startCurrentLine failed", t);
            handleFailure(t.getClass().getSimpleName());
            return;
        }
        scheduleWatchdog(token);
    }

    private void cancelWatchdog() {
        if (watchdog != null) {
            handler.removeCallbacks(watchdog);
            watchdog = null;
        }
    }

    /** Polls the player while a line is starting; a line that never starts fails over automatically. */
    private void scheduleWatchdog(final int token) {
        watchdog = new Runnable() {
            int ticks = 0;

            @Override
            public void run() {
                watchdog = null;
                if (released || token != attemptToken || channel == null || player == null) return;
                ticks++;
                long now = System.currentTimeMillis();
                Log.w(TAG, "watchdog tick=" + ticks + " ch=" + channel.id + " line=" + (lineIndex + 1)
                        + " state=" + state + " exo=" + player.getPlaybackState()
                        + " pwr=" + player.getPlayWhenReady() + " playing=" + player.isPlaying()
                        + " suppress=" + player.getPlaybackSuppressionReason()
                        + " dur=" + player.getDuration() + " pos=" + player.getCurrentPosition()
                        + " buf=" + player.getBufferedPosition()
                        + " firstFrame=" + firstFrameSeen + " sw=" + softwareForced + " t=" + now);
                if (state == State.PLAYING && firstFrameSeen) return;
                long elapsed = (long) ticks * WATCHDOG_STEP_MS;
                boolean dataBuffered = player.getPlaybackState() == Player.STATE_BUFFERING
                        && player.getBufferedPosition() > 0;
                if (!softwareForced && !softwareTriedThisLine && dataBuffered
                        && elapsed >= SOFTWARE_RETRY_AFTER_MS) {
                    Log.w(TAG, "buffered data but no picture after " + elapsed
                            + "ms with hardware decoder → retry line with software decoder");
                    softwareTriedThisLine = true;
                    rebuildPlayer(true);
                    startCurrentLine("硬件解码无画面，正在切换软解重试…");
                    return;
                }
                if (elapsed >= LINE_TIMEOUT_MS) {
                    Log.w(TAG, "line timeout after " + elapsed + "ms → failover");
                    handleFailure("连接超时");
                    return;
                }
                handler.postDelayed(this, WATCHDOG_STEP_MS);
            }
        };
        handler.postDelayed(watchdog, WATCHDOG_STEP_MS);
    }

    private void handleFailure(String why) {
        if (released) return;
        pausedByUser = false;
        cancelWatchdog();
        if (channel != null && prefs.isAutoFailover() && lineIndex + 1 < channel.urls.size()) {
            lineIndex++;
            softwareTriedThisLine = false;
            notifyState(State.LOADING, "线路 " + lineIndex + " 不可用，正在切换备用线路 "
                    + (lineIndex + 1) + "/" + channel.urls.size() + "…");
            startCurrentLine(null);
            return;
        }
        String msg = "线路不可用";
        if (why != null && !why.isEmpty()) msg = why;
        notifyState(State.ERROR, msg);
    }

    /** Stored playback speed applied to current and future player instances for live 3x hold. */
    public void setPlaybackSpeed(float speed) {
        float v = Math.max(0.25f, Math.min(4.0f, speed));
        playbackSpeed = v;
        if (released || player == null) return;
        try {
            player.setPlaybackSpeed(v);
        } catch (Throwable t) {
            Log.w(TAG, "setPlaybackSpeed failed: " + v, t);
        }
    }

    /** Retry the current channel, starting again from the first validated line. */
    public void retry() {
        if (released || player == null || channel == null) return;
        lineIndex = 0;
        softwareTriedThisLine = false;
        startCurrentLine(null);
    }

    public void setAspectMode(int resizeMode) {
        playerView.setResizeMode(resizeMode);
    }

    public void pause() {
        pausedByUser = true;
        if (player != null) player.setPlayWhenReady(false);
    }

    public void resume() {
        pausedByUser = false;
        if (player != null) {
            player.setPlayWhenReady(true);
            if (player.getPlaybackState() == Player.STATE_READY && state != State.PLAYING) {
                notifyState(State.PLAYING, "");
            }
        }
    }

    public boolean isPausedByUser() {
        return pausedByUser;
    }

    public State getState() {
        return state;
    }

    public Channel getChannel() {
        return channel;
    }

    public int getLineIndex() {
        return lineIndex;
    }

    public int getLineCount() {
        return channel == null ? 0 : channel.urls.size();
    }

    public String getDetail() {
        return detail;
    }

    public ExoPlayer getPlayer() {
        return player;
    }

    /** Current download speed label for the loading overlay, e.g. "1.2 MB/s". */
    public String speedText() {
        return speedMeter == null ? "0 KB/s" : speedMeter.speedText();
    }

    private void notifyState(State newState, String why) {
        state = newState;
        detail = why == null ? "" : why;
        if (listener != null) listener.onPlayerState(state, channel, lineIndex, getLineCount(), detail);
    }

    public void release() {
        if (released) return;
        released = true;
        pausedByUser = false;
        attemptToken++;
        cancelWatchdog();
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            try {
                player.removeListener(playerListener);
                player.removeAnalyticsListener(analyticsListener);
                playerView.setPlayer(null);
                player.release();
            } catch (Throwable t) {
                Log.w(TAG, "release error", t);
            }
            player = null;
        }
        speedMeter = null;
    }
}
