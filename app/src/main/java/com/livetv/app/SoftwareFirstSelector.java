package com.livetv.app;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compatibility decoder selector: prefers Android's software codecs (c2.android.* / OMX.google.*)
 * when the user chooses 软解优先 in Settings. The default auto mode keeps Media3's hardware-first order.
 */
@UnstableApi
public final class SoftwareFirstSelector implements MediaCodecSelector {
    @Override
    public List<MediaCodecInfo> getDecoderInfos(String mimeType, boolean requiresSecureDecoder,
                                                boolean requiresTunnelingDecoder)
            throws MediaCodecUtil.DecoderQueryException {
        List<MediaCodecInfo> all = MediaCodecSelector.DEFAULT.getDecoderInfos(
                mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
        List<MediaCodecInfo> software = new ArrayList<>();
        List<MediaCodecInfo> hardware = new ArrayList<>();
        for (MediaCodecInfo info : all) {
            String n = info.name == null ? "" : info.name.toLowerCase(Locale.ROOT);
            boolean soft = n.startsWith("c2.android.") || n.startsWith("omx.google.")
                    || n.contains(".sw.") || n.startsWith("c2.android");
            if (soft) software.add(info);
            else hardware.add(info);
        }
        software.addAll(hardware);
        return software;
    }
}
