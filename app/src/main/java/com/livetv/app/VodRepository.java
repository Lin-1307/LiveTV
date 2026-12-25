package com.livetv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 影视 source catalog, source health, watch history and config import.
 *
 * Ships with a curated snapshot of responsive MacCMS JSON sites (assets/vod_sites.json, derived from
 * public TVBox configs: 饭太硬 / 老刘备 / 小马 / 4K小盒子 / 小盒子 / ysc) and refreshes extra reachable CMS
 * sites at runtime from those config addresses (单仓聚合 / 多仓订阅 / 饭太硬系 / 常用单仓 / 多仓).
 */
public class VodRepository {
    private static final String TAG = "LiveTV";
    private static final String PREFS = "livetv_vod";
    private static final String K_SITES = "sites_json";
    private static final String K_UPDATED = "updated";
    private static final String K_SELECTED = "source_key";
    private static final String K_HISTORY = "history_json";
    private static final String K_DISCOVERED = "discovered_at";

    /** 无邪 wx.json 影视仓 (storeHouse → yx.txt / jh.txt → TVBox configs). */
    public static final String WX_STORE_URL =
            "https://gh-proxy.com/https://raw.githubusercontent.com/wxrjck/-YSC-/refs/heads/main/wx.json";
    /** Auto online discovery runs at most this often on launch (force refresh ignores it). */
    private static final long AUTO_DISCOVER_INTERVAL_MS = 6L * 3600L * 1000L;

    private static final String RAW_BASE =
            "https://raw.githubusercontent.com/Lightconer/tvbox-ysc-config/main/output/";
    private static final String MIRROR_PREFIX = "https://gh-proxy.org/";

    /** Config addresses from the user's list (IDN hosts in punycode) + the ysc GitHub configs. */
    private static final String[] CONFIG_URLS = {
            WX_STORE_URL,
            RAW_BASE + Uri.encode("\u5355\u4ed3\u805a\u5408.json"),
            RAW_BASE + Uri.encode("\u591a\u4ed3\u8ba2\u9605.json"),
            // 饭太硬系
            "http://www.xn--sss604efuw.com/tv",
            "https://www.xn--sss604efuw.com/tv",
            "https://www.xn--sss604efuw.cc/tv",
            "http://xn--z7x900a.net/tv",
            // 其他常用单仓
            "https://d.kstore.dev/download/9280/wex.json",
            "https://raw.liucn.cc/box/m.json",
            "https://szyyds.cn/tv/x.json",
            "http://xhztv.top/4k.json",
            "http://xhztv.top/xhz",
            // 多仓
            "https://www.iyouhun.com/tv/dc",
            "http://xhztv.top/dc/",
            // 用户指定点播配置：影视仓多仓合集（multi-vod.json → 11 个点播仓）与 leonxu 精简点播配置（26 个 MacCMS 站点）
            "https://cdn.jsdelivr.net/gh/tarynwyj/yingshicang-confi-self@main/multi-vod.json",
            "https://cdn.jsdelivr.net/gh/leonxu-ai/tvbox-src@main/config.json"
    };

    /** 发现 / 导入时跳过明显属于成人内容的站点名（用户仍可手动粘贴导入自己的源）。 */
    private static final Pattern ADULT_SITE_NAME = Pattern.compile(
            "(?i)(伦理|福利|情色|色情|成人|里番|有码|无码|自拍|偷拍|探花|约炮|换脸|人妻|熟女|萝莉|嫩模|丝袜|制服|强奸|乱伦|变态|人兽|另类|三级|激情|写真|奶香|黑料|吃瓜|网红|主播|视频秀|抖阴|麻豆|东京热|加勒比|一本道|福利姬|后宫|小鸡|鸡坤|少妇|淫|女优|porn|hentai|xxx|18\\+|🔞|av解说|日本AV|欧美AV|国产AV|精品下|jingpinx)");


    private static VodRepository instance;

    private final Context appCtx;
    private final SharedPreferences sp;
    private final List<VodSource> builtin = new ArrayList<>();
    private final List<VodSource> sources = new ArrayList<>();
    private final Map<String, Boolean> health = new java.util.concurrent.ConcurrentHashMap<>();
    private String updated = "";
    private boolean refreshing = false;
    private boolean importing = false;
    private boolean healthRunning = false;
    private boolean discovering = false;

