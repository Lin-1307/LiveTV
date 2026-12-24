package com.livetv.app;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * 视频清晰度辅助：从当前媒体的视频轨道中读取设备真正支持的分辨率档位；
 * 多档可用时默认把视频固定到最高档，用户手动选择后固定到对应档位。
 * 单档或没有轨道信息时返回空列表，界面据此隐藏 / 提示「清晰度不可选」。
 */
@UnstableApi
public final class VideoQuality {
    private VideoQuality() {}

    public static final class Option {
        public final int height;
        public final String label;

        Option(int height) {
            this.height = height;
            this.label = label(height);
        }
    }

    public static String label(int height) {
        if (height >= 4320) return "8K";
        if (height >= 2160) return "4K";
        if (height >= 1440) return "2K";
        if (height >= 1080) return "1080P";
        if (height >= 720) return "720P";
        if (height >= 576) return "576P";
        if (height >= 480) return "480P";
        if (height >= 360) return "360P";
        if (height <= 0) return "";
        return height + "P";
    }

    /** 当前媒体可选的分辨率档位（只统计已支持轨道，按高度从高到低，去重）。 */
    public static List<Option> options(@Nullable Player player) {
        List<Option> out = new ArrayList<>();
        if (player == null) return out;
        TreeSet<Integer> heights = new TreeSet<>(Collections.reverseOrder());
        try {
            Tracks tracks = player.getCurrentTracks();
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                TrackGroup tg = g.getMediaTrackGroup();
                for (int i = 0; i < tg.length; i++) {
                    if (!g.isTrackSupported(i)) continue;
                    Format f = tg.getFormat(i);
                    if (f.height > 0) heights.add(f.height);
                }
            }
        } catch (Throwable ignored) {}
        for (int h : heights) out.add(new Option(h));
        return out;
    }

    /** 当前已选视频轨道的高度（同时选中多条时取最高）；未知返回 0。 */
    public static int selectedHeight(@Nullable Player player) {
        if (player == null) return 0;
        int best = 0;
        try {
            Tracks tracks = player.getCurrentTracks();
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                TrackGroup tg = g.getMediaTrackGroup();
                for (int i = 0; i < tg.length; i++) {
                    if (!g.isTrackSelected(i)) continue;
                    Format f = tg.getFormat(i);
                    if (f.height > best) best = f.height;
                }
            }
        } catch (Throwable ignored) {}
        return best;
    }

    /**
     * 把视频固定到指定高度：对每个包含该高度受支持轨道的视频组添加 override。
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
                    if (tg.getFormat(i).height == height) {
                        pick = i;
                        break;
                    }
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
