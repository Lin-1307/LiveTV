package com.livetv.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import androidx.core.app.NotificationCompat;

/**
 * 影视离线下载前台服务：下载期间显示进度通知，并持有 CPU WakeLock 与 WiFiLock，
 * 让视频在息屏、锁屏或应用退到后台时继续下载；全部完成后保留一条「已下载完成」通知。
 */
public class VodDownloadService extends Service {

    /** 点击「已下载完成」通知：打开下载栏目。 */
    static final String ACTION_OPEN_DOWNLOADS = "com.livetv.app.action.OPEN_DOWNLOADS";

    private static final String TAG = "LiveTV";
    private static final String CHANNEL_ID = "vod_download";
    private static final int NOTIF_ID = 0x5754;

    private static final String ACTION_START = "com.livetv.app.vod.START";
    private static final String ACTION_PROGRESS = "com.livetv.app.vod.PROGRESS";
    private static final String ACTION_DONE = "com.livetv.app.vod.DONE";
    private static final String ACTION_CANCEL = "com.livetv.app.vod.CANCEL";

    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_TEXT = "text";
    private static final String EXTRA_PCT = "pct";

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private boolean foreground = false;
    private String title = "";
    private String text = "";
    private int percent = 0;

    // ================================================================ helpers called from VodDownloadManager

    /** 下载开始：启动前台服务（立即显示进度通知并加锁）。 */
    static void start(Context c, String title, String text, int pct) {
        send(c, ACTION_START, title, text, pct);
    }

    /** 下载进度更新（仅主线程调用，由管理器节流）。 */
    static void progress(Context c, String title, String text, int pct) {
        send(c, ACTION_PROGRESS, title, text, pct);
    }

    /** 全部完成：把进度通知替换为可点按打开下载栏目的完成通知并保留。 */
    static void complete(Context c, String title, String text) {
        send(c, ACTION_DONE, title, text, 100);
    }

    /** 取消 / 无完成任务：移除通知并结束后台服务。 */
    static void cancel(Context c) {
        try {
            Context app = c.getApplicationContext();
            app.stopService(new Intent(app, VodDownloadService.class));
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable t) {
            Log.w(TAG, "vod notification cancel failed", t);
        }
    }

    private static void send(Context c, String action, String title, String text, int pct) {
        Context app = c.getApplicationContext();
        Intent i = new Intent(app, VodDownloadService.class);
        i.setAction(action);
        i.putExtra(EXTRA_TITLE, safe(title));
        i.putExtra(EXTRA_TEXT, safe(text));
        i.putExtra(EXTRA_PCT, Math.max(0, Math.min(100, pct)));
        try {
            if (ACTION_START.equals(action) && Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
            else app.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "vod service command failed: " + action, t);
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ================================================================ lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "视频下载", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("离线下载视频的进度与完成提醒");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            title = safe(intent.getStringExtra(EXTRA_TITLE));
            text = safe(intent.getStringExtra(EXTRA_TEXT));
            percent = Math.max(0, Math.min(99, intent.getIntExtra(EXTRA_PCT, 0)));
            acquireLocks();
            Notification n = buildProgress();
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                } else {
                    startForeground(NOTIF_ID, n);
                }
                foreground = true;
            } catch (Throwable t) {
                Log.w(TAG, "vod startForeground failed", t);
            }
            return START_NOT_STICKY;
        }
        if (ACTION_PROGRESS.equals(action)) {
            title = safe(intent.getStringExtra(EXTRA_TITLE));
            text = safe(intent.getStringExtra(EXTRA_TEXT));
            percent = Math.max(0, Math.min(99, intent.getIntExtra(EXTRA_PCT, 0)));
            if (foreground) notify(buildProgress());
            return START_NOT_STICKY;
        }
        if (ACTION_DONE.equals(action)) {
            title = safe(intent.getStringExtra(EXTRA_TITLE));
            text = safe(intent.getStringExtra(EXTRA_TEXT));
            percent = 100;
            notify(buildDone());
            releaseLocks();
            stopForegroundCompat(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_CANCEL.equals(action)) {
            releaseLocks();
            stopForegroundCompat(true);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
            stopSelf();
            return START_NOT_STICKY;
        }
        // 未知指令：安全收尾
        releaseLocks();
        stopForegroundCompat(false);
        stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        stopForegroundCompat(false);
        super.onDestroy();
    }

    /** removeNotification=false 时仅解除前台（保留通知）；true 时连同通知一起移除。 */
    @SuppressWarnings("deprecation")
    private void stopForegroundCompat(boolean removeNotification) {
        if (!foreground) return;
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(removeNotification ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
        } else {
            stopForeground(removeNotification);
        }
        foreground = false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ================================================================ locks

    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiveTV:vodDownload");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(60 * 60 * 1000L);
        } catch (Throwable t) {
            Log.w(TAG, "vod wake lock failed", t);
        }
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LiveTV:vodDownload");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
        } catch (Throwable t) {
            Log.w(TAG, "vod wifi lock failed", t);
        }
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) {}
    }

    // ================================================================ notifications

    private void notify(Notification n) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, n);
        } catch (Throwable t) {
            Log.w(TAG, "vod notification failed", t);
        }
    }

    private Notification buildProgress() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 11, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String t = title.isEmpty() ? "云视TV 正在下载视频" : title;
        String body = text.isEmpty() ? ("已下载 " + percent + "%") : (text + " · " + percent + "%");
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(t)
                .setContentText(body)
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setProgress(100, percent, false)
                .build();
    }

    private Notification buildDone() {
        Intent open = new Intent(this, MainActivity.class);
        open.setAction(ACTION_OPEN_DOWNLOADS);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 12, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String t = title.isEmpty() ? "云视TV 视频下载完成" : title;
        String body = text.isEmpty() ? "可在「下载」栏目离线播放" : text;
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(t)
                .setContentText(body)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build();
    }
}