    public interface RefreshCallback {
        void onDone(boolean ok, String message);
    }

    public interface HealthCallback {
        void onDone(int okCount, int total, List<String> okNames, List<String> badNames);
    }

    /** Auto online source discovery result. */
    public interface DiscoverCallback {
        /** added = newly persisted usable sources; skipped = true when throttled / already running. */
        void onDone(int added, int candidates, List<String> addedNames, boolean skipped, String message);
    }

    /** One "继续观看" entry: everything needed to jump straight back into playback. */
    public static class HistoryEntry {
        public String vodId = "";
        public String name = "";
        public String pic = "";
        public String sourceKey = "";
        public String sourceName = "";
        public String fromName = "";
        public String epName = "";
        public List<String> epNames = new ArrayList<>();
        public List<String> epUrls = new ArrayList<>();
        public int epIndex = 0;
        public long time = 0;
    }

    private VodRepository(Context c) {
        appCtx = c.getApplicationContext();
        sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadBuiltin();
        reloadSources();
        String u = sp.getString(K_UPDATED, "");
        if (!u.isEmpty()) updated = u;
    }

    public static synchronized VodRepository get(Context c) {
        if (instance == null) instance = new VodRepository(c);
        return instance;
    }

    // ------------------------------------------------------------------ loading

    private void loadBuiltin() {
        builtin.clear();
        try {
            InputStream in = appCtx.getAssets().open("vod_sites.json");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            JSONObject d = new JSONObject(sb.toString());
            JSONArray arr = d.optJSONArray("sites");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String key = o.optString("key", "");
                    String name = o.optString("name", "");
                    String api = o.optString("api", "");
                    if (key.isEmpty() || api.isEmpty()) continue;
                    builtin.add(new VodSource(key, name, api));
                }
            }
            updated = d.optString("updated", "2026-12-23");
        } catch (Throwable t) {
            Log.w(TAG, "loadBuiltin vod sites failed", t);
        }
    }

    private List<VodSource> loadExtras() {
        List<VodSource> extras = new ArrayList<>();
        String json = sp.getString(K_SITES, null);
        if (json == null || json.isEmpty()) return extras;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String key = o.optString("key", "");
                String name = o.optString("name", "");
                String api = o.optString("api", "");
                if (key.isEmpty() || api.isEmpty()) continue;
                extras.add(new VodSource(key, name, api));
            }
        } catch (Throwable t) {
            Log.w(TAG, "loadExtras failed", t);
        }
        return extras;
    }

    private void saveExtras(List<VodSource> extras) {
        JSONArray save = new JSONArray();
        for (VodSource s : extras) {
            try {
                JSONObject o = new JSONObject();
                o.put("key", s.key);
                o.put("name", s.name);
                o.put("api", s.api);
                save.put(o);
            } catch (Throwable ignored) {}
        }
        sp.edit().putString(K_SITES, save.toString()).apply();
    }

    private synchronized void reloadSources() {
        sources.clear();
        Set<String> bases = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (VodSource b : builtin) {
            sources.add(b);
            bases.add(VodSource.normalizeBase(b.api));
            keys.add(b.key);
        }
        for (VodSource e : loadExtras()) {
            String base = VodSource.normalizeBase(e.api);
            if (bases.contains(base) || keys.contains(e.key)) continue;
            sources.add(e);
            bases.add(base);
            keys.add(e.key);
        }
    }

    public synchronized List<VodSource> sources() {
        return Collections.unmodifiableList(new ArrayList<>(sources));
    }

    public int builtinCount() {
        return builtin.size();
    }

    public String updated() {
        return updated;
    }

    public synchronized VodSource findSource(String key) {
        if (key == null) return null;
        for (VodSource s : sources) if (s.key.equals(key)) return s;
        return null;
    }

    public synchronized VodSource selectedSource() {
        VodSource s = findSource(sp.getString(K_SELECTED, null));
        if (s != null) return s;
        return sources.isEmpty() ? null : sources.get(0);
    }

    public void setSelectedSource(String key) {
        if (key != null) sp.edit().putString(K_SELECTED, key).apply();
    }

    public boolean isRefreshing() {
        return refreshing;
    }

    // ------------------------------------------------------------------ health & history

    public void setHealth(String key, boolean ok) {
        if (key != null) health.put(key, ok);
    }

    /** null when not checked yet. */
    public Boolean healthOf(String key) {
        return key == null ? null : health.get(key);
    }

    public List<HistoryEntry> history() {
        List<HistoryEntry> out = new ArrayList<>();
        String json = sp.getString(K_HISTORY, null);
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                HistoryEntry e = new HistoryEntry();
                e.vodId = o.optString("vodId", "");
                e.name = o.optString("name", "");
                e.pic = o.optString("pic", "");
                e.sourceKey = o.optString("sourceKey", "");
                e.sourceName = o.optString("sourceName", "");
                e.fromName = o.optString("fromName", "");
                e.epName = o.optString("epName", "");
                e.epIndex = o.optInt("epIndex", 0);
                e.time = o.optLong("time", 0);
                JSONArray en = o.optJSONArray("epNames");
                JSONArray eu = o.optJSONArray("epUrls");
                if (en != null) for (int k = 0; k < en.length(); k++) e.epNames.add(en.optString(k, ""));
                if (eu != null) for (int k = 0; k < eu.length(); k++) e.epUrls.add(eu.optString(k, ""));
                if (!e.name.isEmpty() && !e.epUrls.isEmpty()) out.add(e);
            }
        } catch (Throwable t) {
            Log.w(TAG, "history parse failed", t);
        }
        return out;
    }

    public void recordHistory(HistoryEntry e) {
        if (e == null || e.name == null || e.name.isEmpty() || e.epUrls.isEmpty()) return;
        List<HistoryEntry> list = history();
        String id = (e.sourceKey == null ? "" : e.sourceKey) + "|" + (e.vodId == null ? "" : e.vodId);
        List<HistoryEntry> next = new ArrayList<>();
        next.add(e);
        for (HistoryEntry old : list) {
            String oid = (old.sourceKey == null ? "" : old.sourceKey) + "|" + (old.vodId == null ? "" : old.vodId);
            if (!oid.equals(id)) next.add(old);
        }
        while (next.size() > 8) next.remove(next.size() - 1);
        JSONArray arr = new JSONArray();
        for (HistoryEntry h : next) {
            try {
                JSONObject o = new JSONObject();
                o.put("vodId", safe(h.vodId));
                o.put("name", safe(h.name));
                o.put("pic", safe(h.pic));
                o.put("sourceKey", safe(h.sourceKey));
                o.put("sourceName", safe(h.sourceName));
                o.put("fromName", safe(h.fromName));
                o.put("epName", safe(h.epName));
                o.put("epIndex", h.epIndex);
                o.put("time", h.time);
                o.put("epNames", new JSONArray(h.epNames));
                o.put("epUrls", new JSONArray(h.epUrls));
                arr.put(o);
            } catch (Throwable ignored) {}
        }
        sp.edit().putString(K_HISTORY, arr.toString()).apply();
    }

    public void clearHistory() {
        sp.edit().remove(K_HISTORY).apply();
    }

    public void removeHistory(String sourceKey, String vodId) {
        List<HistoryEntry> list = history();
        String id = safe(sourceKey) + "|" + safe(vodId);
        List<HistoryEntry> next = new ArrayList<>();
        for (HistoryEntry h : list) {
            if (!(safe(h.sourceKey) + "|" + safe(h.vodId)).equals(id)) next.add(h);
        }
        if (next.size() == list.size()) return;
        JSONArray arr = new JSONArray();
        for (HistoryEntry h : next) {
            try {
                JSONObject o = new JSONObject();
                o.put("vodId", safe(h.vodId));
                o.put("name", safe(h.name));
                o.put("pic", safe(h.pic));
                o.put("sourceKey", safe(h.sourceKey));
                o.put("sourceName", safe(h.sourceName));
                o.put("fromName", safe(h.fromName));
                o.put("epName", safe(h.epName));
                o.put("epIndex", h.epIndex);
                o.put("time", h.time);
                o.put("epNames", new JSONArray(h.epNames));
                o.put("epUrls", new JSONArray(h.epUrls));
                arr.put(o);
            } catch (Throwable ignored) {}
        }
        sp.edit().putString(K_HISTORY, arr.toString()).apply();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------------ config fetching

    /** Fetches several config JSONs in parallel; failed/timed-out URLs are skipped. */
    private static List<JSONObject> fetchConfigs(List<String> urls, long timeoutMs) {
        List<JSONObject> out = new ArrayList<>();
        if (urls.isEmpty()) return out;
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(8, urls.size()));
        try {
            List<Future<JSONObject>> futs = new ArrayList<>();
            for (final String u : urls) {
                futs.add(pool.submit(new Callable<JSONObject>() {
                    @Override
                    public JSONObject call() {
                        return fetchConfig(u);
                    }
                }));
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            for (Future<JSONObject> f : futs) {
                long left = Math.max(500L, deadline - System.currentTimeMillis());
                try {
                    JSONObject cfg = f.get(left, TimeUnit.MILLISECONDS);
                    if (cfg != null) out.add(cfg);
                } catch (Throwable ignored) {}
            }
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    private static JSONObject fetchConfig(String rawUrl) {
        if (rawUrl == null) return null;
        String u = rawUrl.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null;
        List<String> tries = new ArrayList<>();
        tries.add(u);
        String inner = stripProxy(u);
        if (!inner.equals(u) && (inner.startsWith("http://") || inner.startsWith("https://"))) tries.add(inner);
        // 传输层 / 协议优化：CDN 与 raw 地址互为备用；jsDelivr 节点不通时自动改用 fastly / gcore / raw.githubusercontent
        String cdnTag = "cdn.jsdelivr.net/gh/";
        String fastlyTag = "fastly.jsdelivr.net/gh/";
        if (u.contains(cdnTag)) {
            tries.add(u.replace("cdn.jsdelivr.net", "fastly.jsdelivr.net"));
            tries.add(u.replace("cdn.jsdelivr.net", "gcore.jsdelivr.net"));
            String rest = u.substring(u.indexOf(cdnTag) + cdnTag.length());
            int at = rest.indexOf('@');
            int slash = at > 0 ? rest.indexOf('/', at) : -1;
            if (at > 0 && slash > at) {
                tries.add("https://raw.githubusercontent.com/" + rest.substring(0, at) + "/"
                        + rest.substring(at + 1, slash) + "/" + rest.substring(slash + 1));
            }
        } else if (u.contains(fastlyTag)) {
            tries.add(u.replace("fastly.jsdelivr.net", "cdn.jsdelivr.net"));
        }
        if (u.startsWith("https://raw.githubusercontent.com/")) {
            tries.add(MIRROR_PREFIX + u);
            tries.add("https://gh-proxy.com/" + u);
        } else if (inner.startsWith("https://raw.githubusercontent.com/")) {
            tries.add(MIRROR_PREFIX + inner);
            tries.add("https://gh-proxy.com/" + inner);
        }
        for (String t : tries) {
            try {
                String body = VodApi.httpGet(t, 5000, 8000);
                JSONObject cfg = VodApi.parseJson(body);
                if (cfg != null && (cfg.optJSONArray("sites") != null || cfg.optJSONArray("urls") != null
                        || cfg.optJSONArray("storeHouse") != null)) return cfg;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /**
     * Sub-config addresses referenced by a TVBox style JSON: {@code urls:[{url,name}]} (多仓 / 订阅)
     * and {@code storeHouse:[{sourceName,sourceUrl}]} (影视仓, e.g. wx.json). Non-URL placeholders such
     * as "更新时间" are skipped.
     */
    private static List<String> extractSubUrls(JSONObject cfg, int max) {
        List<String> out = new ArrayList<>();
        if (cfg == null) return out;
        String[][] arrays = {{"urls", "url"}, {"storeHouse", "sourceUrl"}};
        for (String[] ar : arrays) {
            JSONArray arr = cfg.optJSONArray(ar[0]);
            if (arr == null) continue;
            for (int i = 0; i < arr.length() && out.size() < max; i++) {
                Object o = arr.opt(i);
                String raw = null;
                if (o instanceof JSONObject) raw = ((JSONObject) o).optString(ar[1], "");
                else if (o instanceof String) raw = (String) o;
                if (raw == null) continue;
                raw = raw.trim();
                if (raw.startsWith("http://") || raw.startsWith("https://")) out.add(raw);
            }
        }
        return out;
    }

    /** Collects type-1 (JSON CMS) sites from a TVBox config into candidates keyed by normalized api base. */
    private static void collectSites(JSONObject cfg, Map<String, VodSource> out) {
        if (cfg == null || out.size() >= 160) return;
        JSONArray sites = cfg.optJSONArray("sites");
        if (sites == null) return;
        for (int i = 0; i < sites.length(); i++) {
            JSONObject s = sites.optJSONObject(i);
            if (s == null) continue;
            int type = s.optInt("type", -1);
            if (type != 1) continue; // type 3 spider sites need the TVBox JS runtime
            String rawName = s.optString("name", "");
            if (ADULT_SITE_NAME.matcher(rawName).find()) continue;
            String api = s.optString("api", "").trim();
            if (!VodSource.isCmsApi(api)) continue;
            String base = VodSource.normalizeBase(api);
            if (base.isEmpty() || out.containsKey(base)) continue;
            String name = displayName(s.optString("name", ""), s.optString("key", ""), api);
            String host = "";
            try { host = Uri.parse(api).getHost(); } catch (Throwable ignored) {}
            String h = host == null ? "" : host.replaceAll("[^a-zA-Z0-9]", "");
            String key = "x_" + (h.length() > 10 ? h.substring(h.length() - 10) : h);
            out.put(base, new VodSource(key, name, api));
        }
    }

    /** Expands nested multi-repo configs one or two levels deep. */
    private static List<JSONObject> fetchTree(List<String> roots, int maxNext) {
        List<JSONObject> all = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<String> wave = new ArrayList<>();
        for (String r : roots) {
            String n = stripProxy(r);
            if (n.startsWith("http") && seen.add(n)) wave.add(n);
        }
        long[] timeouts = {15000L, 13000L, 10000L};
        for (int depth = 0; depth < 3 && !wave.isEmpty(); depth++) {
            List<JSONObject> got = fetchConfigs(wave, timeouts[depth]);
            if (got.isEmpty()) break;
            all.addAll(got);
            List<String> next = new ArrayList<>();
            for (JSONObject cfg : got) {
                for (String raw : extractSubUrls(cfg, maxNext)) {
                    String nu = stripProxy(raw);
                    if (nu.startsWith("http") && seen.add(nu)) next.add(nu);
                }
            }
            wave = next;
        }
        return all;
    }

    private static List<String> stripAll(List<String> urls) {
        List<String> out = new ArrayList<>();
        for (String u : urls) {
            String n = stripProxy(u);
            if (n.startsWith("http")) out.add(n);
        }
        return out;
    }

    /** "https://gh-proxy.org/https://raw.githubusercontent.com/..." → inner direct URL. */
    static String stripProxy(String url) {
        if (url == null) return "";
        String u = url.trim();
        int idx = u.indexOf("http", 5);
        if (u.startsWith("http") && idx > 0) {
            String inner = u.substring(idx);
            if (inner.startsWith("http://") || inner.startsWith("https://")) return inner;
        }
        return u;
    }

    // ------------------------------------------------------------------ refresh / import / health

    /** Fetches every configured source list, adds reachable new CMS sites, keeps existing ones. */
    public void refreshAsync(final RefreshCallback cb) {
        if (refreshing) {
            if (cb != null) cb.onDone(false, "正在刷新中，请稍候…");
            return;
        }
        refreshing = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                String msg;
                int added = 0;
                int fetched = 0;
                try {
                    List<JSONObject> configs = fetchTree(Arrays.asList(CONFIG_URLS), 40);
                    fetched = configs.size();
                    Map<String, VodSource> candidates = new LinkedHashMap<>();
                    for (JSONObject cfg : configs) collectSites(cfg, candidates);
                    List<VodSource> fresh = freshCandidates(candidates, 16);
                    Log.w(TAG, "vod refresh: configs fetched=" + fetched + " cms candidates=" + candidates.size()
                            + " fresh to probe=" + fresh.size());
                    List<VodSource> accepted = probeAndRecord(fresh);
                    if (fetched > 0) {
                        ok = true;
                        added = addExtras(accepted);
                        msg = added > 0
                                ? "影视配置已刷新 · 新增 " + added + " 个可用采集源，共 " + sources().size() + " 个"
                                : "影视配置已同步 · 已校验 " + fetched + " 份配置，当前 " + sources().size() + " 个采集源";
                    } else {
                        msg = "未能连接配置地址（饭太硬 / 老刘备 / 小盒子 / GitHub），继续使用内置采集源";
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "vod refresh failed", t);
                    msg = "刷新失败：" + shortErr(t);
                }
                refreshing = false;
                final boolean okF = ok;
                final String msgF = msg;
                final int addedF = added;
                Log.w(TAG, "vod refresh done ok=" + okF + " added=" + addedF + " msg=" + msgF);
                android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onDone(okF, msgF);
                    }
                });
            }
        }, "vod-refresh");
        t.start();
    }

    /** "粘贴配置地址": accepts a TVBox config URL or a direct MacCMS JSON API URL. */
    public void importFromUrlAsync(final String rawUrl, final RefreshCallback cb) {
        if (importing) {
            if (cb != null) cb.onDone(false, "正在导入中，请稍候…");
            return;
        }
        final String url = rawUrl == null ? "" : rawUrl.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            if (cb != null) cb.onDone(false, "地址需以 http:// 或 https:// 开头");
            return;
        }
        importing = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                String msg;
                int added = 0;
                try {
                    Map<String, VodSource> candidates = new LinkedHashMap<>();
                    JSONObject cfg = fetchConfig(url);
                    if (cfg != null) {
                        collectSites(cfg, candidates);
                        // storeHouse (wx.json) / 多仓 urls → sub-configs (TVBox 线路列表 / 单仓) → sites
                        List<String> subs = stripAll(extractSubUrls(cfg, 16));
                        List<JSONObject> subCfgs = subs.isEmpty() ? new ArrayList<JSONObject>() : fetchConfigs(subs, 14000L);
                        List<String> subs2 = new ArrayList<>();
                        for (JSONObject sub : subCfgs) {
                            collectSites(sub, candidates);
                            for (String raw : extractSubUrls(sub, 24)) {
                                String nu = stripProxy(raw);
                                if (nu.startsWith("http") && !subs.contains(nu) && subs2.size() < 24) subs2.add(nu);
                            }
                        }
                        if (!subs2.isEmpty()) {
                            for (JSONObject sub : fetchConfigs(subs2, 14000L)) collectSites(sub, candidates);
                        }
                    } else if (VodSource.isCmsApi(url)) {
                        String host = Uri.parse(url).getHost();
                        String h = host == null ? "api" : host.replaceAll("[^a-zA-Z0-9]", "");
                        String key = "u_" + (h.length() > 10 ? h.substring(h.length() - 10) : h);
                        candidates.put(VodSource.normalizeBase(url), new VodSource(key, "自定义源", url));
                    }
                    if (candidates.isEmpty()) {
                        msg = "该地址不是可用的 TVBox 配置或 MacCMS JSON 接口";
                    } else {
                        List<VodSource> fresh = freshCandidates(candidates, 12);
                        List<VodSource> accepted = probeAndRecord(fresh);
                        added = addExtras(accepted);
                        ok = added > 0;
                        if (added > 0) {
                            StringBuilder names = new StringBuilder();
                            for (VodSource s : accepted) {
                                if (names.length() > 0) names.append("、");
                                names.append(s.name);
                                if (names.length() > 60) break;
                            }
                            msg = "已导入 " + added + " 个采集源：" + names;
                        } else if (fresh.isEmpty()) {
                            msg = "该地址中的 " + candidates.size() + " 个接口均已在列表中";
                        } else {
                            msg = "已检查 " + fresh.size() + " 个候选接口，暂未发现可用的新采集源";
                        }
                    }
                } catch (Throwable t) {
                    msg = "导入失败：" + shortErr(t);
                }
                importing = false;
                final boolean okF = ok;
                final String msgF = msg;
                Log.w(TAG, "vod import url=" + url + " ok=" + okF + " msg=" + msgF);
                android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onDone(okF, msgF);
                    }
                });
            }
        }, "vod-import");
        t.start();
    }

    /** "源体检": probes every known source and records the result for the source-chip status dot. */
    public void healthCheckAsync(final HealthCallback cb) {
        if (healthRunning) {
            if (cb != null) cb.onDone(0, 0, new ArrayList<String>(), new ArrayList<String>());
            return;
        }
        healthRunning = true;
        final List<VodSource> list = sources();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                ExecutorService pool = Executors.newFixedThreadPool(8);
                List<String> okNames = new ArrayList<>();
                List<String> badNames = new ArrayList<>();
                try {
                    List<Future<Boolean>> futs = new ArrayList<>();
                    for (final VodSource s : list) {
                        futs.add(pool.submit(new Callable<Boolean>() {
                            @Override
                            public Boolean call() {
                                return VodApi.probe(s);
                            }
                        }));
                    }
                    for (int i = 0; i < list.size(); i++) {
                        boolean good = false;
                        VodSource s = list.get(i);
                        try {
                            good = Boolean.TRUE.equals(futs.get(i).get(VodApi.probeWaitSeconds(s), TimeUnit.SECONDS));
                        } catch (Throwable ignored) {}
                        health.put(s.key, good);
                        if (good) okNames.add(s.name);
                        else badNames.add(s.name);
                    }
                } finally {
                    pool.shutdownNow();
                }
                final int okC = okNames.size();
                final int total = list.size();
                final List<String> okF = okNames;
                final List<String> badF = badNames;
                Log.w(TAG, "vod health: " + okC + "/" + total + " ok");
                android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        healthRunning = false;
                        if (cb != null) cb.onDone(okC, total, okF, badF);
                    }
                });
            }
        }, "vod-health");
        t.start();
    }

    private synchronized List<VodSource> freshCandidates(Map<String, VodSource> candidates, int limit) {
        Set<String> bases = new HashSet<>();
        Set<String> hosts = new HashSet<>();
        for (VodSource s : sources) {
            bases.add(VodSource.normalizeBase(s.api));
            hosts.add(s.host().toLowerCase(Locale.ROOT));
        }
        List<VodSource> fresh = new ArrayList<>();
        for (Map.Entry<String, VodSource> e : candidates.entrySet()) {
            VodSource c = e.getValue();
            if (bases.contains(e.getKey()) || hosts.contains(c.host().toLowerCase(Locale.ROOT))) continue;
            fresh.add(c);
            if (fresh.size() >= limit) break;
        }
        return fresh;
    }



    /** Probes candidates in parallel, records each result in the health map, returns the reachable ones. */
    private List<VodSource> probeAndRecord(List<VodSource> list) {
        List<VodSource> accepted = new ArrayList<>();
        if (list == null || list.isEmpty()) return accepted;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> pf = new ArrayList<>();
            for (final VodSource c : list) {
                pf.add(pool.submit(new Callable<Boolean>() {
                    @Override
                    public Boolean call() {
                        return VodApi.probe(c);
                    }
                }));
            }
            for (int i = 0; i < pf.size(); i++) {
                VodSource c = list.get(i);
                boolean ok = false;
                try {
                    ok = Boolean.TRUE.equals(pf.get(i).get(VodApi.probeWaitSeconds(c), TimeUnit.SECONDS));
                } catch (Throwable ignored) {}
                health.put(c.key, ok);
                if (ok) accepted.add(c);
            }
        } finally {
            pool.shutdownNow();
        }
        return accepted;
    }

    /** True while the background online source discovery is running. */
    public boolean isDiscovering() {
        return discovering;
    }

    /**
     * 自动联网发现影视源: fetches wx.json 影视仓 (storeHouse → yx.txt / jh.txt → TVBox configs) plus the
     * other online config trees, collects type-1 MacCMS sites not yet in the catalog, probes them in
     * parallel and persists the reachable ones. Throttled by AUTO_DISCOVER_INTERVAL_MS unless force.
     * cb is always invoked on the main thread (skipped=true when throttled or already running).
     */
    public void autoDiscoverAsync(final boolean force, final DiscoverCallback cb) {
        synchronized (this) {
            long last = sp.getLong(K_DISCOVERED, 0L);
            long now = System.currentTimeMillis();
            if (!force && last > 0 && now - last < AUTO_DISCOVER_INTERVAL_MS) {
                if (cb != null) cb.onDone(0, 0, new ArrayList<String>(), true, null);
                return;
            }
            if (discovering) {
                if (cb != null) cb.onDone(0, 0, new ArrayList<String>(), true, null);
                return;
            }
            discovering = true;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                int added = 0, cand = 0, freshN = 0, acceptedN = 0, fetched = 0;
                List<String> addedNames = new ArrayList<>();
                String msg;
                try {
                    List<JSONObject> configs = fetchTree(Arrays.asList(CONFIG_URLS), 48);
                    fetched = configs.size();
                    Map<String, VodSource> candidates = new LinkedHashMap<>();
                    for (JSONObject cfg : configs) collectSites(cfg, candidates);
                    cand = candidates.size();
                    List<VodSource> fresh = freshCandidates(candidates, 36);
                    freshN = fresh.size();
                    List<VodSource> accepted = probeAndRecord(fresh);
                    acceptedN = accepted.size();
                    added = addExtras(accepted);
                    if (added > 0) for (VodSource s : accepted) addedNames.add(s.name);
                    msg = "configs=" + fetched + " candidates=" + cand + " fresh=" + freshN
                            + " accepted=" + acceptedN + " added=" + added;
                } catch (Throwable t) {
                    msg = "failed: " + shortErr(t);
                }
                sp.edit().putLong(K_DISCOVERED, System.currentTimeMillis()).apply();
                discovering = false;
                final int fa = added, ff = freshN;
                final List<String> fan = addedNames;
                final String fm = msg;
                Log.w(TAG, "vod auto discover " + fm);
                android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onDone(fa, ff, fan, false, fm);
                    }
                });
            }
        }, "vod-discover");
        t.start();
    }

    /** Adds accepted sources to the persisted extras; returns how many were actually new. */
    private synchronized int addExtras(List<VodSource> accepted) {
        if (accepted == null || accepted.isEmpty()) return 0;
        List<VodSource> extras = loadExtras();
        Set<String> bases = new HashSet<>();
        Set<String> hosts = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (VodSource b : builtin) {
            bases.add(VodSource.normalizeBase(b.api));
            hosts.add(b.host().toLowerCase(Locale.ROOT));
            keys.add(b.key);
        }
        for (VodSource e : extras) {
            bases.add(VodSource.normalizeBase(e.api));
            hosts.add(e.host().toLowerCase(Locale.ROOT));
            keys.add(e.key);
        }
        int added = 0;
        for (VodSource a : accepted) {
            String base = VodSource.normalizeBase(a.api);
            String host = a.host().toLowerCase(Locale.ROOT);
            if (base.isEmpty() || bases.contains(base) || hosts.contains(host)) continue;
            String key = a.key;
            if (key == null || key.isEmpty() || keys.contains(key)) {
                String h = host.replaceAll("[^a-z0-9]", "");
                key = "x_" + (h.length() > 10 ? h.substring(h.length() - 10) : h);
                int n = 2;
                while (keys.contains(key)) key = "x_" + h + "_" + (n++);
            }
            bases.add(base);
            hosts.add(host);
            keys.add(key);
            Boolean kh = health.get(a.key);
            if (kh != null) health.put(key, kh);
            extras.add(new VodSource(key, a.name, a.api));
            added++;
        }
        if (added > 0) {
            saveExtras(extras);
            updated = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            sp.edit().putString(K_UPDATED, updated).apply();
            reloadSources();
        }
        return added;
    }

    private static String shortErr(Throwable t) {
        String s = t.getMessage();
        if (s == null) s = t.getClass().getSimpleName();
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static String displayName(String rawName, String rawKey, String api) {
        String s = rawName == null ? "" : rawName.trim();
        // Keep it tidy: drop bracketed tags, emoji, and punctuation runs.
        s = s.replaceAll("[\uFF08(\\[\u3010].*?[\uFF09)\\]\u3011]", " ");
        s = s.replaceAll("[^\\w\\u4e00-\\u9fff ]+", " ").trim();
        s = s.replaceAll("\\s+", " ");
        if (s.length() > 10) s = s.substring(0, 10);
        if (s.isEmpty()) {
            s = rawKey == null ? "" : rawKey.trim();
            if (s.isEmpty()) {
                try { s = Uri.parse(api).getHost(); } catch (Throwable ignored) { s = "采集源"; }
            }
        }
        return s;
    }
}
