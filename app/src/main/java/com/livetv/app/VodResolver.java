package com.livetv.app;

import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Some CMS "page" play links wrap the real stream in a small H5 player page.
 * This resolves such a page to a direct m3u8/mp4 URL; direct URLs pass straight through.
 */
public final class VodResolver {
    private VodResolver() {}

    private static final Pattern ABS_M3U8 = Pattern.compile(
            "(?i)[\"']((?:https?:)?//[^\"'\\s<>\\\\]+?\\.(?:m3u8|mp4)[^\"'\\s<>\\\\]*)[\"']");
    private static final Pattern ASSIGN = Pattern.compile(
            "(?i)(?:const|let|var)\\s+(?:vid|url|videoUrl|playUrl|source|src)\\s*=\\s*[\"']([^\"'\\s<>\\\\]+)[\"']");

    private static final NetCache<String, String> CACHE = new NetCache<>(64);
    private static final long CACHE_TTL_MS = 10 * 60_000L;

    /** @return a playable direct URL, or null when the page hides it behind something we cannot parse. */
    public static String resolve(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (u.isEmpty()) return null;
        if (VodItem.isDirectUrl(u)) return u;
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null;
        String cached = CACHE.get(u);
        if (cached != null) return cached;
        try {
            String html = VodApi.httpGet(u, 5500, 7000);
            String direct = findIn(html, u);
            if (direct != null) CACHE.put(u, direct, CACHE_TTL_MS);
            return direct;
        } catch (Throwable t) {
            return null;
        }
    }

    static String findIn(String html, String pageUrl) {
        if (html == null) return null;
        String s = html.replace("\\/", "/").replace("\\u002F", "/").replace("\\u002f", "/");
        Matcher m = ABS_M3U8.matcher(s);
        if (m.find()) {
            String abs = absolutize(m.group(1), pageUrl);
            if (abs != null) return abs;
        }
        Matcher a = ASSIGN.matcher(s);
        while (a.find()) {
            String val = a.group(1);
            String abs = absolutize(val, pageUrl);
            if (abs != null && VodItem.isDirectUrl(abs)) return abs;
        }
        return null;
    }

    private static String absolutize(String val, String pageUrl) {
        if (val == null) return null;
        String v = val.trim();
        if (v.isEmpty()) return null;
        try {
            URL abs = new URL(new URL(pageUrl), v);
            String out = abs.toString();
            String proto = abs.getProtocol();
            if (!"http".equals(proto) && !"https".equals(proto)) return null;
            return out;
        } catch (Throwable t) {
            return null;
        }
    }
}
