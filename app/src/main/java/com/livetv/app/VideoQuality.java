package com.livetv.app;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 视频清晰度辅助：从当前媒体的视频轨道中读取设备真正支持的分辨率档位与实际播放分辨率；
 * 多档可用时默认把视频固定到最高档，用户手动选择后固定到对应档位。
 * 单档或没有轨道信息时返回空列表，界面据此隐藏 / 提示「清晰度不可选」。
 * 实际分辨率优先取已选视频轨道，轨道信息缺失时回退到解码输出画面尺寸，保证播放器始终能显示清晰度。
 */
@UnstableApi
public final class VideoQuality {
    private VideoQuality() {}

    public static final class Option {
        public final int width;
        public final int height;
        public final String label;

        Option(int width, int height) {
            this.width = Math.max(0, width);
            this.height = height;
            this.label = label(this.width, height);
        }
    }

    /** 按高度（竖屏视频按短边）归档清晰度档位。 */
    public static String label(int height) {
        return label(0, height);
    }

    /** 按实际宽高归档清晰度档位：1920×1080 → 1080P、3840×2160 → 4K。 */
    public static String label(int width, int height) {
        int h = height;
        if (width > 0 && h > 0 && width < h) h = width;
        if (h >= 4320) return "8K";
        if (h >= 2160) return "4K";
        if (h >= 1440) return "2K";
        if (h >= 1080) return "1080P";
        if (h >= 720) return "720P";
        if (h >= 576) return "576P";
        if (h >= 480) return "480P";
        if (h >= 360) return "360P";
        if (h <= 0) return "";
        return h + "P";
    }

    /** 带像素分辨率的清晰度文案，如「1080P · 1920×1080」；宽度未知时为「1080P」，高度也未知时为空串。 */
    public static String detailLabel(int width, int height) {
        String l = label(width, height);
        if (width > 0 && height > 0) {
            String px = width + "×" + height;
            return l.isEmpty() ? px : l + " · " + px;
        }
        return l;
    }

    /** 当前媒体可选的分辨率档位（只统计已支持轨道，按高度从高到低，去重）。 */
    public static List<Option> options(@Nullable Player player) {
        List<Option> out = new ArrayList<>();
        if (player == null) return out;
        TreeMap<Integer, Integer> best = new TreeMap<>(Collections.reverseOrder());
        try {
            Tracks tracks = player.getCurrentTracks();
            if (tracks != null) {
                for (Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                    TrackGroup tg = g.getMediaTrackGroup();
                    for (int i = 0; i < tg.length; i++) {
                        if (!g.isTrackSupported(i)) continue;
                        Format f = tg.getFormat(i);
                        if (f.height <= 0) continue;
                        Integer prev = best.get(f.height);
                        if (prev == null || f.width > prev) best.put(f.height, Math.max(0, f.width));
                    }
                }
            }
        } catch (Throwable ignored) {}
        for (Map.Entry<Integer, Integer> e : best.entrySet()) {
            out.add(new Option(e.getValue() == null ? 0 : e.getValue(), e.getKey()));
        }
        return out;
    }

    /** 当前实际播放分辨率 [宽, 高]：优先已选视频轨道，其次解码输出画面尺寸；未知返回 {0, 0}。 */
    public static int[] selectedSize(@Nullable Player player) {
        int bw = 0;
        int bh = 0;
        if (player == null) return new int[]{0, 0};
        try {
            Tracks tracks = player.getCurrentTracks();
            if (tracks != null) {
                for (Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                    TrackGroup tg = g.getMediaTrackGroup();
                    for (int i = 0; i < tg.length; i++) {
                        if (!g.isTrackSelected(i)) continue;
                        Format f = tg.getFormat(i);
                        if (f.height > bh || (f.height == bh && f.width > bw)) {
                            bh = f.height;
                            bw = f.width;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        int vw = 0;
        int vh = 0;
        try {
            VideoSize vs = player.getVideoSize();
            if (vs != null && vs.width > 0 && vs.height > 0) {
                vw = vs.width;
                vh = vs.height;
                if (vs.unappliedRotationDegrees == 90 || vs.unappliedRotationDegrees == 270) {
                    int t = vw;
                    vw = vh;
                    vh = t;
                }
            }
        } catch (Throwable ignored) {}
        if (bh <= 0) {
            bh = vh;
            bw = vw;
        } else if (bw <= 0 && vw > 0) {
            bw = vw;
        }
        return new int[]{Math.max(0, bw), Math.max(0, bh)};
    }

    /** 当前已选视频轨道的宽度（未知返回 0）。 */
    public static int selectedWidth(@Nullable Player player) {
        return selectedSize(player)[0];
    }

    /** 当前已选视频轨道的高度（同时选中多条时取最高；未知返回 0）。 */
    public static int selectedHeight(@Nullable Player player) {
        return selectedSize(player)[1];
    }

    /**
     * 把视频固定到指定高度：对每个包含该高度受支持轨道的视频组添加 override。
     * 同一高度有多个码率时选码率最高的那一条（避免固定到同分辨率的低码率档导致画面发糊），
     * 宽度 / 码率未知时优先选宽的那一条。
     *
     * @return true 表示至少匹配到一个视频组并已应用。
     */
    public static boolean apply(@Nullable Player player, int height) {
        if (player == null || height <= 0) return false;
        try {
            TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO);
            int matched = 0;
            Tracks tracks = player.getCurrentTracks();
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                TrackGroup tg = g.getMediaTrackGroup();
                int pick = -1;
                for (int i = 0; i < tg.length; i++) {
                    if (!g.isTrackSupported(i)) continue;
                    Format f = tg.getFormat(i);
                    if (f.height != height) continue;
                    if (pick < 0) {
                        pick = i;
                        continue;
                    }
                    Format cur = tg.getFormat(pick);
                    // 先比码率（未知按 -1，最高码率优先），码率相同再比宽度
                    int fb = f.bitrate, cb = cur.bitrate;
                    if (fb > cb || (fb == cb && f.width > cur.width)) pick = i;
                }
                if (pick >= 0) {
                    b.addOverride(new TrackSelectionOverride(tg, pick));
                    matched++;
                }
            }
            if (matched == 0) return false;
            player.setTrackSelectionParameters(b.build());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 清除清晰度 override，恢复播放器自适应。 */
    public static void clear(@Nullable Player player) {
        if (player == null) return;
        try {
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO).build());
        } catch (Throwable ignored) {}
    }
}
