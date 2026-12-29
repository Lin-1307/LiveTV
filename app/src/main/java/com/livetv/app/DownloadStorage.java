package com.livetv.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 离线下载目录与存储权限工具。
 *
 * <p>默认目录：手机 / 电视内部存储公共 Download 目录下的「云视TV」文件夹（内部存储/Download/云视TV），
 * 方便用文件管理器或数据线直接拷出视频；也可在设置里改存到 U盘 / SD 卡（自动检测已挂载的可移动存储，
 * 保存在「&lt;U盘根目录&gt;/云视TV」），或通过系统文件夹选择器自定义目录。</p>
 *
 * <p>Android 11+ 直接写公共目录 / U盘 需要「所有文件访问权限」（MANAGE_EXTERNAL_STORAGE），
 * Android 10 及以下使用传统存储权限（WRITE_EXTERNAL_STORAGE）。</p>
 */
public final class DownloadStorage {
    /** Android 10 及以下申请 WRITE_EXTERNAL_STORAGE 的请求码。 */
    public static final int REQ_STORAGE_PERM = 0x5757;
    /** 在下载根目录下创建的子文件夹名（Download / U盘 根目录下都使用该名称）。 */
    public static final String DEFAULT_SUBDIR = "云视TV";

    private DownloadStorage() {}

    /** 检测到的一个可移动存储（U盘 / SD 卡）；下载保存在 {@code <root>/云视TV}。 */
    public static final class Volume {
        /** 类型名：「U盘」/「存储卡」。 */
        public final String type;
        /** 系统给出的存储描述（可能为空）。 */
        public final String desc;
        /** 展示名，如「U盘 · SanDisk」（过长会截断）。 */
        public final String label;
        /** 挂载根目录，如 /storage/1A2B-3C4D。 */
        public final File root;
        /** 该存储上的下载目录：<root>/云视TV。 */
        public final File dir;
        /** 是否已挂载可用。 */
        public final boolean mounted;

        Volume(String type, String desc, String label, File root, File dir, boolean mounted) {
            this.type = type;
            this.desc = desc;
            this.label = label;
            this.root = root;
            this.dir = dir;
            this.mounted = mounted;
        }
    }

    /** 当前设置的下载根目录（不保证已创建或可写）；所选 U盘 / 存储卡已拔出时回退到默认 Download 目录。 */
    public static File currentDir(Context c) {
        Context app = c.getApplicationContext();
        PlaybackPrefs p = new PlaybackPrefs(app);
        if (p.getDownloadDirMode() == PlaybackPrefs.DOWNLOAD_DIR_CUSTOM) {
            String custom = p.getCustomDownloadDir();
            if (custom != null && !custom.trim().isEmpty()) {
                File f = new File(custom.trim());
                if (!isDetachedExternal(f)) return f;
            }
        }
        File pub = publicDir();
        return pub != null ? pub : appDir(app);
    }

    /** 设置里选的是外接存储（U盘 / 存储卡）目录，但该卷当前未挂载（已拔出）。 */
    public static boolean selectedExternalMissing(Context c) {
        Context app = c.getApplicationContext();
        PlaybackPrefs p = new PlaybackPrefs(app);
        if (p.getDownloadDirMode() != PlaybackPrefs.DOWNLOAD_DIR_CUSTOM) return false;
        String custom = p.getCustomDownloadDir();
        if (custom == null || custom.trim().isEmpty()) return false;
        return isDetachedExternal(new File(custom.trim()));
    }

