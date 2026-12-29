package com.livetv.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 电视端「直播模式」开机自启：
 * 监听系统开机广播，若用户在「设置 → 电视直播 → 直播模式」中开启了直播模式，
 * 则自动拉起 {@link MainActivity} 并直接进入「直播」界面（直播预览 + 频道列表）。
 *
 * <p>部分电视盒子系统默认限制第三方应用自启动 / 后台弹出界面，如开机后未自动进入直播，
 * 请在盒子的系统设置（应用管理 / 自启动管理）中允许「云视TV」自启动。</p>
 */
public class BootReceiver extends BroadcastReceiver {

    /** 带给 MainActivity 的标记：本次启动来自开机自启（直接进入直播界面）。 */
    public static final String EXTRA_LIVE_MODE = "boot_live_mode";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !"com.htc.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }
        try {
            PlaybackPrefs prefs = new PlaybackPrefs(context);
            if (!prefs.getLiveMode()) return;
            Intent i = new Intent(context, MainActivity.class);
            i.setAction(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.putExtra(EXTRA_LIVE_MODE, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(i);
        } catch (Throwable ignored) {
            // 系统限制后台启动时静默失败，不影响其他功能
        }
    }
}
