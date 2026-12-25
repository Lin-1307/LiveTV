package com.livetv.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny asynchronous poster loader: memory LRU + on-disk cache, no third-party library. */
public final class PosterLoader {
    private PosterLoader() {}

    private static final LruCache<String, Bitmap> MEM =
            new LruCache<String, Bitmap>(14 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return Math.max(1, value.getByteCount() / 1024);
                }
            };
    private static final Set<String> FAILED = Collections.synchronizedSet(new HashSet<String>());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(6);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context appCtx;

    public static void init(Context c) {
        if (appCtx == null) appCtx = c.getApplicationContext();
    }

    public static void clearMemory() {
        MEM.evictAll();
        FAILED.clear();
    }

    public static void load(ImageView view, String url) {
        String u = url == null ? "" : url.trim();
        view.setTag(u);
        view.setImageDrawable(null);
        if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) return;
        Bitmap cached = MEM.get(u);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        if (FAILED.contains(u)) return;
        final WeakReference<ImageView> ref = new WeakReference<>(view);
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bm = readDisk(u);
                if (bm == null) {
                    bm = download(u);
                    if (bm != null) writeDisk(u, bm);
                }
                if (bm == null) {
                    FAILED.add(u);
                    return;
                }
                final Bitmap out = bm;
                MEM.put(u, out);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        ImageView iv = ref.get();
                        if (iv != null && u.equals(iv.getTag())) iv.setImageBitmap(out);
                    }
                });
            }
        });
    }

    private static Bitmap download(String u) {
        HttpURLConnection conn = null;
        boolean reusable = false;
        try {
            URL url = new URL(u.replace(" ", "%20"));
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", VodApi.UA);
            conn.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream(32768);
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 10 * 1024 * 1024) break;
                bos.write(buf, 0, n);
            }
            in.close();
            reusable = total <= 10 * 1024 * 1024;
            byte[] data = bos.toByteArray();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxSide / sample > 720) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable t) {
            return null;
        } finally {
            // 成功读完并关闭输入流后不断开连接，让系统连接池复用 keep-alive 连接加载后续海报
            if (conn != null && !reusable) conn.disconnect();
        }
    }

    private static File cacheFile(String url) {
        if (appCtx == null) return null;
        try {
            File dir = new File(appCtx.getCacheDir(), "posters");
            if (!dir.exists() && !dir.mkdirs()) return null;
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(url.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return new File(dir, sb.toString());
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap readDisk(String url) {
        File f = cacheFile(url);
        if (f == null || !f.isFile() || f.length() == 0) return null;
        try {
            byte[] data = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n <= 0) break;
                off += n;
            }
            in.close();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(data, 0, off, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeDisk(String url, Bitmap bm) {
        File f = cacheFile(url);
        if (f == null) return;
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            bm.compress(Bitmap.CompressFormat.JPEG, 82, out);
        } catch (Throwable ignored) {
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
        }
    }
}