    /** 路径是否位于 /storage/&lt;卷&gt;/... 且该卷目录当前不存在（外接存储已移除）。 */
    public static boolean isDetachedExternal(File f) {
        if (f == null) return false;
        try {
            String p = f.getCanonicalPath();
            String prefix = "/storage/";
            if (!p.startsWith(prefix)) return false;
            String rest = p.substring(prefix.length());
            int slash = rest.indexOf('/');
            String vol = slash < 0 ? rest : rest.substring(0, slash);
            if (vol.isEmpty() || "emulated".equals(vol) || "self".equals(vol)) return false;
            return !new File(prefix + vol).isDirectory();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 手机 / 电视内部存储公共 Download 目录下的「云视TV」文件夹。 */
    public static File publicDir() {
        try {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dl != null) return new File(dl, DEFAULT_SUBDIR);
        } catch (Throwable ignored) {}
        return null;
    }

    /** 应用专属目录（v1.0.30 及更早版本的默认下载目录，仅用于兼容旧下载任务的迁移 / 清理）。 */
    public static File appDir(Context c) {
        Context app = c.getApplicationContext();
        File base = null;
        try {
            base = app.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        } catch (Throwable ignored) {}
        if (base == null) base = new File(app.getFilesDir(), "movies");
        return new File(base, "downloads");
    }

    /** 该目录是否位于应用专属存储内（无需额外授权，仅旧下载任务使用）。 */
    public static boolean isAppPrivate(Context c, File dir) {
        if (dir == null) return true;
        try {
            String p = dir.getCanonicalPath();
            Context app = c.getApplicationContext();
            File[] roots = new File[]{
                    app.getExternalFilesDir(null),
                    app.getFilesDir(),
                    app.getCacheDir(),
                    app.getExternalCacheDir()
            };
            for (File root : roots) {
                if (root == null) continue;
                String r = root.getCanonicalPath();
                if (p.equals(r) || p.startsWith(r + File.separator)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // ================================================================ removable volumes (U盘 / SD 卡)

    /** 列出当前设备上检测到的可移动存储（U盘 / SD 卡），已挂载的排在前面。 */
    public static List<Volume> removableVolumes(Context c) {
        List<Volume> out = new ArrayList<>();
        Context app = c.getApplicationContext();
        String primary = null;
        try {
            primary = canonical(Environment.getExternalStorageDirectory());
        } catch (Throwable ignored) {}

        // 1) StorageManager（Android 7.0+）：读取系统登记的可移动卷、描述与挂载状态
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                StorageManager sm = (StorageManager) app.getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    List<StorageVolume> list = sm.getStorageVolumes();
                    if (list != null) {
                        for (StorageVolume v : list) {
                            if (v == null) continue;
                            try {
                                if (v.isPrimary() || !v.isRemovable()) continue;
                            } catch (Throwable t) {
                                continue;
                            }
                            String state = null;
                            try {
                                state = v.getState();
                            } catch (Throwable ignored) {}
                            boolean mounted = state == null || Environment.MEDIA_MOUNTED.equals(state);
                            File root = volumeRoot(v);
                            if (root == null) continue;
                            String rp = canonical(root);
                            if (primary != null && primary.equals(rp)) continue;
                            String desc = "";
                            try {
                                String d = v.getDescription(app);
                                desc = d == null ? "" : d.trim();
                            } catch (Throwable ignored) {}
                            String type = typeOf(desc, rp);
                            String label = makeLabel(type, desc);
                            addVolume(out, new Volume(type, desc, label, root,
                                    new File(root, DEFAULT_SUBDIR), mounted), primary);
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 2) 兜底扫描常见外接存储挂载点（部分电视盒子 / Android 10 及以下不会把 U盘 暴露给 StorageManager）
        try {
            File storage = new File("/storage");
            File[] kids = storage.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (k == null || !k.isDirectory()) continue;
                    String n = k.getName();
                    if (n == null || n.isEmpty() || n.startsWith(".")) continue;
                    if ("emulated".equals(n) || "self".equals(n) || n.startsWith("enc_emu")) continue;
                    String rp = canonical(k);
                    if (primary != null && primary.equals(rp)) continue;
                    String type = typeOf("", rp);
                    addVolume(out, new Volume(type, "", makeLabel(type, ""), k,
                            new File(k, DEFAULT_SUBDIR), true), primary);
                }
            }
        } catch (Throwable ignored) {}
        try {
            File mnt = new File("/mnt");
            File[] kids = mnt.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (k == null || !k.isDirectory()) continue;
                    String n = k.getName();
                    if (n == null || n.isEmpty() || n.startsWith(".")) continue;
                    String lower = n.toLowerCase(Locale.ROOT);
                    boolean usb = lower.equals("usb") || lower.startsWith("usbdisk") || lower.startsWith("udisk")
                            || lower.startsWith("usbhost") || lower.startsWith("usb_storage")
                            || lower.matches("sd[a-z]\\d*");
                    boolean card = lower.equals("extsd") || lower.equals("extsd1") || lower.equals("external_sd")
                            || lower.equals("ext_sd") || lower.equals("extsdcard") || lower.equals("sdcard")
                            || lower.matches("sdcard[1-9]\\d*") || lower.equals("ext_sdcard");
                    if (!usb && !card) continue;
                    if (!k.canRead() || !k.canWrite()) continue;
                    String rp = canonical(k);
                    if (primary != null && primary.equals(rp)) continue;
                    String type = usb ? "U盘" : "存储卡";
                    addVolume(out, new Volume(type, "", makeLabel(type, ""), k,
                            new File(k, DEFAULT_SUBDIR), true), primary);
                }
            }
        } catch (Throwable ignored) {}
        try {
            File mr = new File("/mnt/media_rw");
            File[] kids = mr.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (k == null || !k.isDirectory()) continue;
                    String n = k.getName();
                    if (n == null || n.isEmpty() || n.startsWith(".")) continue;
                    if (!k.canRead()) continue;
                    String rp = canonical(k);
                    if (primary != null && primary.equals(rp)) continue;
                    String type = typeOf("", rp);
                    addVolume(out, new Volume(type, "", makeLabel(type, ""), k,
                            new File(k, DEFAULT_SUBDIR), true), primary);
                }
            }
        } catch (Throwable ignored) {}

        // 已挂载的排前面
        try {
            java.util.Collections.sort(out, new java.util.Comparator<Volume>() {
                @Override
                public int compare(Volume a, Volume b) {
                    if (a.mounted != b.mounted) return a.mounted ? -1 : 1;
                    return 0;
                }
            });
        } catch (Throwable ignored) {}
        return out;
    }

