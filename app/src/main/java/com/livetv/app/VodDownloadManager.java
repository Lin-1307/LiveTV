package com.livetv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 影视离线下载引擎（纯 HttpURLConnection，无额外依赖）。
 *
 * 支持两类地址：
 *  - 直连 mp4 / mkv / webm / mov / flv / ts：服务器支持 Range 且文件 ≥ 2MB 时自动拆成多段、最多 8 个连接
 *    并行下载并写入同一文件（单段断连后从本段起点整段重下，避免错位数据残留），否则退化为单连接流式写入当前下载目录；
 *  - HLS m3u8（含主播放列表自动选最高码率、相对路径、AES-128 分片解密、EXT-X-MAP 初始化分片、
 *    EXT-X-BYTERANGE）：最多 12 个分片同时并行下载（分片先流式落盘为临时文件，再按顺序拼接成
 *    video.ts / video.mp4，可被本地播放器直接播放），兼顾速度与内存占用；若播放列表含
 *    #EXT-X-DISCONTINUITY（如插播广告导致时间戳跳变），按连续时间段拆分为 video.part01.ts、
 *    video.part02.ts… 并写入 video.parts 索引，播放时合并为一条连续时间轴，时长与拖动位置才准确。
 *
 * 下载根目录可在设置中切换（见 DownloadStorage）：默认是手机 / 内部存储公共 Download 目录下的「云视TV」文件夹
 * （内部存储/Download/云视TV/<剧名 - 集名 [id8]>/video.<ext>），也可改为 U盘 / SD 卡（<U盘根目录>/云视TV）
 * 或通过系统文件夹选择器指定自定义目录。
 * 每个任务在创建 / 开始下载时记录自己的绝对目录 dirPath，之后切换下载目录不影响已有任务与已下载文件。
 * 任务列表用 SharedPreferences + JSON 持久化。
 */
public final class VodDownloadManager {

    private static final String TAG = "LiveTV";
    private static final String PREFS = "livetv_downloads";
    private static final String K_TASKS = "tasks";
    /** HLS 分段索引：播放列表含 #EXT-X-DISCONTINUITY（如插播广告）时，下载按连续时间段拆成多个文件并在此登记。 */
    static final String PARTS_FILE = "video.parts";

    public static final int ST_QUEUED = 0;
    public static final int ST_RUNNING = 1;
    public static final int ST_DONE = 2;
    public static final int ST_FAILED = 3;

    /** add() 的返回值。 */
    public static final int ADD_QUEUED = 0;
    public static final int ADD_ALREADY_DONE = 1;
    public static final int ADD_ALREADY_ACTIVE = 2;
    public static final int ADD_INVALID = 3;

    /** 同时下载的任务数（每个 HLS 任务内部再并行 12 个分片，直连任务最多 8 个连接分段并行）。 */
    private static final int MAX_ACTIVE = 2;
    private static final int HLS_WORKERS = 12;
    private static final int HLS_WINDOW = 24;
    /** 直连文件分段并行：连接数上限、启用阈值（文件总大小）与最小分段大小。 */
    private static final int DIRECT_WORKERS = 8;
    private static final long DIRECT_MIN_PARALLEL = 2L * 1024 * 1024;
    private static final long DIRECT_MIN_CHUNK = 512L * 1024;
    private static final int MAX_PLAYLIST_BYTES = 4 * 1024 * 1024;
    private static final int MAX_SEGMENT_BYTES = 64 * 1024 * 1024;
    private static final int MAX_MAP_BYTES = 32 * 1024 * 1024;
    private static final int MAX_KEY_BYTES = 4096;

    private static VodDownloadManager instance;

    public static synchronized VodDownloadManager get(Context c) {
        if (instance == null) instance = new VodDownloadManager(c.getApplicationContext());
        return instance;
    }

    public interface Listener {
        /** 任务列表 / 进度 / 状态发生变化（主线程回调）。 */
        void onDownloadsChanged();
    }

    /** 入队请求：一个视频的一集。 */
    public static class Request {
        public String vodId = "";
        public String title = "";
        public String pic = "";
        public String sourceKey = "";
        public String sourceName = "";
        public String fromName = "";
        public String epName = "";
        public String url = "";
        public int epIndex = 0;
        public int epTotal = 1;
    }

    /** 一个下载任务（文档顺序即界面展示顺序：新任务排在最前）。 */
    public static class Task {
        public String id = "";
        public String vodId = "";
        public String title = "";
        public String pic = "";
        public String sourceKey = "";
        public String sourceName = "";
        public String fromName = "";
        public String epName = "";
        public String url = "";
        public int epIndex = 0;
        public int epTotal = 1;
        public volatile int state = ST_QUEUED;
        public volatile long bytesDone = 0;
        public volatile long bytesTotal = 0;
        public volatile int unitsDone = 0;
        public volatile int unitsTotal = 0;
        public volatile String error = "";
        public volatile String filePath = "";
        /** 该任务实际使用的下载目录（绝对路径）；切换下载目录不影响已有任务的目录与清理。 */
        public volatile String dirPath = "";
        public long createdAt = 0;

        /** 0..100 的进度（HLS 按分片数，直连按字节数）。 */
        public int percent() {
            if (state == ST_DONE) return 100;
            if (unitsTotal > 0) return Math.max(0, Math.min(100, unitsDone * 100 / unitsTotal));
            if (bytesTotal > 0) return (int) Math.max(0, Math.min(100, bytesDone * 100 / bytesTotal));
            return 0;
        }

        public boolean fileExists() {
            String p = filePath;
            return p != null && !p.isEmpty() && new File(p).isFile();
        }

        public boolean isLocalReady() {
            return state == ST_DONE && fileExists();
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", nz(id));
                o.put("vodId", nz(vodId));
                o.put("title", nz(title));
                o.put("pic", nz(pic));
                o.put("sourceKey", nz(sourceKey));
                o.put("sourceName", nz(sourceName));
                o.put("fromName", nz(fromName));
                o.put("epName", nz(epName));
                o.put("url", nz(url));
                o.put("epIndex", epIndex);
                o.put("epTotal", epTotal);
                o.put("state", state);
                o.put("bytesDone", bytesDone);
                o.put("bytesTotal", bytesTotal);
                o.put("unitsDone", unitsDone);
                o.put("unitsTotal", unitsTotal);
                o.put("error", nz(error));
                o.put("filePath", state == ST_DONE ? nz(filePath) : "");
                o.put("dirPath", nz(dirPath));
                o.put("createdAt", createdAt);
            } catch (Throwable ignored) {}
            return o;
        }

