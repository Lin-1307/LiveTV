package com.livetv.app;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Minimal MacCMS JSON API client for the 影视 tab (ac=list / ac=videolist).
 * Pure HttpURLConnection + org.json so the app needs no extra libraries.
 */
public final class VodApi {
    private static final String TAG = "LiveTV";
    public static final String UA =
            "Mozilla/5.0 (Linux; Android 9; HQH2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    // ---- 网络层短时缓存（内存 LRU + TTL）：减少重复分页 / 详情 / 检索请求，弱网 / 慢源下立即出结果
    private static final NetCache<String, Object> PAGE_CACHE = new NetCache<>(96);
    private static final NetCache<String, Object> CLASS_CACHE = new NetCache<>(48);
    private static final NetCache<String, Object> DETAIL_CACHE = new NetCache<>(96);
    private static final NetCache<String, Object> SEARCH_CACHE = new NetCache<>(160);
    private static final Object NEGATIVE = new Object();
    private static final long PAGE_TTL_MS = 60_000L;
    private static final long CLASS_TTL_MS = 10 * 60_000L;
    private static final long DETAIL_TTL_MS = 10 * 60_000L;
    private static final long SEARCH_TTL_MS = 5 * 60_000L;
    private static final long SEARCH_FAIL_TTL_MS = 15_000L;

    private VodApi() {}

    /** 清空分页 / 分类缓存（用户主动刷新采集源时调用，保证拿到最新数据）。 */
    public static void clearPageCache() {
        PAGE_CACHE.clear();
        CLASS_CACHE.clear();
    }

    /** 清空全部缓存（刷新采集源配置 / 切换源列表时调用）。 */
    public static void clearAllCaches() {
        PAGE_CACHE.clear();
        CLASS_CACHE.clear();
        DETAIL_CACHE.clear();
        SEARCH_CACHE.clear();
    }

    public static class VodClass {
        public final String id;
        public final String name;
        public final String pid;

        VodClass(String id, String name, String pid) {
            this.id = id;
            this.name = name;
            this.pid = pid;
        }
    }

    public static class Page {
        public final List<VodItem> items = new ArrayList<>();
        public final List<VodClass> classes = new ArrayList<>();
        public int page = 1;
        public int pageCount = 1;
    }

    // ------------------------------------------------------------------ HTTP

    public static String httpGet(String url, int connectMs, int readMs) throws IOException {
        String current = url;
        for (int redirect = 0; redirect < 5; redirect++) {
            HttpURLConnection conn = null;
            boolean reusable = false;
            try {
                URL u = new URL(current);
                conn = (HttpURLConnection) u.openConnection();
                conn.setConnectTimeout(connectMs);
                conn.setReadTimeout(readMs);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                // 传输层优化：不设置 Connection: close，成功读取并关闭输入流后保留连接给系统 HTTP 连接池复用
                // （HTTP/1.1 keep-alive）；不显式覆盖 Accept-Encoding，由 Android 透明处理 gzip 压缩响应。
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IOException("HTTP " + code + " 无跳转地址");
                    current = new URL(u, loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    drainQuietly(conn.getErrorStream());
                    throw new IOException("HTTP " + code);
                }
                InputStream in = conn.getInputStream();
                String enc = conn.getContentEncoding();
                if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
                    in = new java.util.zip.GZIPInputStream(in);
                }
                byte[] raw = readAll(in, MAX_BYTES);
                reusable = true;
                return decode(raw, conn.getContentType());
            } finally {
                if (conn != null) {
                    if (reusable) {
                        // 仅关闭流、不断开底层 socket，让 OkHttp/HttpURLConnection 连接池复用这条 keep-alive 连接
                        try { conn.getInputStream().close(); } catch (Throwable ignored) {}
                    } else {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            }
        }
        throw new IOException("重定向次数过多");
    }

    /** 把错误响应体读空并关闭，避免占用 / 泄露连接；最多读取 8KB。 */
    private static void drainQuietly(InputStream in) {
        if (in == null) return;
        try {
            byte[] buf = new byte[1024];
            int total = 0;
            while (total < 8192) {
                int n = in.read(buf);
                if (n <= 0) break;
                total += n;
            }
        } catch (Throwable ignored) {
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > max) throw new IOException("响应内容过大");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String decode(byte[] raw, String contentType) {
        String ct = contentType == null ? "" : contentType.toLowerCase();
        if (ct.contains("gb2312") || ct.contains("gbk") || ct.contains("gb18030")) {
            return new String(raw, Charset.forName("GB18030"));
        }
        try {
            CharsetDecoder dec = Charset.forName("UTF-8").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return dec.decode(ByteBuffer.wrap(raw)).toString();
        } catch (Exception e) {
            return new String(raw, Charset.forName("GB18030"));
        }
    }

    /** Parses lenient JSON: strips BOM and any junk before the first '{'. */
    public static JSONObject parseJson(String body) throws Exception {
        if (body == null) throw new IOException("空响应");
        String s = body;
        if (s.length() > 0 && s.charAt(0) == '\ufeff') s = s.substring(1);
        int i = s.indexOf('{');
        int j = s.lastIndexOf('}');
        if (i < 0 || j <= i) throw new IOException("响应不是 JSON");
        return new JSONObject(s.substring(i, j + 1));
    }

    // ------------------------------------------------------------------ parsing

    private static String opt(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.has(k) || o.isNull(k)) continue;
            Object v = o.opt(k);
            if (v == null) continue;
            String s = String.valueOf(v).trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
        }
        return "";
    }