    /** 找到包含该路径的可移动存储（U盘 / 存储卡）；不在其上返回 null。 */
    public static Volume volumeForPath(Context c, File f) {
        if (f == null) return null;
        String p = canonical(f);
        for (Volume v : removableVolumes(c)) {
            String r = canonical(v.root);
            if (p.equals(r) || p.startsWith(r + File.separator)) return v;
        }
        return null;
    }

    /** 该路径与指定路径是否指向同一个目录。 */
    public static boolean sameDir(File dir, String path) {
        if (dir == null || path == null || path.trim().isEmpty()) return false;
        return canonical(dir).equals(canonical(new File(path.trim())));
    }

    private static void addVolume(List<Volume> out, Volume v, String primary) {
        String rp = canonical(v.root);
        if (primary != null && primary.equals(rp)) return;
        for (int i = 0; i < out.size(); i++) {
            Volume old = out.get(i);
            if (canonical(old.root).equals(rp)) {
                if (v.mounted && !old.mounted) out.set(i, v);
                return;
            }
        }
        out.add(v);
    }

    private static File volumeRoot(StorageVolume v) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                File d = v.getDirectory();
                if (d != null && d.isDirectory()) return d;
            } catch (Throwable ignored) {}
        }
        try {
            String uuid = v.getUuid();
            if (uuid != null && !uuid.isEmpty()) {
                File f = new File("/storage/" + uuid);
                if (f.isDirectory()) return f;
            }
        } catch (Throwable ignored) {}
        try {
            // 部分 Android 7~10 设备：隐藏方法 getPath() 返回挂载路径
            java.lang.reflect.Method m = StorageVolume.class.getMethod("getPath");
            Object p = m.invoke(v);
            if (p instanceof String && !((String) p).isEmpty()) {
                File f = new File((String) p);
                if (f.isDirectory()) return f;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String typeOf(String desc, String path) {
        String s = ((desc == null ? "" : desc) + " " + (path == null ? "" : path)).toLowerCase(Locale.ROOT);
        if (s.contains("usb") || s.contains("u盘") || s.contains("udisk") || s.contains("usbhost")
                || s.contains("sda") || s.contains("sdb") || s.contains("sdc") || s.contains("sdd")) {
            return "U盘";
        }
        if (s.contains("存储卡") || s.contains("memory card") || s.contains("tf卡") || s.contains("tf card")
                || s.contains("extsd") || s.contains("ext_sd") || s.contains("ext_sdcard") || s.contains("external_sd")
                || s.contains("extsdcard") || s.contains("sdcard") || s.contains("sd 卡") || s.contains("sd卡")
                || s.contains("sd card")) {
            return "存储卡";
        }
        return "U盘";
    }

    private static String makeLabel(String type, String desc) {
        String d = desc == null ? "" : desc.trim();
        String label = type;
        if (!d.isEmpty()) {
            String low = d.toLowerCase(Locale.ROOT);
            boolean same = d.equals(type) || low.equals("usb") || low.equals("usb drive") || low.equals("usb 驱动器")
                    || low.equals("u盘") || low.equals("sd card") || low.equals("sd 卡") || low.equals("sd卡")
                    || low.equals("存储卡") || low.equals("外部存储");
            if (!same) label = type + " · " + d;
        }
        if (label.length() > 16) label = label.substring(0, 15) + "…";
        return label;
    }

    /** 存储设备可用空间（字节）；失败返回 -1。 */
    public static long freeBytes(File root) {
        if (root == null) return -1L;
        try {
            StatFs fs = new StatFs(root.getAbsolutePath());
            return fs.getAvailableBytes();
        } catch (Throwable t) {
            return -1L;
        }
    }

    /** 把字节数格式化成 GB / MB 短文本。 */
    public static String formatSize(long bytes) {
        if (bytes <= 0) return "";
        double gb = bytes / 1073741824.0;
        if (gb >= 1.0) return String.format(Locale.ROOT, "%.1f GB", gb);
        double mb = bytes / 1048576.0;
        if (mb >= 1.0) return String.format(Locale.ROOT, "%.0f MB", mb);
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
    }

    /** 是否有权限读写该目录（Android 11+ 公共目录 / U盘 需要「所有文件访问权限」）。 */
    public static boolean hasWriteAccess(Context c, File dir) {
        if (dir == null) return false;
        if (isAppPrivate(c, dir)) return true;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return Environment.isExternalStorageManager();
            } catch (Throwable t) {
                return false;
            }
        }
        return ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 拉起授权：Android 11+ 打开「所有文件访问权限」设置页，低版本申请存储权限。 */
    public static void requestAccess(Activity a) {
        if (a == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
                return;
            } catch (Throwable ignored) {}
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                return;
            } catch (Throwable ignored) {}
        }
        try {
            ActivityCompat.requestPermissions(a, new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_PERM);
        } catch (Throwable ignored) {}
    }

    /** 实际创建目录并写一个探针文件，确认当前确实可写。 */
    public static boolean ensureWritable(File dir) {
        if (dir == null) return false;
        try {
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) return false;
            if (!dir.isDirectory()) return false;
            File probe = new File(dir, ".livetv_write_test_" + System.nanoTime());
            FileOutputStream fos = new FileOutputStream(probe);
            try {
                fos.write(1);
            } finally {
                try {
                    fos.close();
                } catch (Throwable ignored) {}
            }
            probe.delete();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 设置 / 下载栏目里展示的简短路径：/storage/emulated/0 显示为「内部存储」；
     * U盘 / 存储卡上的目录显示为「U盘 · SanDisk/云视TV」这样的可读路径；已拔出的外接存储给出提示。
     */
    public static String displayPath(Context c, File dir) {
        if (dir == null) return "";
        String p = canonical(dir);
        String primary = null;
        try {
            primary = canonical(Environment.getExternalStorageDirectory());
            if (p.equals(primary)) return "内部存储";
            if (p.startsWith(primary + File.separator)) return "内部存储" + p.substring(primary.length());
        } catch (Throwable ignored) {}
        for (Volume v : removableVolumes(c)) {
            String r = canonical(v.root);
            if (p.equals(r)) return v.label;
            if (p.startsWith(r + File.separator)) return v.label + p.substring(r.length());
        }
        String prefix = "/storage/";
        if (p.startsWith(prefix)) {
            String rest = p.substring(prefix.length());
            int slash = rest.indexOf('/');
            String vol = slash < 0 ? rest : rest.substring(0, slash);
            if (!vol.isEmpty() && !"emulated".equals(vol) && !"self".equals(vol)) {
                String tail = slash < 0 ? "" : rest.substring(slash);
                return "外接存储（U盘）/云视TV";
            }
        }
        return p;
    }

    /** 当前下载目录名称：手机 Download / U盘（或 存储卡）/ 自定义目录。 */
    public static String modeName(Context c) {
        PlaybackPrefs p = new PlaybackPrefs(c);
        if (p.getDownloadDirMode() == PlaybackPrefs.DOWNLOAD_DIR_CUSTOM) {
            String custom = p.getCustomDownloadDir();
            if (custom != null && !custom.trim().isEmpty()) {
                File f = new File(custom.trim());
                Volume v = volumeForPath(c, f);
                if (v != null) return v.label;
                if (isDetachedExternal(f)) return "外接存储（未连接）";
            }
            return "自定义目录";
        }
        return "手机 Download";
    }

    /**
     * 把系统文件夹选择器（ACTION_OPEN_DOCUMENT_TREE）返回的 tree Uri 映射为本机文件路径。
     * 只接受本机存储（主存储 / SD 卡 / U盘）的 externalstorage 文档，其他网盘 / 虚拟目录返回 null。
     */
    public static String treeUriToPath(Uri tree) {
        if (tree == null) return null;
        try {
            String auth = tree.getAuthority() == null ? "" : tree.getAuthority();
            if (!auth.contains("externalstorage")) return null;
            String docId = DocumentsContract.getTreeDocumentId(tree);
            if (docId == null) return null;
            int colon = docId.indexOf(':');
            if (colon < 0) return null;
            String vol = docId.substring(0, colon);
            String rel = docId.substring(colon + 1);
            if (vol.isEmpty() || "home".equalsIgnoreCase(vol)) return null;
            if (rel.contains("..")) return null;
            File base;
            if ("primary".equalsIgnoreCase(vol)) base = Environment.getExternalStorageDirectory();
            else base = new File("/storage/" + vol);
            if (base == null || !base.isDirectory()) return null;
            File out = rel.isEmpty() ? base : new File(base, rel);
            return out.getAbsolutePath();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 从 View 的 Context 链里找宿主 Activity。 */
    public static Activity findActivity(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            Context base = ((ContextWrapper) c).getBaseContext();
            if (base == null || base == c) break;
            c = base;
        }
        return null;
    }

    private static String canonical(File f) {
        if (f == null) return "";
        try {
            return f.getCanonicalPath();
        } catch (Throwable t) {
            return f.getAbsolutePath();
        }
    }
}
