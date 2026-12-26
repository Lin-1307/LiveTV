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
 * 软件更新下载前台服务：下载期间显示进度通知，并持有 CPU WakeLock 与 WiFiLock，
 * 让安装包在息屏、锁屏或应用退到后台时继续下载；下载完成且用户不在应用内时，
 * 保留一条「点按安装」的通知。
 */
public class UpdateDownloadService extends Service {

    /** 通知点击安装：MainActivity 收到后拉起系统安装器。 */
    static final String ACTION_INSTALL_UPDATE = "com.livetv.app.action.INSTALL_UPDATE";

    private static final String TAG = "LiveTV";
    private static final String CHANNEL_ID = "update_download";
    private static final int NOTIF_ID = 0x5753;

    private static final String ACTION_START = "com.livetv.app.update.START";
    private static final String ACTION_PROGRESS = "com.livetv.app.update.PROGRESS";
    private static final String ACTION_DONE = "com.livetv.app.update.DONE";

    private static final String EXTRA_VER = "ver";
    private static final String EXTRA_PCT = "pct";
    private static final String EXTRA_NOTIFY = "notify";

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private boolean foreground = false;
    private String version = "";
    private int percent = 0;

    // ================================================================ helpers called from AppUpdater

    /** 下载开始：启动前台服务（立即显示进度通知并加锁）；pct 为续传时已有的初始进度。 */
    static void start(Context c, String ver) {
        start(c, ver, 0);
    }

    static void start(Context c, String ver, int pct) {
        Context app = c.getApplicationContext();
        Intent i = new Intent(app, UpdateDownloadService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_VER, safe(ver));
        i.putExtra(EXTRA_PCT, Math.max(0, Math.min(99, pct)));
        try {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
            else app.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "update foreground service start failed", t);
        }
    }

    /** 下载进度更新（仅主线程调用）。 */
    static void progress(Context c, String ver, int pct) {
        send(c, ACTION_PROGRESS, ver, pct, false);
    }

    /**
     * 下载完成：keepInstallNotification=true 时把进度通知替换为「点按安装」通知并保留；
     * 否则直接移除通知并结束后台服务。
     */
    static void complete(Context c, String ver, boolean keepInstallNotification) {
        send(c, ACTION_DONE, ver, 100, keepInstallNotification);
    }

    /** 取消 / 失败 / 安装完成：结束服务并清掉通知。 */
    static void cancel(Context c) {
        try {
            Context app = c.getApplicationContext();
            app.stopService(new Intent(app, UpdateDownloadService.class));
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable t) {
            Log.w(TAG, "update notification cancel failed", t);
        }
    }

    private static void send(Context c, String action, String ver, int pct, boolean notify) {
        Context app = c.getApplicationContext();
        Intent i = new Intent(app, UpdateDownloadService.class);
        i.setAction(action);
        i.putExtra(EXTRA_VER, safe(ver));
        i.putExtra(EXTRA_PCT, pct);
        i.putExtra(EXTRA_NOTIFY, notify);
        try {
            app.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "update service command failed: " + action, t);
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
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "软件更新", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("新版本安装包的下载进度与安装入口");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            version = safe(intent.getStringExtra(EXTRA_VER));
            percent = Math.max(0, Math.min(99, intent.getIntExtra(EXTRA_PCT, 0)));
            acquireLocks();
            Notification n = buildProgress(version, percent);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
            foreground = true;
            return START_NOT_STICKY;
        }
        if (ACTION_PROGRESS.equals(action)) {
            percent = Math.max(0, Math.min(99, intent.getIntExtra(EXTRA_PCT, 0)));
            if (foreground) notify(buildProgress(version, percent));
            return START_NOT_STICKY;
        }
        if (ACTION_DONE.equals(action)) {
            percent = 100;
            boolean keep = intent.getBooleanExtra(EXTRA_NOTIFY, false);
            if (keep) notify(buildDone(version));
            releaseLocks();
            if (foreground) stopForegroundCompat(!keep);
            else if (!keep) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(NOTIF_ID);
            }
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
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiveTV:updateDownload");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(60 * 60 * 1000L);
        } catch (Throwable t) {
            Log.w(TAG, "update wake lock failed", t);
        }
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LiveTV:updateDownload");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
        } catch (Throwable t) {
            Log.w(TAG, "update wifi lock failed", t);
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
            Log.w(TAG, "update notification failed", t);
        }
    }

    private Notification buildProgress(String ver, int pct) {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle("云视TV 更新 v" + ver)
                .setContentText("正在下载 " + pct + "% · 支持断点续传 / 息屏继续下载")
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setProgress(100, pct, false)
                .build();
    }

    private Notification buildDone(String ver) {
        Intent install = new Intent(this, MainActivity.class);
        install.setAction(ACTION_INSTALL_UPDATE);
        install.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 2, install,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle("云视TV v" + ver + " 下载完成")
                .setContentText("点按通知安装新版本")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build();
    }
}
