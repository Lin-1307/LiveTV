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
        return builder.build();
    }
}
