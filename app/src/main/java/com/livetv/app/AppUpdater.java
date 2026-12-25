package com.livetv.app;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHub Releases 自更新：检查发布仓库最新 Release → 下载 .apk 资产 → 拉起系统安装器。
 * 更新仓库固定为发布仓库 {@link #REPO}（Lin-1307/LiveTV），不提供自定义入口。
 */
public final class AppUpdater {

    public static final int STATE_IDLE = 0;
    public static final int STATE_CHECKING = 1;
    public static final int STATE_LATEST = 2;
    public static final int STATE_AVAILABLE = 3;
    public static final int STATE_DOWNLOADING = 4;
    public static final int STATE_DOWNLOADED = 5;
    public static final int STATE_ERROR = 6;

    public interface Listener {
        void onUpdateState(int state, String message);
    }

    /** 固定更新仓库（开发者发布仓库），不可在应用内自定义。 */
    public static final String REPO = "Lin-1307/LiveTV";

    private static final String TAG = "LiveTV";
    private static final String UA = "YunShijie-Android";
    private static final Pattern VERSION_RE = Pattern.compile("(\\d+(?:\\.\\d+)*)");

    private static AppUpdater instance;

    public static synchronized AppUpdater get(Context c) {
        if (instance == null) instance = new AppUpdater(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private Listener listener;
    private int state = STATE_IDLE;
    private String stateMessage = "";
    private String latestVersion = "";
    private String releaseNotes = "";
    private String htmlUrl = "";
    private String apkUrl = "";
    private String apkAssetName = "";
    private long apkSize = 0;
    private int progress = 0;
    private File apkFile;
    private volatile boolean cancelDownload = false;
    private int opToken = 0;

    private AppUpdater(Context app) {
        this.app = app;
    }

    // ================================================================ state accessors (main thread)

    public void setListener(Listener l) {
        listener = l;
    }

    public int getState() {
        return state;
    }

    public String getStateMessage() {
        return stateMessage == null ? "" : stateMessage;
    }

    public String getLatestVersion() {
        return latestVersion == null ? "" : latestVersion;
    }

    public String getReleaseNotes() {
        return releaseNotes == null ? "" : releaseNotes;
    }

    public int getProgress() {
        return progress;
    }

    public String getApkSizeText() {
        return fmtSize(apkSize);
    }

    /** 更新仓库固定为发布仓库 Lin-1307/LiveTV，忽略旧版本可能保存过的自定义仓库偏好。 */
    public String getRepo() {
        return REPO;
    }

    private void notifyState() {
        if (listener != null) listener.onUpdateState(state, stateMessage);
    }

    /** 安装完成（当前版本 >= 已下载/已发现版本）后清掉残留安装包与状态。 */
    public void syncInstalledVersion(String installed) {
        String cur = installed == null ? "" : installed;
        if (latestVersion.isEmpty()) return;
        if ((state == STATE_AVAILABLE || state == STATE_DOWNLOADED)
                && compareVersions(latestVersion, cur) <= 0) {
            deleteApkFiles();
            apkFile = null;
            state = STATE_IDLE;
            stateMessage = "";
            latestVersion = "";
            releaseNotes = "";
            htmlUrl = "";
            apkUrl = "";
            apkAssetName = "";
            apkSize = 0;
            progress = 0;
            UpdateDownloadService.cancel(app);
        }
    }

    // ================================================================ check

    public void check(String installedVersion) {
        final String slug = REPO;
        if (state == STATE_CHECKING || state == STATE_DOWNLOADING) return;
        final String cur = installedVersion == null ? "" : installedVersion;
        final int token = ++opToken;
        cancelDownload = false;
        state = STATE_CHECKING;
        stateMessage = "正在连接 GitHub 检查最新 Release…";
        notifyState();
        io.execute(new Runnable() {
            @Override
            public void run() {
                Release rel = null;
                String err = null;
                try {
                    rel = fetchLatest(slug);
                } catch (Throwable t) {
                    err = errText(t);
                }
                final Release fRel = rel;
                final String fErr = err;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != opToken) return;
                        if (fRel == null) {
                            state = STATE_ERROR;
                            stateMessage = fErr == null ? "检查更新失败" : fErr;
                            notifyState();
                            return;
                        }
                        latestVersion = fRel.version;
                        releaseNotes = fRel.notes;
                        htmlUrl = fRel.htmlUrl;
                        apkUrl = fRel.apkUrl;
                        apkAssetName = fRel.apkName;
                        apkSize = fRel.apkSize;
                        progress = 0;
                        if (fRel.version.isEmpty()) {
                            state = STATE_ERROR;
                            stateMessage = "Release 里没有可识别的版本号（Tag 请写成 v1.0.9）";
                        } else if (fRel.apkUrl.isEmpty()) {
                            state = STATE_ERROR;
                            stateMessage = "v" + fRel.version + " 没有找到 .apk 资产，请在 Release 中上传安装包";
                        } else if (compareVersions(fRel.version, cur) <= 0) {
                            state = STATE_LATEST;
                            stateMessage = "已是最新版本 v" + cur;
                        } else {
                            state = STATE_AVAILABLE;
                            stateMessage = "发现新版本 v" + fRel.version
                                    + (fRel.apkSize > 0 ? "（" + fmtSize(fRel.apkSize) + "）" : "");
                        }
                        notifyState();
                    }
                });
            }
        });
    }

    private static final class Release {
        String version = "";
        String notes = "";
        String htmlUrl = "";
        String apkUrl = "";
        String apkName = "";
        long apkSize = 0;
    }

    private static Release fetchLatest(String slug) throws Exception {
        String api = "https://api.github.com/repos/" + slug + "/releases/latest";
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(api).openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(20000);
            con.setRequestProperty("Accept", "application/vnd.github+json");
            con.setRequestProperty("User-Agent", UA);
            int code = con.getResponseCode();
            String body = readAll(code >= 400 ? con.getErrorStream() : con.getInputStream());
            Log.w(TAG, "update check " + api + " -> " + code + " " + (body.length() > 180 ? body.substring(0, 180) : body));
            if (code == 404) throw new IOException("仓库不存在或还没有发布 Release");
            if (code == 403 || code == 429) throw new IOException("GitHub API 访问受限（" + code + "），请稍后再试");
            if (code != 200) throw new IOException("GitHub 返回 HTTP " + code);
            JSONObject o = new JSONObject(body);
            Release r = new Release();
            r.version = cleanVersion(o.optString("tag_name", ""));
            if (r.version.isEmpty()) r.version = cleanVersion(o.optString("name", ""));
            r.notes = o.optString("body", "");
            r.htmlUrl = o.optString("html_url", "");
            JSONArray assets = o.optJSONArray("assets");
            JSONObject best = null;
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String an = a.optString("name", "");
                    String lower = an.toLowerCase(Locale.ROOT);
                    if (!lower.endsWith(".apk")) continue;
                    if (best == null) best = a;
                    if (!lower.contains("unsigned") && !lower.contains("debug")) {
                        best = a;
                        break;
                    }
                }
            }
            if (best != null) {
                r.apkUrl = best.optString("browser_download_url", "");
                r.apkName = best.optString("name", "");
                r.apkSize = best.optLong("size", 0);
            }
            return r;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    // ================================================================ download

    public void download() {
        if (state != STATE_AVAILABLE || apkUrl == null || apkUrl.isEmpty()) return;
        final String url = apkUrl;
        final String ver = latestVersion;
        final long size = apkSize;
        final int token = ++opToken;
        cancelDownload = false;
        progress = 0;
        state = STATE_DOWNLOADING;
        stateMessage = "正在下载 v" + ver + " 安装包…";
        notifyState();
        // 前台服务 + CPU / WiFi 锁：息屏、锁屏或退到后台时下载继续进行
        UpdateDownloadService.start(app, ver);
        io.execute(new Runnable() {
            @Override
            public void run() {
                File out = null;
                String err = null;
                try {
                    out = downloadApk(url, ver, size, token);
                } catch (Throwable t) {
                    err = errText(t);
                }
                final File fOut = out;
                final String fErr = err;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != opToken) return;
                        if (fOut == null) {
                            UpdateDownloadService.cancel(app);
                            state = STATE_ERROR;
                            stateMessage = "下载失败：" + (fErr == null ? "网络错误" : fErr) + "，可再点检查更新重试";
                            notifyState();
                            return;
                        }
                        apkFile = fOut;
                        progress = 100;
                        state = STATE_DOWNLOADED;
                        // 屏幕亮着且应用在前台：照旧自动拉起安装器；息屏 / 锁屏 / 后台：保留「点按安装」通知
                        final boolean active = isUserActive(app);
                        stateMessage = "v" + ver + (active
                                ? " 已下载完成，正在打开安装器…"
                                : " 已下载完成，点按通知栏即可安装");
                        notifyState();
                        if (active) {
                            UpdateDownloadService.complete(app, ver, false);
                            main.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (state == STATE_DOWNLOADED) {
                                        if (isUserActive(app)) installDownloaded();
                                        else UpdateDownloadService.complete(app, ver, true);
                                    }
                                }
                            }, 350L);
                        } else {
                            UpdateDownloadService.complete(app, ver, true);
                        }
                    }
                });
            }
        });
    }

    private File updateDir() {
        File base = app.getExternalFilesDir(null);
        if (base == null) base = app.getFilesDir();
        return new File(base, "update");
    }

    private void deleteApkFiles() {
        try {
            File[] fs = updateDir().listFiles();
            if (fs != null) {
                for (File f : fs) {
                    if (f.isFile()) f.delete();
                }
            }
        } catch (Throwable ignored) {}
    }

    private File downloadApk(String url, String ver, long approxSize, int token) throws Exception {
        File dir = updateDir();
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");
        deleteApkFiles();
        String safeVer = ver == null ? "latest" : ver.replaceAll("[^0-9A-Za-z._-]", "_");
        File part = new File(dir, "download.part");
        File out = new File(dir, "yunshijie-" + safeVer + ".apk");
        HttpURLConnection con = null;
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(30000);
            con.setInstanceFollowRedirects(true);
            con.setRequestProperty("Accept", "application/octet-stream");
            con.setRequestProperty("User-Agent", UA);
            int code = con.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            long total = -1;
            try {
                total = con.getContentLengthLong();
            } catch (Throwable ignored) {}
            if (total <= 0) {
                int cl = con.getContentLength();
                if (cl > 0) total = cl;
            }
            if (total <= 0) total = approxSize;
            in = con.getInputStream();
            fos = new FileOutputStream(part);
            byte[] buf = new byte[16 * 1024];
            long done = 0;
            int lastPct = -1;
            long lastPost = 0L;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelDownload || token != opToken) throw new IOException("已取消");
                fos.write(buf, 0, n);
                done += n;
                if (total > 0) {
                    int pct = (int) Math.min(99, done * 100 / total);
                    long now = SystemClock.uptimeMillis();
                    if (pct != lastPct && (lastPct < 0 || now - lastPost >= 150 || pct - lastPct >= 2)) {
                        lastPct = pct;
                        lastPost = now;
                        postProgress(pct, token, ver);
                    }
                }
            }
            fos.flush();
            fos.close();
            fos = null;
            if (done <= 0) throw new IOException("下载内容为空");
            if (out.exists()) out.delete();
            if (!part.renameTo(out)) throw new IOException("保存安装包失败");
            Log.w(TAG, "update apk downloaded " + out.getName() + " bytes=" + done);
            return out;
        } finally {
            if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (con != null) con.disconnect();
            if (part.exists()) part.delete();
        }
    }

    private void postProgress(final int pct, final int token, final String ver) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (token != opToken || state != STATE_DOWNLOADING) return;
                progress = pct;
                stateMessage = "正在下载 v" + ver + "  " + pct + "%";
                UpdateDownloadService.progress(app, ver, pct);
                notifyState();
            }
        });
    }

    // ================================================================ install

    /** 用户此刻是否正看着应用（前台 + 亮屏 + 未锁屏）：只有这时下载完成才自动拉起安装器。 */
    private static boolean isUserActive(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return false;
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) return false;
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
                if (ps != null) {
                    for (ActivityManager.RunningAppProcessInfo p : ps) {
                        if (p != null && c.getPackageName().equals(p.processName)) {
                            return p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
                        }
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 进程被系统回收后重新打开时，尝试从下载目录恢复已下载的安装包。 */
    private File findDownloadedApk() {
        try {
            File[] fs = updateDir().listFiles();
            if (fs == null) return null;
            File best = null;
            for (File f : fs) {
                if (f == null || !f.isFile()) continue;
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (!n.endsWith(".apk") || f.length() <= 0) continue;
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 拉起系统安装器安装已下载的 APK；未授予「安装未知应用」时跳到授权页并返回 false。 */
    public boolean installDownloaded() {
        File f = apkFile;
        if (f == null || !f.exists() || f.length() <= 0) {
            f = findDownloadedApk();
            if (f != null) apkFile = f;
        }
        if (f == null || !f.exists() || f.length() <= 0) {
            state = STATE_ERROR;
            stateMessage = "安装包不存在，请重新检查更新";
            notifyState();
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            boolean allowed;
            try {
                allowed = app.getPackageManager().canRequestPackageInstalls();
            } catch (Throwable t) {
                allowed = true;
            }
            if (!allowed) {
                stateMessage = "请允许「云视界」安装未知应用，返回后再点一次即可安装";
                notifyState();
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + app.getPackageName()));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    app.startActivity(i);
                } catch (Throwable t) {
                    Log.w(TAG, "update open install permission failed", t);
                }
                return false;
            }
        }
        try {
            Uri uri = FileProvider.getUriForFile(app, app.getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(i);
            UpdateDownloadService.cancel(app);
            stateMessage = "已打开系统安装器，请按提示安装 v" + latestVersion;
            notifyState();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "update install intent failed", t);
            state = STATE_ERROR;
            stateMessage = "无法拉起安装器：" + errText(t);
            notifyState();
            return false;
        }
    }

    // ================================================================ helpers

    /** 从 Tag 提取版本号：v1.0.9 / 1.0.10-beta → 1.0.9 / 1.0.10。 */
    static String cleanVersion(String tag) {
        if (tag == null) return "";
        Matcher m = VERSION_RE.matcher(tag);
        return m.find() ? m.group(1) : "";
    }

    static int compareVersions(String a, String b) {
        int[] pa = parseVersion(a);
        int[] pb = parseVersion(b);
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = i < pa.length ? pa[i] : 0;
            int y = i < pb.length ? pb[i] : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static int[] parseVersion(String v) {
        String ver = cleanVersion(v);
        if (ver.isEmpty()) return new int[0];
        String[] parts = ver.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            } catch (Throwable t) {
                out[i] = 0;
            }
        }
        return out;
    }

    public static String fmtSize(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        return String.format(Locale.ROOT, "%.1f MB", kb / 1024.0);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String errText(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        if (m == null || m.trim().isEmpty()) m = t.getClass().getSimpleName();
        m = m.trim();
        return m.length() > 90 ? m.substring(0, 90) + "…" : m;
    }
}
