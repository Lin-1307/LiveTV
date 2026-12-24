package com.livetv.app;

import android.net.Uri;

/** One MacCMS-style JSON API site for the 影视 (on-demand) tab. */
public class VodSource {
    public final String key;
    public final String name;
    public final String api;

    public VodSource(String key, String name, String api) {
        this.key = key;
        this.name = name;
        this.api = api;
    }

    public String host() {
        try {
            String h = Uri.parse(api).getHost();
            return h == null ? "" : h;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Builds api?params..., keeping any fixed query the site itself needs and replacing our keys. */
    public String buildUrl(String ac, String... kv) {
        Uri base = Uri.parse(api);
        Uri.Builder b = base.buildUpon().clearQuery();
        if (base.getQueryParameterNames() != null) {
            for (String k : base.getQueryParameterNames()) {
                if (k == null) continue;
                if (k.equals("ac") || k.equals("t") || k.equals("pg") || k.equals("wd")
                        || k.equals("ids") || k.equals("pagesize")) continue;
                for (String v : base.getQueryParameters(k)) b.appendQueryParameter(k, v);
            }
        }
        b.appendQueryParameter("ac", ac);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i] != null && kv[i + 1] != null) b.appendQueryParameter(kv[i], kv[i + 1]);
        }
        return b.build().toString();
    }

    /** Stable identity of an API URL for de-duplicating sources discovered in configs. */
    public static String normalizeBase(String api) {
        if (api == null) return "";
        Uri u = Uri.parse(api.trim());
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
        String path = u.getPath() == null ? "" : u.getPath();
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        return scheme + "://" + host + path;
    }

    public static boolean isCmsApi(String api) {
        if (api == null) return false;
        String s = api.trim().toLowerCase();
        if (!s.startsWith("http://") && !s.startsWith("https://")) return false;
        // JSON feeds only: XML feeds (/at/xml) are not parsed.
        if (s.contains("/at/xml")) return false;
        return s.contains("provide/vod") || s.contains("/api/provide") || s.contains("apijson.php")
                || s.contains("cjapi/mc/vod/json");
    }
}