        static Task fromJson(JSONObject o) {
            Task t = new Task();
            t.id = o.optString("id", "");
            t.vodId = o.optString("vodId", "");
            t.title = o.optString("title", "");
            t.pic = o.optString("pic", "");
            t.sourceKey = o.optString("sourceKey", "");
            t.sourceName = o.optString("sourceName", "");
            t.fromName = o.optString("fromName", "");
            t.epName = o.optString("epName", "");
            t.url = o.optString("url", "");
            t.epIndex = o.optInt("epIndex", 0);
            t.epTotal = o.optInt("epTotal", 1);
            t.state = o.optInt("state", ST_QUEUED);
            t.bytesDone = o.optLong("bytesDone", 0L);
            t.bytesTotal = o.optLong("bytesTotal", 0L);
            t.unitsDone = o.optInt("unitsDone", 0);
            t.unitsTotal = o.optInt("unitsTotal", 0);
            t.error = o.optString("error", "");
            t.filePath = o.optString("filePath", "");
            t.dirPath = o.optString("dirPath", "");
            t.createdAt = o.optLong("createdAt", 0L);
            return t;
        }
    }

    private final Context app;
    private final SharedPreferences sp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final Object dispatchLock = new Object();
    private final List<Task> tasks = new ArrayList<>();
    private final Map<String, Runner> active = new HashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(MAX_ACTIVE);
    private final ExecutorService cleanup = Executors.newSingleThreadExecutor();
    private volatile Listener listener;
    private boolean dispatchPending = false;

    // 仅主线程读写
    private boolean serviceRunning = false;
    private long lastServicePush = 0L;
    private int doneSinceService = 0;
    private String lastDoneTitle = "";

    private final Runnable dispatchRunnable = new Runnable() {
        @Override
        public void run() {
            synchronized (dispatchLock) {
                dispatchPending = false;
            }
            Listener l = listener;
            if (l != null) {
                try {
                    l.onDownloadsChanged();
                } catch (Throwable t) {
                    Log.w(TAG, "download listener error", t);
                }
            }
            updateService();
        }
    };

    private VodDownloadManager(Context app) {
        this.app = app;
        this.sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
        cleanupOrphans();
    }

    // ================================================================ public API

    public void setListener(Listener l) {
        listener = l;
    }

    public void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    /** 下载任务快照（仅用于界面展示）：按剧名分组、集数升序排列，同一部剧按第 1、2、3… 集显示。 */
    public List<Task> tasks() {
        List<Task> out;
        synchronized (lock) {
            out = new ArrayList<>(tasks);
        }
        Collections.sort(out, new Comparator<Task>() {
            @Override
            public int compare(Task a, Task b) {
                int c = nz(a.title).compareTo(nz(b.title));
                if (c != 0) return c;
                c = Integer.compare(a.epIndex, b.epIndex);
                if (c != 0) return c;
                return Long.compare(b.createdAt, a.createdAt);
            }
        });
        return out;
    }

    /** 当前设置的下载根目录（默认手机 Download/云视TV，可在设置中修改；目录创建失败时由下载任务报错提示）。 */
    public File baseDir() {
        File dir = DownloadStorage.currentDir(app);
        if (dir != null && !dir.exists()) {
            try {
                dir.mkdirs();
            } catch (Throwable ignored) {}
        }
        return dir;
    }

    /** 入队一个视频（单集）：同集已下载返回 ADD_ALREADY_DONE，正在排队 / 下载返回 ADD_ALREADY_ACTIVE。 */
    public int add(Request r) {
        if (r == null || r.url == null || r.url.trim().isEmpty()) return ADD_INVALID;
        String id = makeId(r);
        if (id.isEmpty()) return ADD_INVALID;
        synchronized (lock) {
            Task ex = findLocked(id);
            if (ex != null) {
                if (ex.state == ST_DONE) {
                    if (ex.fileExists()) return ADD_ALREADY_DONE;
                    // 本地文件丢失：按失败任务重新排队
                    resetForQueue(ex);
                    tasks.remove(ex);
                    tasks.add(0, ex);
                    persistLocked();
                    scheduleLocked();
                    notifyChanged();
                    return ADD_QUEUED;
                }
                if (ex.state == ST_RUNNING || ex.state == ST_QUEUED) return ADD_ALREADY_ACTIVE;
                // 失败任务：原地重试并置顶
                resetForQueue(ex);
                ex.url = r.url;
                tasks.remove(ex);
                tasks.add(0, ex);
                persistLocked();
                scheduleLocked();
                notifyChanged();
                return ADD_QUEUED;
            }
            Task t = new Task();
            t.id = id;
            t.vodId = nz(r.vodId);
            t.title = nz(r.title);
            t.pic = nz(r.pic);
            t.sourceKey = nz(r.sourceKey);
            t.sourceName = nz(r.sourceName);
            t.fromName = nz(r.fromName);
            t.epName = nz(r.epName);
            t.url = r.url.trim();
            t.epIndex = r.epIndex;
            t.epTotal = Math.max(1, r.epTotal);
            t.createdAt = System.currentTimeMillis();
            // 入队时就把目录固定下来：之后在设置里切换下载目录不会影响已入队的任务
            t.dirPath = new File(baseDir(), dirName(t)).getAbsolutePath();
            tasks.add(0, t);
            persistLocked();
            scheduleLocked();
            notifyChanged();
            return ADD_QUEUED;
        }
    }

    /** 查找同集任务（任意状态），不存在返回 null。任务 id 含播放地址，因此按字段匹配。 */
    public Task findTask(String vodId, String sourceKey, String fromName, int epIndex) {
        String v = nz(vodId);
        String sk = nz(sourceKey);
        String fn = nz(fromName);
        synchronized (lock) {
            for (Task t : tasks) {
                if (t.epIndex == epIndex && eq(nz(t.vodId), v) && eq(nz(t.sourceKey), sk) && eq(nz(t.fromName), fn)) {
                    return t;
                }
            }
            return null;
        }
    }

    /** 失败任务重试（保留原位置）。 */
    public void retry(String id) {
        if (id == null) return;
        synchronized (lock) {
            Task t = findLocked(id);
            if (t == null || t.state != ST_FAILED) return;
            resetForQueue(t);
            persistLocked();
            scheduleLocked();
            notifyChanged();
        }
    }

    /** 取消 / 删除任务并清理本地文件（所有状态通用）。 */
    public void remove(String id) {
        if (id == null) return;
        boolean hasRunner = false;
        File dirToClean = null;
        synchronized (lock) {
            Task t = findLocked(id);
            if (t == null) return;
            dirToClean = storedDir(t);
            tasks.remove(t);
            Runner r = active.get(id);
            if (r != null) {
                hasRunner = true;
                r.cancel();
            }
            persistLocked();
            notifyChanged();
        }
        // 运行中的任务由 Runner 取消收尾时自行删除目录；其余状态在这里清理
        if (!hasRunner) cleanupTree(dirToClean);
    }

    /** 同片同线路下所有已完成的剧集（按集数排序），用于把已下载剧集作为一个播放列表离线连播。 */
    public List<Task> doneGroup(Task t) {
        List<Task> out = new ArrayList<>();
        if (t == null) return out;
        synchronized (lock) {
            for (Task x : tasks) {
                if (x.state == ST_DONE && x.fileExists()
                        && eq(x.vodId, t.vodId) && eq(x.sourceKey, t.sourceKey) && eq(x.fromName, t.fromName)) {
                    out.add(x);
                }
            }
        }
        Collections.sort(out, new Comparator<Task>() {
            @Override
            public int compare(Task a, Task b) {
                int c = Integer.compare(a.epIndex, b.epIndex);
                return c != 0 ? c : Long.compare(a.createdAt, b.createdAt);
            }
        });
        return out;
    }

    /** 下载视频的一个连续时间段文件（含 #EXT-X-DISCONTINUITY 的 HLS 会拆成多个文件）。 */
    public static final class Part {
        public final File file;
        public final long durationMs;

        Part(File file, long durationMs) {
            this.file = file;
            this.durationMs = durationMs;
        }
    }

    /**
     * 读取已下载视频的分段列表（仅当该视频是按时间段拆分下载时返回 2 个及以上分段；普通单文件返回空列表）。
     * 索引文件 video.parts 与分段文件放在同一目录，内容为「文件名 \t 占位时长(ms)」逐行记录。
     */
    public static List<Part> partsOf(String filePath) {
        List<Part> out = new ArrayList<>();
        if (filePath == null || filePath.isEmpty()) return out;
        File first = new File(filePath);
        File dir = first.getParentFile();
        if (dir == null) return out;
        File idx = new File(dir, PARTS_FILE);
        if (!idx.isFile()) return out;
        try {
            byte[] raw = readSmallFile(idx, 64 * 1024);
            if (raw == null) return out;
            String[] lines = new String(raw, "UTF-8").split("\\r?\\n");
            for (String line : lines) {
                if (line == null) continue;
                String s = line.trim();
                if (s.isEmpty()) continue;
                int tab = s.indexOf('\t');
                if (tab <= 0) continue;
                String name = s.substring(0, tab).trim();
                if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.contains("..")) continue;
                long dur;
                try {
                    dur = Long.parseLong(s.substring(tab + 1).trim());
                } catch (Throwable t) {
                    continue;
                }
                if (dur <= 0) continue;
                File f = new File(dir, name);
                if (!f.isFile() || f.length() <= 0) continue;
                out.add(new Part(f, dur));
            }
        } catch (Throwable t) {
            return new ArrayList<>();
        }
        if (out.size() < 2) return new ArrayList<>();
        // 索引必须对应当前视频文件的目录，避免旧索引干扰
        try {
            if (!out.get(0).file.getCanonicalPath().equals(first.getCanonicalPath())) return new ArrayList<>();
        } catch (Throwable t) {
            return new ArrayList<>();
        }
        return out;
    }

    private static byte[] readSmallFile(File f, int max) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n > 0) bos.write(buf, 0, n);
                if (bos.size() > max) break;
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {}
        }
    }

    public boolean hasActiveTasks() {
        synchronized (lock) {
            return !active.isEmpty();
        }
    }

    // ================================================================ persistence / queue

    private void load() {
        synchronized (lock) {
            tasks.clear();
            String json = sp.getString(K_TASKS, null);
            boolean changed = false;
            if (json != null && !json.isEmpty()) {
                try {
                    JSONArray arr = new JSONArray(json);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        Task t = Task.fromJson(o);
                        if (t.id.isEmpty()) continue;
                        if (findLocked(t.id) != null) continue;
                        if (t.state == ST_RUNNING || t.state == ST_QUEUED) {
                            // 上次进程退出时未完成的任务：转为失败，可由用户一键重试
                            t.state = ST_FAILED;
                            t.error = "下载被中断，可重试";
                            t.unitsDone = 0;
                            t.bytesDone = 0;
                            changed = true;
                        } else if (t.state == ST_DONE) {
                            if (!t.fileExists()) {
                                // 公共目录未授权时无法访问已有文件：保留已完成状态，等授权后再播放，避免误判丢失
                                File parent = t.filePath == null || t.filePath.isEmpty() ? null : new File(t.filePath).getParentFile();
                                if (parent != null && !DownloadStorage.hasWriteAccess(app, parent)) {
                                    if (t.dirPath == null || t.dirPath.isEmpty()) t.dirPath = parent.getAbsolutePath();
                                    tasks.add(t);
                                    continue;
                                }
                                t.state = ST_FAILED;
                                t.error = "本地文件已丢失，可重试";
                                t.filePath = "";
                                changed = true;
                            } else if (t.bytesDone <= 0) {
                                // 旧版本记录没有保存大小：从本机文件补齐，列表里才能显示占用空间
                                long len = 0L;
                                try {
                                    len = new File(t.filePath).length();
                                } catch (Throwable ignored) {}
                                if (len > 0) {
                                    t.bytesDone = len;
                                    t.bytesTotal = Math.max(t.bytesTotal, len);
                                    changed = true;
                                }
                            }
                        } else if (t.state != ST_FAILED) {
                            t.state = ST_FAILED;
                            t.error = "下载中断，可重试";
                            changed = true;
                        }
                        // 旧版本记录没有 dirPath：补上实际所在目录（v1.0.30 及更早版本都在应用专属目录）
                        if (t.dirPath == null || t.dirPath.isEmpty()) {
                            File parent = null;
                            if (t.filePath != null && !t.filePath.isEmpty()) parent = new File(t.filePath).getParentFile();
                            if (parent == null) parent = new File(DownloadStorage.appDir(app), t.id);
                            t.dirPath = parent.getAbsolutePath();
                            changed = true;
                        }
                        tasks.add(t);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "downloads load failed", t);
                }
            }
            if (changed) persistLocked();
        }
    }

    private void persistLocked() {
        try {
            JSONArray arr = new JSONArray();
            for (Task t : tasks) arr.put(t.toJson());
            sp.edit().putString(K_TASKS, arr.toString()).apply();
        } catch (Throwable t) {
            Log.w(TAG, "downloads persist failed", t);
        }
    }

    private Task findLocked(String id) {
        for (Task t : tasks) {
            if (eq(t.id, id)) return t;
        }
        return null;
    }

    private static void resetForQueue(Task t) {
        t.state = ST_QUEUED;
        t.error = "";
        t.filePath = "";
        t.bytesDone = 0;
        t.bytesTotal = 0;
        t.unitsDone = 0;
        t.unitsTotal = 0;
    }

    private void scheduleLocked() {
        for (int i = 0; i < tasks.size() && active.size() < MAX_ACTIVE; i++) {
            Task t = tasks.get(i);
            if (t.state != ST_QUEUED || active.containsKey(t.id)) continue;
            t.state = ST_RUNNING;
            t.error = "";
            t.bytesDone = 0;
            t.bytesTotal = 0;
            t.unitsDone = 0;
            t.unitsTotal = 0;
            Runner r = new Runner(t);
            active.put(t.id, r);
            try {
                pool.execute(r);
            } catch (Throwable e) {
                active.remove(t.id);
                t.state = ST_FAILED;
                t.error = "无法启动下载";
                persistLocked();
            }
        }
    }

    private void notifyChanged() {
        synchronized (dispatchLock) {
            if (dispatchPending) return;
            dispatchPending = true;
        }
        main.post(dispatchRunnable);
    }

    /** 主线程：同步前台服务通知（没有活动任务时收尾并视情况发完成通知）。 */
    private void updateService() {
        int activeCount = 0;
        int pctSum = 0;
        String title = "";
        int done = 0;
        String lastTitle = "";
        synchronized (lock) {
            for (Task t : tasks) {
                if (t.state == ST_RUNNING) {
                    activeCount++;
                    pctSum += t.percent();
                    if (title.isEmpty()) title = epLine(t);
                }
            }
            done = doneSinceService;
            lastTitle = lastDoneTitle;
            if (activeCount == 0) {
                doneSinceService = 0;
                lastDoneTitle = "";
            }
        }
        try {
            if (activeCount > 0) {
                int pct = Math.max(0, Math.min(99, pctSum / activeCount));
                String tTitle = "正在下载 " + activeCount + " 个视频";
                long now = System.currentTimeMillis();
                if (!serviceRunning) {
                    serviceRunning = true;
                    lastServicePush = now;
                    VodDownloadService.start(app, tTitle, title, pct);
                } else if (now - lastServicePush >= 700L) {
                    lastServicePush = now;
                    VodDownloadService.progress(app, tTitle, title, pct);
                }
            } else if (serviceRunning) {
                serviceRunning = false;
                lastServicePush = 0L;
                if (done > 0) {
                    String nTitle = done > 1 ? "已下载完成 " + done + " 个视频" : "《" + lastTitle + "》已下载完成";
                    VodDownloadService.complete(app, nTitle, "可在「下载」栏目离线播放");
                } else {
                    VodDownloadService.cancel(app);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "download service update failed", t);
        }
    }

    // ================================================================ directory helpers

    /** 任务实际使用的目录：优先用已记录的 dirPath；新任务按当前下载根目录 + 可读目录名生成。 */
    private File dirFor(Task t) {
        if (t == null) return null;
        String dp = t.dirPath;
        if (dp != null && !dp.isEmpty()) return new File(dp);
        File dir = new File(baseDir(), dirName(t));
        t.dirPath = dir.getAbsolutePath();
        return dir;
    }

    /** 只读取已记录 / 旧版布局的目录，不修改任务字段（remove 使用）。 */
    private File storedDir(Task t) {
        if (t == null) return null;
        String dp = t.dirPath;
        if (dp != null && !dp.isEmpty()) return new File(dp);
        return new File(DownloadStorage.appDir(app), nz(t.id));
    }

    /** 用户可见的目录名：剧名 - 集名 [id前8位]；方括号后缀同时用于识别本应用创建的目录。 */
    static String dirName(Task t) {
        String title = safeName(nz(t.title));
        String ep = safeName(nz(t.epName));
        String base;
        if (title.isEmpty()) base = ep;
        else if (ep.isEmpty() || ep.equals(title)) base = title;
        else base = title + " - " + ep;
        if (base.isEmpty()) base = "video";
        if (base.length() > 60) base = base.substring(0, 60).trim();
        String id = nz(t.id);
        String suffix = id.length() >= 8 ? id.substring(0, 8) : id;
        return base + " [" + suffix + "]";
    }

    private static String safeName(String s) {
        if (s == null) return "";
        String out = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").trim();
        while (out.endsWith(".")) out = out.substring(0, out.length() - 1).trim();
        return out;
    }

    private static boolean isOwnTaskDirName(String name) {
        if (name == null) return false;
        if (name.matches("^[0-9a-f]{24}$")) return true; // v1.0.30 及更早的 taskId 目录
        return name.matches("^.+ \\[[0-9a-f]{8}\\]$");
    }

    private void cleanupTree(final File dir) {
        if (dir == null) return;
        try {
            cleanup.execute(new Runnable() {
                @Override
                public void run() {
                    deleteTree(dir);
                }
            });
        } catch (Throwable ignored) {
            deleteTree(dir);
        }
    }

    /**
     * 启动时清理不属于任何任务的残留下载目录（上次进程被杀 / 取消后遗留的临时文件）。
     * 只处理本应用命名的目录（「标题 [8位id]」或旧版 24 位 id），公共 Download 目录里用户自己的文件 / 文件夹绝不触碰。
     */
    private void cleanupOrphans() {
        try {
            cleanup.execute(new Runnable() {
                @Override
                public void run() {
                    List<File> roots = new ArrayList<>();
                    File cur = baseDir();
                    File old = DownloadStorage.appDir(app);
                    if (cur != null) roots.add(cur);
                    if (old != null) roots.add(old);
                    Set<String> keep = new HashSet<>();
                    synchronized (lock) {
                        for (Task t : tasks) {
                            if (t.dirPath != null && !t.dirPath.isEmpty()) {
                                try {
                                    keep.add(new File(t.dirPath).getCanonicalPath());
                                } catch (Throwable ignored) {
                                    keep.add(t.dirPath);
                                }
                            }
                        }
                    }
                    for (File root : roots) {
                        File[] kids = null;
                        try {
                            kids = root.listFiles();
                        } catch (Throwable ignored) {}
                        if (kids == null) continue;
                        for (File k : kids) {
                            if (k == null || !k.isDirectory()) continue;
                            if (!isOwnTaskDirName(k.getName())) continue;
                            String key;
                            try {
                                key = k.getCanonicalPath();
                            } catch (Throwable t) {
                                key = k.getAbsolutePath();
                            }
                            if (keep.contains(key)) continue;
                            deleteTree(k);
                        }
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void deleteTree(File f) {
        if (f == null) return;
        try {
            if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) {
                    for (File k : kids) deleteTree(k);
                }
            }
            f.delete();
        } catch (Throwable ignored) {}
    }

    private static String epLine(Task t) {
        if (t == null) return "";
        String title = nz(t.title);
        String ep = nz(t.epName);
        if (title.isEmpty()) return ep;
        if (ep.isEmpty()) return title;
        return title + " · " + ep;
    }

    // ================================================================ ids / small utils

    private static String makeId(Request r) {
        String url = r.url == null ? "" : r.url.trim();
        if (url.isEmpty()) return "";
        return makeIdRaw(nz(r.vodId), nz(r.sourceKey), nz(r.fromName), r.epIndex, url);
    }

    private static String makeIdRaw(String vodId, String sourceKey, String fromName, int epIndex, String url) {
        String key = nz(vodId) + "|" + nz(sourceKey) + "|" + nz(fromName) + "|" + epIndex + "|" + nz(url);
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(key.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format(Locale.ROOT, "%02x", d[i]));
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(key.hashCode());
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static String friendly(Throwable t) {
        Throwable c = t;
        while ((c instanceof ExecutionException || c instanceof RuntimeException) && c.getCause() != null && c.getCause() != c) {
            c = c.getCause();
        }
        if (c instanceof Cancelled) return "已取消";
        if (c instanceof UnknownHostException) return "网络不可用或域名无法解析";
        if (c instanceof SocketTimeoutException) return "连接超时";
        if (c instanceof ConnectException) return "无法连接服务器";
        String m = c.getMessage() == null ? "" : c.getMessage().trim();
        if (m.isEmpty()) m = c.getClass().getSimpleName();
        if (m.length() > 64) m = m.substring(0, 64) + "…";
        return m;
    }

    static String fmtBytes(long b) {
        if (b <= 0) return "0 B";
        if (b < 1024) return b + " B";
        double kb = b / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }

    // ================================================================ exceptions / models

    private static final class Cancelled extends Exception {
        Cancelled() {
            super("cancelled");
        }
    }

    private static final class Variant {
        String url;
        long bandwidth;
        long area;
    }

    private static final class Seg {
        int index;
        long seq;
        String url;
        String range;
        String keyUri;
        String keyIvHex;
        /** 连续时间轴分组：播放列表里每个 #EXT-X-DISCONTINUITY 之后的分片归入下一组。 */
        int group;
        /** #EXTINF 标注的时长（毫秒），仅用于分段占位时长。 */
        long durMs;
    }

    private static final Pattern ATTR = Pattern.compile("([A-Za-z0-9-]+)=(\"[^\"]*\"|[^,]*)");

    private static Map<String, String> parseAttrs(String s) {
        Map<String, String> out = new HashMap<>();
        if (s == null) return out;
        Matcher m = ATTR.matcher(s);
        while (m.find()) {
            String k = m.group(1);
            String v = m.group(2) == null ? "" : m.group(2).trim();
            if (k != null) out.put(k.toUpperCase(Locale.ROOT), unquote(v));
        }
        return out;
    }

    private static String unquote(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        return s;
    }

    private static String lowerPath(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        int h = u.indexOf('#');
        if (h >= 0) u = u.substring(0, h);
        return u;
    }

    private static boolean isHlsUrl(String url) {
        return url != null && lowerPath(url).contains(".m3u8");
    }

    // ================================================================ runner

    /** 服务器拒绝 Range 分段请求（探测时声称支持、实际分段返回 200 等）：退回单连接下载。 */
    private static final class RangeUnsupported extends IOException {
        RangeUnsupported(String msg) {
            super(msg);
        }
    }

    private final class Runner implements Runnable {
        final Task task;
        final Set<HttpURLConnection> conns = Collections.synchronizedSet(new HashSet<HttpURLConnection>());
        final Map<String, byte[]> keys = new HashMap<>();
        /** HLS 任务已读取的字节总数（工作线程并发累加，用于进度显示）。 */
        final AtomicLong bytesDone = new AtomicLong(0);
        volatile boolean cancelled = false;
        long lastNotify = 0L;

        Runner(Task t) {
            this.task = t;
        }

        void cancel() {
            cancelled = true;
            disconnectAll();
        }

        void disconnectAll() {
            List<HttpURLConnection> snap;
            synchronized (conns) {
                snap = new ArrayList<>(conns);
                conns.clear();
            }
            for (HttpURLConnection c : snap) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {}
            }
        }

        void checkCancelled() throws Cancelled {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new Cancelled();
        }

        synchronized void progress(boolean force) {
            if (cancelled) return;
            long now = System.currentTimeMillis();
            if (!force && now - lastNotify < 420L) return;
            lastNotify = now;
            notifyChanged();
        }

        @Override
        public void run() {
            boolean completed = false;
            try {
                download();
                completed = true;
                synchronized (lock) {
                    if (!cancelled && tasks.contains(task)) {
                        task.state = ST_DONE;
                        task.error = "";
                        task.bytesTotal = Math.max(task.bytesTotal, task.bytesDone);
                        persistLocked();
                    } else {
                        completed = false;
                    }
                }
            } catch (Cancelled c) {
                // 用户取消 / 删除：静默收尾
            } catch (Throwable t) {
                if (!cancelled) {
                    Log.w(TAG, "vod download failed [" + task.title + " " + task.epName + "] " + t, t);
                    synchronized (lock) {
                        if (tasks.contains(task)) {
                            task.state = ST_FAILED;
                            task.error = friendly(t);
                            persistLocked();
                        }
                    }
                }
            } finally {
                disconnectAll();
                if (cancelled) deleteTree(dirFor(task));
                synchronized (lock) {
                    // 只有当前 Runner 仍是该任务登记的 Runner 时才移除
                    Runner cur = active.get(task.id);
                    if (cur == this) {
                        active.remove(task.id);
                        if (completed) {
                            doneSinceService++;
                            lastDoneTitle = nz(task.title);
                        }
                        scheduleLocked();
                    }
                }
                notifyChanged();
            }
        }

        // ------------------------------------------------------------ main flow

        private void download() throws Exception {
            File dir = dirFor(task);
            deleteTree(dir);
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
                throw new IOException("无法创建下载目录，请检查下载目录设置或存储访问权限");
            }
            if (!dir.canWrite()) {
                throw new IOException("下载目录不可写，请检查下载目录设置或存储访问权限");
            }
            task.bytesDone = 0;
            task.bytesTotal = 0;
            task.unitsDone = 0;
            task.unitsTotal = 0;
            checkCancelled();
            String resolved = resolveUrl(task.url);
            checkCancelled();
            if (resolved == null || resolved.isEmpty()) throw new IOException("无法解析视频地址");
            Log.w(TAG, "vod download start " + task.title + " " + task.epName + " → " + resolved);
            if (isHlsUrl(resolved)) {
                downloadHls(dir, resolved);
            } else {
                downloadDirect(dir, resolved);
            }
        }

        private String resolveUrl(String raw) {
            String u = raw == null ? "" : raw.trim();
            if (u.isEmpty()) return null;
            if (VodItem.isDirectUrl(u)) return u;
            return VodResolver.resolve(u);
        }

        // ------------------------------------------------------------ HTTP helpers

        private HttpURLConnection open(String url, String rangeHeader) throws Exception {
            String cur = url;
            for (int hop = 0; hop < 6; hop++) {
                checkCancelled();
                String rel = cur == null ? "" : cur.trim().replace(" ", "%20");
                URL u = new URL(rel);
                String proto = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.ROOT);
                if (!"http".equals(proto) && !"https".equals(proto)) throw new IOException("不支持的地址协议");
                HttpURLConnection conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(15000);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", PlayerFactory.USER_AGENT);
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (rangeHeader != null && !rangeHeader.isEmpty()) conn.setRequestProperty("Range", rangeHeader);
                conns.add(conn);
                int code;
                try {
                    code = conn.getResponseCode();
                } catch (Exception e) {
                    conns.remove(conn);
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {}
                    throw e;
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conns.remove(conn);
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {}
                    if (loc == null || loc.isEmpty()) throw new IOException("HTTP " + code + " 无跳转地址");
                    cur = new URL(u, loc.trim().replace(" ", "%20")).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    conns.remove(conn);
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {}
                    throw new IOException("HTTP " + code);
                }
                return conn;
            }
            throw new IOException("重定向次数过多");
        }

        /** 完整读取一个连接后释放：keepAlive=true 只关闭流（连接回到连接池），否则断开。 */
        private void release(HttpURLConnection conn, boolean keepAlive) {
            if (conn == null) return;
            conns.remove(conn);
            if (!keepAlive) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {}
            }
        }

        private long contentLength(HttpURLConnection conn) {
            try {
                String cl = conn.getHeaderField("Content-Length");
                if (cl == null) return -1;
                long v = Long.parseLong(cl.trim());
                return v > 0 ? v : -1;
            } catch (Throwable t) {
                return -1;
            }
        }

        private byte[] fetchBytes(String url, int maxBytes, String rangeHeader) throws Exception {
            Exception last = null;
            for (int attempt = 0; attempt < 3; attempt++) {
                checkCancelled();
                HttpURLConnection conn = null;
                boolean ok = false;
                try {
                    conn = open(url, rangeHeader);
                    long expected = contentLength(conn);
                    // 已知长度时一次性预分配（地图 / 密钥 / 播放列表通常很小），避免多次扩容拷贝
                    int cap = expected > 0 ? (int) Math.min(expected, Math.min(maxBytes, 16L * 1024 * 1024)) : 32768;
                    ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(cap, 1024));
                    byte[] buf = new byte[32 * 1024];
                    int total = 0;
                    InputStream in = conn.getInputStream();
                    try {
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            checkCancelled();
                            if (n == 0) continue;
                            total += n;
                            if (total > maxBytes) throw new IOException("分片数据过大");
                            out.write(buf, 0, n);
                        }
                    } finally {
                        try {
                            in.close();
                        } catch (Throwable ignored) {}
                    }
                    if (total <= 0) throw new IOException("服务器返回空数据");
                    if (expected > 0 && total < expected) throw new IOException("连接中断");
                    ok = true;
                    return out.toByteArray();
                } catch (Cancelled c) {
                    throw c;
                } catch (Exception e) {
                    if (cancelled) throw new Cancelled();
                    last = e;
                    if (attempt < 2) sleepQuiet(350L * (attempt + 1));
                } finally {
                    release(conn, ok);
                }
            }
            throw last == null ? new IOException("网络错误") : last;
        }

        private String fetchText(String url) throws Exception {
            byte[] raw = fetchBytes(url, MAX_PLAYLIST_BYTES, null);
            String s = new String(raw, "UTF-8");
            if (!s.isEmpty() && s.charAt(0) == '\uFEFF') s = s.substring(1);
            return s;
        }

        private void sleepQuiet(long ms) throws Cancelled {
            long end = System.currentTimeMillis() + ms;
            while (true) {
                checkCancelled();
                long left = end - System.currentTimeMillis();
                if (left <= 0) return;
                try {
                    Thread.sleep(Math.min(80L, left));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new Cancelled();
                }
            }
        }

        // ------------------------------------------------------------ direct file (mp4/mkv/...)

        private String extFromUrl(String url) {
            String path = lowerPath(url);
            String[] exts = {"mp4", "m4v", "mkv", "webm", "mov", "flv", "ts", "3gp"};
            for (String e : exts) {
                if (path.endsWith("." + e)) return e;
            }
            return "";
        }

        private String extFromContentType(String ct) {
            String t = ct == null ? "" : ct.toLowerCase(Locale.ROOT);
            if (t.contains("mpegurl")) return "";
            if (t.contains("matroska")) return "mkv";
            if (t.contains("webm")) return "webm";
            if (t.contains("quicktime")) return "mov";
            if (t.contains("x-flv") || t.contains("f4v")) return "flv";
            if (t.contains("mp2t")) return "ts";
            if (t.contains("mp4") || t.contains("m4v")) return "mp4";
            return "";
        }

        private long[] parseContentRange(String h) {
            if (h == null) return null;
            try {
                String s = h.trim().toLowerCase(Locale.ROOT);
                if (!s.startsWith("bytes")) return null;
                s = s.substring(5).trim();
                int slash = s.indexOf('/');
                if (slash <= 0) return null;
                String range = s.substring(0, slash).trim();
                String tot = s.substring(slash + 1).trim();
                int dash = range.indexOf('-');
                if (dash <= 0) return null;
                long st = Long.parseLong(range.substring(0, dash).trim());
                long en = Long.parseLong(range.substring(dash + 1).trim());
                long total = "*".equals(tot) ? -1L : Long.parseLong(tot);
                return new long[]{st, en, total};
            } catch (Throwable t) {
                return null;
            }
        }

        private void downloadDirect(File dir, String url) throws Exception {
            String ext = extFromUrl(url);
            Exception last = null;
            boolean noParallel = false;
            for (int attempt = 0; attempt < 2; attempt++) {
                checkCancelled();
                HttpURLConnection conn = null;
                boolean ok = false;
                try {
                    // 先带 Range 探测：既判断能否多连接分段并行，也顺便识别伪装成普通地址的 HLS
                    conn = open(url, "bytes=0-");
                    int code = 200;
                    try {
                        code = conn.getResponseCode();
                    } catch (Throwable ignored) {}
                    String ct = "";
                    try {
                        ct = nz(conn.getHeaderField("Content-Type"));
                    } catch (Throwable ignored) {}
                    if (ct.toLowerCase(Locale.ROOT).contains("mpegurl")) {
                        // 实际返回的是 HLS 播放列表（地址无 .m3u8 后缀）：改用分片下载
                        release(conn, false);
                        conn = null;
                        ok = true;
                        downloadHls(dir, url);
                        return;
                    }
                    long rangeTotal = -1;
                    boolean rangeOk = false;
                    if (code == 206) {
                        long[] pr = null;
                        try {
                            pr = parseContentRange(conn.getHeaderField("Content-Range"));
                        } catch (Throwable ignored) {}
                        if (pr != null && pr[0] == 0 && pr[2] > 0 && pr[1] >= pr[0]) {
                            rangeTotal = pr[2];
                            rangeOk = true;
                        }
                    }
                    long total = rangeOk ? rangeTotal : contentLength(conn);
                    task.bytesTotal = total > 0 ? total : -1;
                    task.bytesDone = 0;
                    task.unitsDone = 0;
                    task.unitsTotal = 0;
                    InputStream in = conn.getInputStream();
                    // 嗅探前 16 字节：以 #EXTM3U 开头说明是伪装成普通文件的 m3u8
                    byte[] head = new byte[16];
                    int headLen = 0;
                    while (headLen < head.length) {
                        int n = in.read(head, headLen, head.length - headLen);
                        if (n < 0) break;
                        headLen += n;
                    }
                    String headStr = new String(head, 0, headLen, "UTF-8");
                    if (headStr.startsWith("#EXTM3U")) {
                        try {
                            in.close();
                        } catch (Throwable ignored) {}
                        release(conn, false);
                        conn = null;
                        ok = true;
                        downloadHls(dir, url);
                        return;
                    }
                    if (ext.isEmpty()) {
                        ext = extFromContentType(ct);
                        if (ext.isEmpty()) ext = "mp4";
                    }
                    // 服务器支持 Range 且文件足够大：多连接分段并行（每段失败自动从断点续传）
                    if (rangeOk && !noParallel && rangeTotal >= DIRECT_MIN_PARALLEL) {
                        try {
                            in.close();
                        } catch (Throwable ignored) {}
                        release(conn, false);
                        conn = null;
                        ok = true;
                        downloadParallel(dir, url, ext, rangeTotal);
                        return;
                    }
                    // 单连接下载（不支持 Range、分段被拒或小文件）
                    long done = 0;
                    byte[] buf = new byte[64 * 1024];
                    File part = new File(dir, "video." + ext + ".part");
                    File outFile = new File(dir, "video." + ext);
                    FileOutputStream fos = new FileOutputStream(part, false);
                    try {
                        if (headLen > 0) {
                            fos.write(head, 0, headLen);
                            done += headLen;
                            task.bytesDone = done;
                        }
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            checkCancelled();
                            if (n == 0) continue;
                            fos.write(buf, 0, n);
                            done += n;
                            task.bytesDone = done;
                            progress(false);
                        }
                        try {
                            fos.getFD().sync();
                        } catch (Throwable ignored) {}
                    } finally {
                        try {
                            fos.close();
                        } catch (Throwable ignored) {}
                        try {
                            in.close();
                        } catch (Throwable ignored) {}
                    }
                    ok = true;
                    if (total > 0 && done < total) {
                        throw new IOException("下载中断（" + fmtBytes(done) + " / " + fmtBytes(total) + "）");
                    }
                    if (done <= 0) throw new IOException("服务器返回空文件");
                    if (outFile.exists()) outFile.delete();
                    if (!part.renameTo(outFile)) throw new IOException("保存文件失败");
                    task.bytesTotal = Math.max(total, done);
                    task.bytesDone = done;
                    task.filePath = outFile.getAbsolutePath();
                    return;
                } catch (Cancelled c) {
                    throw c;
                } catch (Exception e) {
                    if (cancelled) throw new Cancelled();
                    last = e;
                    // 分段续传被服务器拒绝：下一轮改为单连接完整下载
                    if (e instanceof RangeUnsupported) noParallel = true;
                    try {
                        File[] kids = dir.listFiles();
                        if (kids != null) {
                            for (File k : kids) {
                                if (k.getName().startsWith("video.") && k.getName().endsWith(".part")) k.delete();
                            }
                        }
                    } catch (Throwable ignored) {}
                    if (attempt == 0) sleepQuiet(700L);
                } finally {
                    // 单连接正常读完时 conn 仍在，保持 keep-alive；并行 / 转 HLS 时 conn 已置空
                    release(conn, ok && last == null);
                }
            }
            throw last == null ? new IOException("下载失败") : last;
        }

        /** 多连接分段并行下载直连文件：各连接用 Range 写入同一 .part 文件的对应偏移，失败时从断点续传。 */
        private void downloadParallel(File dir, final String url, String ext, final long total) throws Exception {
            final File part = new File(dir, "video." + ext + ".part");
            final File outFile = new File(dir, "video." + ext);
            final int n = (int) Math.min(DIRECT_WORKERS, Math.max(1L, total / DIRECT_MIN_CHUNK));
            final long chunk = (total + n - 1) / n;
            final AtomicLong done = new AtomicLong(0);
            task.bytesTotal = total;
            task.bytesDone = 0;
            task.unitsDone = 0;
            task.unitsTotal = 0;
            progress(true);
            Log.w(TAG, "vod direct parallel " + n + " conns, " + fmtBytes(total));
            RandomAccessFile raf = new RandomAccessFile(part, "rw");
            raf.setLength(0);
            raf.setLength(total);
            ExecutorService dp = Executors.newFixedThreadPool(n);
            CompletionService<Void> ecs = new ExecutorCompletionService<>(dp);
            int submitted = 0;
            try {
                for (int i = 0; i < n; i++) {
                    long st = i * chunk;
                    if (st >= total) break;
                    final long start = st;
                    final long end = Math.min(total - 1, st + chunk - 1);
                    ecs.submit(new Callable<Void>() {
                        @Override
                        public Void call() throws Exception {
                            fetchRange(url, part, start, end, done);
                            return null;
                        }
                    });
                    submitted++;
                }
                int finished = 0;
                while (finished < submitted) {
                    checkCancelled();
                    Future<Void> f = ecs.poll(250, TimeUnit.MILLISECONDS);
                    if (f == null) continue;
                    finished++;
                    try {
                        f.get();
                    } catch (CancellationException ce) {
                        throw new Cancelled();
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new Cancelled();
                    } catch (ExecutionException ee) {
                        Throwable c = ee.getCause();
                        if (c instanceof Cancelled) throw (Cancelled) c;
                        if (c instanceof Exception) throw (Exception) c;
                        throw new IOException(c == null || c.getMessage() == null ? "下载失败" : c.getMessage());
                    }
                }
                if (done.get() < total) throw new IOException("下载未完成");
                try {
                    raf.getFD().sync();
                } catch (Throwable ignored) {}
            } finally {
                // 中断仍阻塞在 socket 读上的分段线程，避免失败后残留连接继续占用带宽
                disconnectAll();
                try {
                    dp.shutdownNow();
                } catch (Throwable ignored) {}
                try {
                    raf.close();
                } catch (Throwable ignored) {}
            }
            if (outFile.exists()) outFile.delete();
            if (!part.renameTo(outFile)) throw new IOException("保存文件失败");
            task.bytesTotal = total;
            task.bytesDone = total;
            task.filePath = outFile.getAbsolutePath();
        }

        /**
         * 下载 [start, end] 这一段数据并写入 file 的对应偏移。
         * 每次重试都从本段起点整段重下（覆盖已写部分）：中途断连时对端已发数据可能错位/缺失（如部分网络栈或 CDN 节点
         * 异常断开时），只按已收字节数从断点续写会把错位数据留在文件里且无法察觉；整段重下只多花一个分段的流量，确保数据完整。
         */
        private void fetchRange(String url, File file, long start, long end, AtomicLong done) throws Exception {
            Exception last = null;
            final int attempts = 5;
            for (int attempt = 0; attempt < attempts; attempt++) {
                checkCancelled();
                long pos = start;
                long wrote = 0;
                HttpURLConnection conn = null;
                boolean ok = false;
                try {
                    conn = open(url, "bytes=" + pos + "-" + end);
                    int code = conn.getResponseCode();
                    if (code != 206) throw new RangeUnsupported("服务器不支持分段续传");
                    String cr = null;
                    try {
                        cr = conn.getHeaderField("Content-Range");
                    } catch (Throwable ignored) {}
                    long[] pr = parseContentRange(cr);
                    if (pr != null && pr[0] != pos) throw new RangeUnsupported("服务器返回的分段范围不一致");
                    RandomAccessFile rf = new RandomAccessFile(file, "rw");
                    try {
                        rf.seek(pos);
                        InputStream in = conn.getInputStream();
                        try {
                            byte[] buf = new byte[64 * 1024];
                            while (pos <= end) {
                                checkCancelled();
                                int want = (int) Math.min(buf.length, end - pos + 1);
                                int n = in.read(buf, 0, want);
                                if (n < 0) break;
                                if (n == 0) continue;
                                rf.write(buf, 0, n);
                                pos += n;
                                wrote += n;
                                task.bytesDone = done.addAndGet(n);
                                progress(false);
                            }
                        } finally {
                            try {
                                in.close();
                            } catch (Throwable ignored) {}
                        }
                    } finally {
                        try {
                            rf.close();
                        } catch (Throwable ignored) {}
                    }
                    if (pos <= end) throw new IOException("连接中断");
                    ok = true;
                    return;
                } catch (Cancelled c) {
                    throw c;
                } catch (RangeUnsupported ru) {
                    if (wrote > 0) done.addAndGet(-wrote);
                    throw ru;
                } catch (Exception e) {
                    if (wrote > 0) done.addAndGet(-wrote);
                    if (cancelled) throw new Cancelled();
                    last = e;
                    if (attempt < attempts - 1) sleepQuiet(250L * (attempt + 1));
                } finally {
                    release(conn, ok);
                }
            }
            throw last == null ? new IOException("下载失败") : last;
        }

        // ------------------------------------------------------------ HLS (m3u8 → 单个 .ts / .mp4)

        private boolean isMaster(String text) {
            return text != null && text.contains("#EXT-X-STREAM-INF");
        }

        private Variant pickVariant(String text, String baseUrl) {
            Variant best = null;
            String[] lines = text.replace("\r", "").split("\n");
            Map<String, String> pending = null;
            for (String raw : lines) {
                String line = raw == null ? "" : raw.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("#")) {
                    String up = line.toUpperCase(Locale.ROOT);
                    if (up.startsWith("#EXT-X-STREAM-INF:")) {
                        pending = parseAttrs(line.substring(line.indexOf(':') + 1));
                    }
                    continue;
                }
                if (pending == null) continue;
                Variant v = new Variant();
                v.url = resolveUrl(baseUrl, line);
                try {
                    v.bandwidth = Long.parseLong(nz(pending.get("BANDWIDTH")).trim());
                } catch (Throwable ignored) {
                    v.bandwidth = 0;
                }
                String res = nz(pending.get("RESOLUTION"));
                int x = res.indexOf('x');
                if (x > 0) {
                    try {
                        v.area = Long.parseLong(res.substring(0, x).trim()) * Long.parseLong(res.substring(x + 1).trim());
                    } catch (Throwable ignored) {}
                }
                if (best == null || v.bandwidth > best.bandwidth || (v.bandwidth == best.bandwidth && v.area > best.area)) {
                    best = v;
                }
                pending = null;
            }
            return best;
        }

        private void downloadHls(File dir, String playlistUrl) throws Exception {
            String baseUrl = playlistUrl;
            String text = fetchText(baseUrl);
            for (int depth = 0; depth < 2 && isMaster(text); depth++) {
                Variant v = pickVariant(text, baseUrl);
                if (v == null || v.url == null || v.url.isEmpty()) throw new IOException("主播放列表中没有可用清晰度");
                baseUrl = v.url;
                text = fetchText(baseUrl);
            }
            List<Seg> segs = new ArrayList<>();
            String mapUri = null;
            String keyMethod = null;
            String keyUri = null;
            String keyIv = null;
            long mediaSeq = 0;
            long pendLen = -1;
            long pendOff = -1;
            long lastRangeNext = 0;
            long pendDurMs = 0;
            int group = 0;
            boolean discPending = false;
            String[] lines = text.replace("\r", "").split("\n");
            for (String raw : lines) {
                String line = raw == null ? "" : raw.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("#")) {
                    String up = line.toUpperCase(Locale.ROOT);
                    if (up.startsWith("#EXTINF:")) {
                        try {
                            String d = line.substring(line.indexOf(':') + 1);
                            int comma = d.indexOf(',');
                            if (comma >= 0) d = d.substring(0, comma);
                            double sec = Double.parseDouble(d.trim());
                            if (sec > 0) pendDurMs = Math.round(sec * 1000.0);
                        } catch (Throwable ignored) {}
                    } else if (up.equals("#EXT-X-DISCONTINUITY")) {
                        // 时间轴断层（插播广告等）：之后的分片另起一段；否则拼接进同一个 TS 会破坏时长与拖动
                        discPending = true;
                    } else if (up.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                        try {
                            mediaSeq = Long.parseLong(line.substring(line.indexOf(':') + 1).trim());
                        } catch (Throwable ignored) {}
                    } else if (up.startsWith("#EXT-X-KEY:")) {
                        Map<String, String> at = parseAttrs(line.substring(line.indexOf(':') + 1));
                        String method = at.get("METHOD");
                        method = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
                        if (method.isEmpty() || "NONE".equals(method)) {
                            keyMethod = null;
                            keyUri = null;
                            keyIv = null;
                        } else if ("AES-128".equals(method)) {
                            keyMethod = method;
                            String ku = nz(at.get("URI")).trim();
                            keyUri = ku.isEmpty() ? null : resolveUrl(baseUrl, ku);
                            keyIv = nz(at.get("IV")).trim();
                            if (keyUri == null) throw new IOException("加密播放列表缺少密钥地址");
                        } else {
                            throw new IOException("不支持的加密方式 " + method);
                        }
                    } else if (up.startsWith("#EXT-X-MAP:")) {
                        Map<String, String> at = parseAttrs(line.substring(line.indexOf(':') + 1));
                        String mu = nz(at.get("URI")).trim();
                        if (!mu.isEmpty()) mapUri = resolveUrl(baseUrl, mu);
                    } else if (up.startsWith("#EXT-X-BYTERANGE:")) {
                        String br = line.substring(line.indexOf(':') + 1).trim();
                        String[] p = br.split("@");
                        try {
                            pendLen = Long.parseLong(p[0].trim());
                        } catch (Throwable ignored) {
                            pendLen = -1;
                        }
                        if (p.length > 1) {
                            try {
                                pendOff = Long.parseLong(p[1].trim());
                            } catch (Throwable ignored) {
                                pendOff = -1;
                            }
                        } else {
                            pendOff = -1;
                        }
                    }
                    continue;
                }
                Seg s = new Seg();
                s.index = segs.size();
                s.seq = mediaSeq + s.index;
                if (discPending) {
                    // 只有已经下载过分片时才另起一组；播放列表开头多余的 #EXT-X-DISCONTINUITY 直接忽略
                    if (!segs.isEmpty()) group++;
                    discPending = false;
                }
                s.group = group;
                s.durMs = pendDurMs;
                pendDurMs = 0;
                s.url = resolveUrl(baseUrl, line);
                if (pendLen > 0) {
                    long start = pendOff >= 0 ? pendOff : lastRangeNext;
                    long end = start + pendLen - 1;
                    s.range = "bytes=" + start + "-" + end;
                    lastRangeNext = end + 1;
                    pendLen = -1;
                    pendOff = -1;
                }
                if (keyMethod != null) {
                    s.keyUri = keyUri;
                    s.keyIvHex = keyIv;
                }
                segs.add(s);
            }
            if (segs.isEmpty()) throw new IOException("播放列表中没有可下载的分片");
            final boolean fmp4 = mapUri != null;
            final String ext = fmp4 ? "mp4" : "ts";
            final int groupCount = group + 1;
            final int[] gStart = new int[groupCount];
            final int[] gEnd = new int[groupCount];
            final long[] gDur = new long[groupCount];
            for (Seg s : segs) {
                if (gEnd[s.group] == 0) gStart[s.group] = s.index;
                gEnd[s.group] = s.index + 1;
                gDur[s.group] += s.durMs;
            }
            task.unitsTotal = segs.size();
            task.unitsDone = 0;
            task.bytesDone = 0;
            task.bytesTotal = 0;
            bytesDone.set(0);
            progress(true);
            Log.w(TAG, "vod hls " + segs.size() + " segs, " + (fmp4 ? "fmp4" : "ts") + ", key=" + (keyMethod != null)
                    + ", workers=" + HLS_WORKERS + ", groups=" + groupCount);

            byte[] mapBytes = fmp4 ? fetchBytes(mapUri, MAX_MAP_BYTES, null) : null;
            ExecutorService segPool = Executors.newFixedThreadPool(HLS_WORKERS);
            final List<Future<Long>> inflight = new ArrayList<>();
            int submitNext = 0;
            int nextAppend = 0;
            byte[] copyBuf = new byte[128 * 1024];
            try {
                int initial = Math.min(segs.size(), HLS_WINDOW);
                for (; submitNext < initial; submitNext++) {
                    inflight.add(submitSeg(segPool, dir, segs.get(submitNext)));
                }
                for (int g = 0; g < groupCount; g++) {
                    checkCancelled();
                    File outFile = new File(dir, partFileName(g, groupCount, ext));
                    File part = new File(dir, outFile.getName() + ".part");
                    FileOutputStream fos = null;
                    BufferedOutputStream out = null;
                    try {
                        fos = new FileOutputStream(part, false);
                        out = new BufferedOutputStream(fos, 128 * 1024);
                        if (g == 0 && mapBytes != null) {
                            out.write(mapBytes);
                            task.bytesDone = bytesDone.addAndGet(mapBytes.length);
                        }
                        for (int i = gStart[g]; i < gEnd[g]; i++) {
                            checkCancelled();
                            Future<Long> f = inflight.remove(0);
                            long segLen;
                            try {
                                segLen = f.get();
                            } catch (CancellationException ce) {
                                throw new Cancelled();
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw new Cancelled();
                            } catch (ExecutionException ee) {
                                Throwable c = ee.getCause();
                                if (c instanceof Cancelled) throw (Cancelled) c;
                                if (c instanceof Exception) throw (Exception) c;
                                throw new IOException(c == null || c.getMessage() == null ? "分片下载失败" : c.getMessage());
                            }
                            checkCancelled();
                            if (segLen <= 0) throw new IOException("分片内容为空");
                            File segFile = segFile(dir, i);
                            FileInputStream fis = new FileInputStream(segFile);
                            try {
                                int n;
                                while ((n = fis.read(copyBuf)) != -1) {
                                    checkCancelled();
                                    if (n > 0) out.write(copyBuf, 0, n);
                                }
                            } finally {
                                try {
                                    fis.close();
                                } catch (Throwable ignored) {}
                            }
                            //noinspection ResultOfMethodCallIgnored
                            segFile.delete();
                            task.unitsDone = ++nextAppend;
                            progress(false);
                            if (submitNext < segs.size()) {
                                inflight.add(submitSeg(segPool, dir, segs.get(submitNext++)));
                            }
                        }
                        out.flush();
                        try {
                            fos.getFD().sync();
                        } catch (Throwable ignored) {}
                    } finally {
                        try {
                            if (out != null) out.close();
                        } catch (Throwable ignored) {}
                        try {
                            if (fos != null) fos.close();
                        } catch (Throwable ignored) {}
                    }
                    if (outFile.exists()) outFile.delete();
                    if (!part.renameTo(outFile)) throw new IOException("保存文件失败");
                }
                if (groupCount > 1) {
                    // 多段下载：写入分段索引（文件名 + 占位时长），播放时按顺序合并为一条连续时间轴
                    StringBuilder sb = new StringBuilder();
                    for (int g = 0; g < groupCount; g++) {
                        long dur = gDur[g] > 0 ? gDur[g] : 3000L * Math.max(1, gEnd[g] - gStart[g]);
                        sb.append(partFileName(g, groupCount, ext)).append('\t').append(dur).append('\n');
                    }
                    File idxTmp = new File(dir, PARTS_FILE + ".part");
                    writeTextFile(idxTmp, sb.toString());
                    File idxFile = new File(dir, PARTS_FILE);
                    if (idxFile.exists()) idxFile.delete();
                    if (!idxTmp.renameTo(idxFile)) throw new IOException("保存分段索引失败");
                }
            } finally {
                for (Future<Long> f : inflight) {
                    try {
                        f.cancel(true);
                    } catch (Throwable ignored) {}
                }
                try {
                    segPool.shutdownNow();
                } catch (Throwable ignored) {}
                disconnectAll();
                for (int i = 0; i < segs.size(); i++) {
                    File sf = segFile(dir, i);
                    if (sf.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        sf.delete();
                    }
                }
            }
            if (nextAppend < segs.size()) throw new IOException("下载未完成");
            task.filePath = new File(dir, partFileName(0, groupCount, ext)).getAbsolutePath();
        }

        /** 分段文件名：没有时间轴断层时仍是单个 video.ts / video.mp4；有断层时拆为 video.part01.ts、video.part02.ts… */
        private String partFileName(int groupIdx, int groupCount, String ext) {
            if (groupCount <= 1) return "video." + ext;
            return String.format(Locale.ROOT, "video.part%02d.%s", groupIdx + 1, ext);
        }

        private void writeTextFile(File f, String text) throws IOException {
            FileOutputStream fo = new FileOutputStream(f, false);
            try {
                fo.write(text.getBytes("UTF-8"));
                try {
                    fo.getFD().sync();
                } catch (Throwable ignored) {}
            } finally {
                try {
                    fo.close();
                } catch (Throwable ignored) {}
            }
        }

        /** 分片临时文件：先由工作线程流式写入各自文件，主线程再按分片顺序拼接到最终的 video.*.part。 */
        private File segFile(File dir, int index) {
            return new File(dir, String.format(Locale.ROOT, "video.seg%05d.part", index));
        }

        private Future<Long> submitSeg(ExecutorService segPool, final File dir, final Seg s) {
            return segPool.submit(new Callable<Long>() {
                @Override
                public Long call() throws Exception {
                    return fetchSegToFile(s, segFile(dir, s.index));
                }
            });
        }

        /** 下载单个 HLS 分片（必要时流式 AES-128 解密）到临时文件，返回解密后的字节数；失败自动重试。 */
        private long fetchSegToFile(Seg s, File outFile) throws Exception {
            Exception last = null;
            final int attempts = 3;
            for (int attempt = 0; attempt < attempts; attempt++) {
                checkCancelled();
                HttpURLConnection conn = null;
                boolean ok = false;
                long added = 0;
                try {
                    conn = open(s.url, s.range);
                    long expected = contentLength(conn);
                    Cipher cipher = null;
                    if (s.keyUri != null) {
                        byte[] key = getKey(s.keyUri);
                        byte[] iv = ivFor(s);
                        try {
                            cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
                        } catch (Throwable e) {
                            throw new IOException("分片解密失败");
                        }
                    }
                    long raw = 0;
                    long total = 0;
                    FileOutputStream fos = new FileOutputStream(outFile, false);
                    try {
                        InputStream in = conn.getInputStream();
                        try {
                            byte[] buf = new byte[64 * 1024];
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                checkCancelled();
                                if (n == 0) continue;
                                raw += n;
                                if (raw > MAX_SEGMENT_BYTES) throw new IOException("分片数据过大");
                                if (cipher != null) {
                                    byte[] dec = cipher.update(buf, 0, n);
                                    if (dec != null && dec.length > 0) {
                                        fos.write(dec);
                                        total += dec.length;
                                    }
                                } else {
                                    fos.write(buf, 0, n);
                                    total += n;
                                }
                                added += n;
                                task.bytesDone = bytesDone.addAndGet(n);
                                progress(false);
                            }
                            if (cipher != null) {
                                byte[] fin;
                                try {
                                    fin = cipher.doFinal();
                                } catch (Throwable e) {
                                    throw new IOException("分片解密失败");
                                }
                                if (fin != null && fin.length > 0) {
                                    fos.write(fin);
                                    total += fin.length;
                                }
                            }
                        } finally {
                            try {
                                in.close();
                            } catch (Throwable ignored) {}
                        }
                    } finally {
                        try {
                            fos.close();
                        } catch (Throwable ignored) {}
                    }
                    if (expected > 0 && raw < expected) throw new IOException("连接中断");
                    if (total <= 0) throw new IOException("分片内容为空");
                    ok = true;
                    return total;
                } catch (Cancelled c) {
                    throw c;
                } catch (Exception e) {
                    if (cancelled) throw new Cancelled();
                    last = e;
                    // 重试会重新下载该分片，回退已计入的进度避免重复统计
                    if (added != 0) {
                        task.bytesDone = bytesDone.addAndGet(-added);
                        added = 0;
                    }
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                    if (attempt < attempts - 1) sleepQuiet(350L * (attempt + 1));
                } finally {
                    release(conn, ok);
                }
            }
            throw last == null ? new IOException("分片下载失败") : last;
        }

        private byte[] getKey(String uri) throws Exception {
            synchronized (keys) {
                byte[] k = keys.get(uri);
                if (k != null) return k;
            }
            byte[] k = fetchBytes(uri, MAX_KEY_BYTES, null);
            if (k == null || k.length != 16) throw new IOException("解密密钥无效");
            synchronized (keys) {
                keys.put(uri, k);
            }
            return k;
        }

        private byte[] ivFor(Seg s) {
            byte[] iv = new byte[16];
            String hex = s.keyIvHex;
            if (hex != null && !hex.isEmpty()) {
                String h = hex.trim();
                if (h.startsWith("0x") || h.startsWith("0X")) h = h.substring(2);
                if (h.length() > 32) h = h.substring(h.length() - 32);
                if (h.length() >= 2) {
                    try {
                        StringBuilder sb = new StringBuilder();
                        for (int i = h.length(); i < 32; i++) sb.append('0');
                        sb.append(h);
                        String full = sb.toString();
                        boolean ok = true;
                        for (int i = 0; i < 16; i++) {
                            int hi = Character.digit(full.charAt(i * 2), 16);
                            int lo = Character.digit(full.charAt(i * 2 + 1), 16);
                            if (hi < 0 || lo < 0) {
                                ok = false;
                                break;
                            }
                            iv[i] = (byte) ((hi << 4) | lo);
                        }
                        if (ok) return iv;
                    } catch (Throwable ignored) {}
                }
            }
            long v = s.seq;
            for (int i = 15; i >= 8; i--) {
                iv[i] = (byte) (v & 0xffL);
                v >>>= 8;
            }
            return iv;
        }

        private String resolveUrl(String base, String rel) {
            String r = rel == null ? "" : rel.trim();
            try {
                return new URL(new URL(base), r).toString();
            } catch (Throwable t) {
                return r;
            }
        }
    }
}