    private static List<VodClass> parseClasses(JSONObject d) {
        List<VodClass> out = new ArrayList<>();
        Object cls = d.opt("class");
        JSONArray arr = null;
        if (cls instanceof JSONArray) arr = (JSONArray) cls;
        else if (cls instanceof JSONObject) {
            JSONObject co = (JSONObject) cls;
            JSONArray names = co.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    Object v = co.opt(names.optString(i));
                    if (v instanceof JSONObject) out.add(parseClass((JSONObject) v));
                }
            }
        }
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(parseClass(o));
            }
        }
        return out;
    }

    private static VodClass parseClass(JSONObject o) {
        String id = opt(o, "type_id", "id");
        String name = VodItem.cleanText(opt(o, "type_name", "name"));
        String pid = opt(o, "type_pid", "pid");
        return new VodClass(id, name, pid);
    }

    private static void fillItem(JSONObject it, VodItem v) {
        v.vodId = opt(it, "vod_id", "id");
        v.name = VodItem.cleanText(opt(it, "vod_name", "name", "title"));
        v.pic = opt(it, "vod_pic", "pic", "cover");
        v.remarks = VodItem.cleanText(opt(it, "vod_remarks", "note", "remarks"));
        v.year = VodItem.cleanText(opt(it, "vod_year", "year"));
        v.area = VodItem.cleanText(opt(it, "vod_area", "area"));
        v.typeName = VodItem.cleanText(opt(it, "vod_type_name", "type_name", "vod_class", "type"));
        v.actors = VodItem.cleanText(opt(it, "vod_actor", "actor", "actors"));
        v.director = VodItem.cleanText(opt(it, "vod_director", "director"));
        v.content = opt(it, "vod_content", "des", "content", "description");
        v.lang = VodItem.cleanText(opt(it, "vod_lang", "lang"));
        v.score = VodItem.cleanText(opt(it, "vod_score", "score"));
        v.playFrom = opt(it, "vod_play_from", "play_from");
        v.playUrl = opt(it, "vod_play_url", "play_url");
        v.parseGroups();
    }

    private static Page parsePage(JSONObject d) {
        Page p = new Page();
        p.page = safeInt(opt(d, "page"), 1);
        p.pageCount = safeInt(opt(d, "pagecount"), 1);
        JSONArray list = d.optJSONArray("list");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject it = list.optJSONObject(i);
                if (it == null) continue;
                VodItem v = new VodItem();
                fillItem(it, v);
                if (!v.name.isEmpty()) p.items.add(v);
            }
        }
        p.classes.addAll(parseClasses(d));
        return p;
    }

    private static int safeInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    // ------------------------------------------------------------------ API calls

    /** ac=videolist: one page of videos, optionally filtered by type id and/or keyword. */
    public static Page fetchPage(VodSource src, String typeId, int page, String keyword) throws Exception {
        final String ck = src.key + "|" + (typeId == null ? "" : typeId) + "|" + page + "|"
                + (keyword == null ? "" : keyword.trim());
        Object hit = PAGE_CACHE.get(ck);
        if (hit instanceof Page) {
            Log.w(TAG, "vod page " + src.key + " t=" + typeId + " pg=" + page + " (cache)");
            return (Page) hit;
        }
        List<String> kv = new ArrayList<>();
        kv.add("pg"); kv.add(String.valueOf(Math.max(1, page)));
        if (typeId != null && !typeId.isEmpty()) { kv.add("t"); kv.add(typeId); }
        if (keyword != null && !keyword.trim().isEmpty()) { kv.add("wd"); kv.add(keyword.trim()); }
        String url = src.buildUrl("videolist", kv.toArray(new String[0]));
        long t0 = System.currentTimeMillis();
        String body = httpGet(url, 6500, 9000);
        JSONObject d = parseJson(body);
        Page p = parsePage(d);
        if (p.pageCount < 1) p.pageCount = 1;
        PAGE_CACHE.put(ck, p, PAGE_TTL_MS);
        Log.w(TAG, "vod page " + src.key + " t=" + typeId + " pg=" + page + " wd=" + keyword
                + " → items=" + p.items.size() + " pages=" + p.pageCount + " " + (System.currentTimeMillis() - t0) + "ms");
        return p;
    }

    /** ac=list: category list. */
    public static List<VodClass> fetchClasses(VodSource src) throws Exception {
        Object hit = CLASS_CACHE.get(src.key);
        if (hit instanceof List) {
            @SuppressWarnings("unchecked")
            List<VodClass> cached = (List<VodClass>) hit;
            return cached;
        }
        String url = src.buildUrl("list");
        String body = httpGet(url, 6000, 8000);
        JSONObject d = parseJson(body);
        List<VodClass> out = parseClasses(d);
        CLASS_CACHE.put(src.key, new ArrayList<>(out), CLASS_TTL_MS);
        Log.w(TAG, "vod classes " + src.key + " → " + out.size());
        return out;
    }

    /** Detail for one vod id; tries ac=videolist&ids and falls back to ac=detail&ids. */
    public static VodItem fetchDetail(VodSource src, String vodId) throws Exception {
        final String dk = src.key + "|" + vodId;
        Object hit = DETAIL_CACHE.get(dk);
        if (hit instanceof VodItem) {
            Log.w(TAG, "vod detail " + src.key + " id=" + vodId + " (cache)");
            return (VodItem) hit;
        }
        Exception last = null;
        String[] acs = {"videolist", "detail"};
        for (String ac : acs) {
            try {
                String url = src.buildUrl(ac, "ids", vodId);
                String body = httpGet(url, 6500, 9000);
                JSONObject d = parseJson(body);
                JSONArray list = d.optJSONArray("list");
                if (list != null && list.length() > 0) {
                    JSONObject it = list.optJSONObject(0);
                    if (it != null) {
                        VodItem v = new VodItem();
                        fillItem(it, v);
                        if (!v.name.isEmpty()) {
                            v.sourceKey = src.key;
                            v.sourceName = src.name;
                            if (v.groups.isEmpty()) v.parseGroups();
                            DETAIL_CACHE.put(dk, v, DETAIL_TTL_MS);
                            Log.w(TAG, "vod detail " + src.key + " id=" + vodId + " name=" + v.name
                                    + " groups=" + v.groups.size() + " eps=" + (v.bestGroup() == null ? 0 : v.bestGroup().eps.size()));
                            return v;
                        }
                    }
                }
                last = new IOException("详情为空");
            } catch (Exception e) {
                last = e;
            }
        }
        throw last == null ? new IOException("详情获取失败") : last;
    }

    /** Some feeds (淘片) answer in 15–25s; give them longer timeouts instead of marking them dead. */
    public static boolean isSlowHost(VodSource src) {
        if (src == null) return false;
        String h = src.host().toLowerCase(Locale.ROOT);
        return h.contains("taopian");
    }

    /** How long callers should wait for probe(src) before giving up on it. */
    public static int probeWaitSeconds(VodSource src) {
        return isSlowHost(src) ? 48 : 12;
    }

    /** Quick reachability check for a newly discovered candidate site. */
    public static boolean probe(VodSource src) {
        try {
            boolean slow = isSlowHost(src);
            String body = httpGet(src.buildUrl("videolist", "pg", "1"),
                    slow ? 6000 : 3500, slow ? 32000 : 5000);
            Page p = parsePage(parseJson(body));
            return !p.items.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Keyword search on one source (first page only). */
    public static List<VodItem> search(VodSource src, String keyword, int connectMs, int readMs) throws Exception {
        List<VodItem> out = new ArrayList<>();
        for (VodItem v : searchPage(src, keyword, 1, connectMs, readMs).items) {
            out.add(v);
            if (out.size() >= 20) break;
        }
        return out;
    }

    /**
     * Keyword search on one source at a given page. MacCMS returns the full paging info
     * (page / pageCount), which lets callers walk further pages when a keyword matches lots of
     * titles (e.g. pinyin-initial queries such as "lldq" → 流浪地球).
     */
    public static Page searchPage(VodSource src, String keyword, int page, int connectMs, int readMs) throws Exception {
        final String kw = keyword == null ? "" : keyword.trim();
        final String ck = src.key + "|" + kw + "|" + page;
        Object hit = SEARCH_CACHE.get(ck);
        if (hit instanceof Page) return (Page) hit;
        if (hit == NEGATIVE) throw new IOException("检索失败");
        try {
            String url = src.buildUrl("videolist", "wd", kw, "pg", String.valueOf(Math.max(1, page)));
            String body = httpGet(url, connectMs, readMs);
            JSONObject d = parseJson(body);
            Page p = parsePage(d);
            if (p.pageCount < 1) p.pageCount = 1;
            for (VodItem v : p.items) {
                v.sourceKey = src.key;
                v.sourceName = src.name;
            }
            int n = p.items.size();
            if (n > 0) {
                Log.w(TAG, "vod search " + src.key + " wd=" + kw + " pg=" + page + " → items=" + n
                        + " pages=" + p.pageCount);
            }
            SEARCH_CACHE.put(ck, p, SEARCH_TTL_MS);
            return p;
        } catch (Exception e) {
            // 失败结果短时缓存：同一关键词反复修改 / 重试时不再重复等待失效源超时
            SEARCH_CACHE.put(ck, NEGATIVE, SEARCH_FAIL_TTL_MS);
            throw e;
        }
    }
}
