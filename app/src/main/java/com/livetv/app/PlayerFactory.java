package com.livetv.app;

import android.content.Context;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.upstream.BandwidthMeter;

/** Creates ExoPlayer instances configured from PlaybackPrefs. */
@UnstableApi
public final class PlayerFactory {
    private PlayerFactory() {}

    public static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 9; HQH2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    public static DefaultHttpDataSource.Factory httpFactory() {
        return new DefaultHttpDataSource.Factory()
                .setUserAgent(USER_AGENT)
                .setConnectTimeoutMs(6000)
                .setReadTimeoutMs(8000)
                .setAllowCrossProtocolRedirects(true);
    }

    public static ExoPlayer create(Context c, PlaybackPrefs prefs) {
        return create(c, prefs, false, null);
    }

    /**
     * @param forceSoftware also prefer software decoders even when the saved preference says
     *                      hardware-first (used by PlayerController's automatic stall fallback).
     */
    public static ExoPlayer create(Context c, PlaybackPrefs prefs, boolean forceSoftware) {
        return create(c, prefs, forceSoftware, null);
    }

    public static ExoPlayer create(Context c, PlaybackPrefs prefs, boolean forceSoftware, BandwidthMeter bandwidthMeter) {
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(c)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF);
        if (prefs.isSoftwareDecoder() || forceSoftware) {
            renderers.setMediaCodecSelector(new SoftwareFirstSelector());
        }
        int[] b = prefs.bufferProfile();
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(b[0], b[1], b[2], b[3])
                .build();
        ExoPlayer.Builder builder = new ExoPlayer.Builder(c)
                .setRenderersFactory(renderers)
                .setLoadControl(loadControl)
                .setHandleAudioBecomingNoisy(true);
        if (bandwidthMeter != null) builder.setBandwidthMeter(bandwidthMeter);
        ExoPlayer player = builder.build();
        // 清晰度策略：固定选择设备支持的最高码率视频轨，关闭 ABR 自动降档。
        // 否则网络稍有波动，ExoPlayer 的自适应码率就会切到低码率 / 低分辨率档，画面突然变模糊、出现马赛克。
        // 用户手动选择清晰度时仍由 VideoQuality 的轨道 override 生效；切集 / 换频道后这个参数保持不变。
        try {
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setForceHighestSupportedBitrate(true)
                    .setForceLowestBitrate(false)
                    .build());
        } catch (Throwable ignored) {}
        return player;
    }
}
