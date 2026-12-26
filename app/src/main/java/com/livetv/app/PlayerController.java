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
import androidx.media3.common.Tracks;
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
    private static final long LINE_TIMEOUT_MS = 8_000L;
    private static final long WATCHDOG_STEP_MS = 1_000L;
    /**
     * 已有缓冲数据（或播放器已 READY）但仍没有解出画面超过该时长 → 判定硬件解码器不出图
     * （部分电视盒子会表现为蓝屏 / 无画面），自动换软解重试同一线路。
     */
    private static final long SOFTWARE_RETRY_AFTER_MS = 3_000L;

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
    /** True while the host activity is in the background / screen locked: keep the player, stop output & auto-retry. */
    private boolean suspended = false;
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
                if (released || suspended) return;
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
                if (released || suspended) return;
                Log.w(TAG, "isPlaying=" + isPlaying + " state=" + state + " line=" + (lineIndex + 1));
                if (isPlaying && !pausedByUser && state != State.PLAYING) {
                    notifyState(State.PLAYING, "");
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (released || suspended) return;
                String msg = error.getErrorCodeName();
                if (error.getCause() != null && error.getCause().getMessage() != null) {
                    msg = msg + " · " + shorten(error.getCause().getMessage());
                }
                Log.w(TAG, "onPlayerError " + error.getErrorCodeName() + " : " + error.getMessage(), error);
                handleFailure(msg, isDecoderError(error));
            }
        };
        this.analyticsListener = new AnalyticsListener() {
            @Override
            public void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
                firstFrameSeen = true;
                Log.w(TAG, "first frame rendered (" + (softwareForced ? "software" : "hardware") + "), since start "
                        + (System.currentTimeMillis() - eventTime.realtimeMs) + "ms");
                // 自动切软解后终于出画面：记住这条线路（部分盒子硬解会蓝屏 / 无画面），下次直接软解起播
                if (softwareForced && !prefs.isSoftwareDecoder() && channel != null
                        && lineIndex >= 0 && lineIndex < channel.urls.size()) {
                    String key = softKey(channel, channel.urls.get(lineIndex));
                    if (!prefs.isSoftPreferred(key)) {
                        prefs.markSoftPreferred(key);
                        Log.w(TAG, "remembered software-only line " + key + " (" + channel.name + ")");
                    }
                }
            }

            @Override
            public void onVideoCodecError(EventTime eventTime, Exception codecError) {
                Log.w(TAG, "video codec error: " + codecError + " sw=" + softwareForced
                        + " tried=" + softwareTriedThisLine + " firstFrame=" + firstFrameSeen);
                if (released || suspended) return;
                if (!softwareForced && !softwareTriedThisLine) {
                    // 硬解报错（部分设备表现为蓝屏 / 花屏）：先用软解重试同一线路，而不是直接换线路
                    softwareTriedThisLine = true;
                    rebuildPlayer(true);
                    startCurrentLine("硬解异常，正在切换软解重试…");
                }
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
        channel = ch;
        pausedByUser = false;
        lineIndex = 0;
        softwareTriedThisLine = false;
        if (ch == null || ch.urls.isEmpty()) {
            notifyState(State.ERROR, "没有可用的直播线路");
            return;
        }
        // 上一条线路需要自动软解，或本线路以前硬解蓝屏 / 无画面（已记住）：直接按需重建播放器，避免再蓝一次
        boolean wantSoft = needsSoftware(ch, 0);
        if (!prefs.isSoftwareDecoder() && softwareForced != wantSoft) {
            rebuildPlayer(wantSoft);
            state = State.IDLE;
        }
        startCurrentLine(null);
    }

    private static String softKey(Channel ch, String url) {
        return ch.id + "|" + (url == null ? 0 : url.hashCode());
    }

    private boolean needsSoftware(Channel ch, int line) {
        return ch != null && line >= 0 && line < ch.urls.size()
                && prefs.isSoftPreferred(softKey(ch, ch.urls.get(line)));
    }

    /** 解码相关错误：优先用软解重试同一线路（硬解在部分盒子上表现为蓝屏 / 花屏 / 解码失败）。 */
    private static boolean isDecoderError(PlaybackException e) {
        if (e == null) return false;
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
            case PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED:
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED:
                return true;
            default:
                break;
        }
        Throwable c = e.getCause();
        if (c instanceof android.media.MediaCodec.CodecException) return true;
        String m = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
        return m.contains("decoder") || m.contains("codec") || m.contains("mediacodec");
    }

    private void startCurrentLine(String customDetail) {
        if (released || player == null || channel == null) return;
        pausedByUser = false;
        cancelWatchdog();
        if (lineIndex < 0) lineIndex = 0;
        if (lineIndex >= channel.urls.size()) lineIndex = channel.urls.size() - 1;
        final int token = ++attemptToken;
        String url = channel.urls.get(lineIndex);
        if (!softwareForced && needsSoftware(channel, lineIndex)) {
            // 备用线路以前硬解蓝屏 / 无画面：直接软解起播
            rebuildPlayer(true);
        }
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
            // 后台 / 锁屏期间不自动出声，解锁回来直接恢复
            player.setPlayWhenReady(!suspended);
        } catch (Throwable t) {
            Log.e(TAG, "startCurrentLine failed", t);
            handleFailure(t.getClass().getSimpleName());
            return;
        }
        if (!suspended) scheduleWatchdog(token);
    }

    private void cancelWatchdog() {
        if (watchdog != null) {
            handler.removeCallbacks(watchdog);
            watchdog = null;
        }
    }

    /** Polls the player while a line is starting; a line that never starts fails over automatically. */
    private void scheduleWatchdog(final int token) {
        Runnable runner = new Runnable() {
            int ticks = 0;

            @Override
            public void run() {
                watchdog = null;
                if (released || token != attemptToken || channel == null || player == null || suspended) return;
                ticks++;
                long now = System.currentTimeMillis();
                boolean videoSelected = hasSelectedTrack(player, C.TRACK_TYPE_VIDEO);
                boolean audioSelected = hasSelectedTrack(player, C.TRACK_TYPE_AUDIO);
                int exoState = player.getPlaybackState();
                Log.w(TAG, "watchdog tick=" + ticks + " ch=" + channel.id + " line=" + (lineIndex + 1)
                        + " state=" + state + " exo=" + exoState
                        + " pwr=" + player.getPlayWhenReady() + " playing=" + player.isPlaying()
                        + " suppress=" + player.getPlaybackSuppressionReason()
                        + " dur=" + player.getDuration() + " pos=" + player.getCurrentPosition()
                        + " buf=" + player.getBufferedPosition()
                        + " firstFrame=" + firstFrameSeen + " video=" + videoSelected + " audio=" + audioSelected
                        + " sw=" + softwareForced + " t=" + now);
                if (state == State.PLAYING) {
                    if (firstFrameSeen) return;
                    // 纯音频频道（广播 / 只有声音的线路）：本来就不会有视频帧，播放正常即不再判超时
                    if (!videoSelected && audioSelected) return;
                }
                long elapsed = (long) ticks * WATCHDOG_STEP_MS;
                // 硬件解码器"有数据却不出画面"时播放器可能已 READY（音频照常播放）而不是 BUFFERING，
                // 某些电视盒子这时画面是蓝屏 / 黑屏；两种状态都要能触发软解重试。
                boolean hasData = player.getBufferedPosition() > 0
                        && (exoState == Player.STATE_BUFFERING || exoState == Player.STATE_READY);
                if (!softwareForced && !softwareTriedThisLine && videoSelected && !firstFrameSeen
                        && hasData && elapsed >= SOFTWARE_RETRY_AFTER_MS) {
                    Log.w(TAG, "video track selected but no picture after " + elapsed
                            + "ms with hardware decoder (exo=" + exoState
                            + ", buf=" + player.getBufferedPosition()
                            + ") → retry line with software decoder");
                    softwareTriedThisLine = true;
                    rebuildPlayer(true);
                    startCurrentLine("解码无画面，正在切换软解重试…");
                    return;
                }
                if (elapsed >= LINE_TIMEOUT_MS) {
                    // 数据已经在下载但轨道信息 / 音视频轨还没就绪（慢源、首次解析较慢）：多给 4 秒，避免误判换线
                    boolean dataFlowing = exoState == Player.STATE_BUFFERING && player.getBufferedPosition() > 0;
                    if (dataFlowing && !softwareTriedThisLine && !videoSelected && elapsed < LINE_TIMEOUT_MS + 4_000L) {
                        handler.postDelayed(this, WATCHDOG_STEP_MS);
                        return;
                    }
                    Log.w(TAG, "line timeout after " + elapsed + "ms → failover");
                    handleFailure("连接超时");
                    return;
                }
                handler.postDelayed(this, WATCHDOG_STEP_MS);
            }
        };
        cancelWatchdog();
        watchdog = runner;
        handler.postDelayed(runner, WATCHDOG_STEP_MS);
    }

    /** True when the player currently has a selected track of the given type (e.g. C.TRACK_TYPE_VIDEO). */
    private static boolean hasSelectedTrack(Player p, int type) {
        try {
            Tracks tracks = p.getCurrentTracks();
            return tracks != null && tracks.isTypeSelected(type);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void handleFailure(String why) {
        handleFailure(why, false);
    }

    private void handleFailure(String why, boolean decoderError) {
        if (released || suspended) return;
        pausedByUser = false;
        cancelWatchdog();
        if (channel != null && lineIndex < channel.urls.size()) {
            // 硬解报错 / 花屏：先用软解在同一线路重试一次（部分设备硬解坏流会直接抛解码错误）
            if (decoderError && !softwareForced && !softwareTriedThisLine) {
                Log.w(TAG, "decoder error (" + why + ") → retry same line with software decoder");
                softwareTriedThisLine = true;
                rebuildPlayer(true);
                startCurrentLine("硬解异常，正在切换软解重试…");
                return;
            }
            if (lineIndex + 1 < channel.urls.size() && prefs.isAutoFailover()) {
                lineIndex++;
                softwareTriedThisLine = false;
                notifyState(State.LOADING, "线路 " + lineIndex + " 不可用，正在切换备用线路 "
                        + (lineIndex + 1) + "/" + channel.urls.size() + "…");
                startCurrentLine(null);
                return;
            }
        }
        String msg = "线路不可用";
        if (why != null && !why.isEmpty()) msg = why;
        notifyState(State.ERROR, msg);
    }

    /**
     * 锁屏 / 退到后台：保留播放器与已缓冲数据，只停住输出并暂停看门狗与自动换线；
     * 解锁 / 回到前台后调用 {@link #resumeFromSuspend()} 立即续播，不需要重新连接、重新缓冲。
     */
    public void suspendPlayback() {
        if (released) return;
        suspended = true;
        cancelWatchdog();
        if (player != null) {
            try {
                player.setPlayWhenReady(false);
            } catch (Throwable t) {
                Log.w(TAG, "suspend setPlayWhenReady failed", t);
            }
        }
        Log.w(TAG, "suspended: state=" + state + " software=" + softwareForced);
    }

    /** 从锁屏 / 后台返回：沿用现有播放器与缓冲直接续播；若后台期间出错则自动重试当前频道。 */
    public void resumeFromSuspend() {
        if (released || player == null) return;
        if (!suspended) return;
        suspended = false;
        if (channel == null) return;
        if (player.getPlayerError() != null) {
            Log.w(TAG, "resume from suspend: player error present → retry");
            retry();
            return;
        }
        if (pausedByUser) {
            // 锁屏前就是用户手动暂停：保持暂停
            try {
                player.setPlayWhenReady(false);
            } catch (Throwable ignored) {}
            return;
        }
        try {
            player.setPlayWhenReady(true);
        } catch (Throwable t) {
            Log.w(TAG, "resume setPlayWhenReady failed", t);
        }
        int exo = player.getPlaybackState();
        if (state == State.LOADING) {
            if (exo == Player.STATE_READY) {
                notifyState(State.PLAYING, "");
            } else {
                // 后台期间已缓冲了一部分：继续看门狗，但重新计时
                scheduleWatchdog(attemptToken);
            }
        } else if (state == State.PLAYING && exo != Player.STATE_READY) {
            notifyState(State.LOADING, "缓冲中…");
        }
        Log.w(TAG, "resumed from suspend: state=" + state + " exo=" + exo
                + " pos=" + player.getCurrentPosition() + " buf=" + player.getBufferedPosition()
                + " software=" + softwareForced);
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
