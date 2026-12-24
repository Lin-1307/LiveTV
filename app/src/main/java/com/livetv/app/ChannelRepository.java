package com.livetv.app;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Loads the bundled, validated channel catalog from assets/channels.json. */
public class ChannelRepository {
    private static final String TAG = "LiveTV";
    public static final String[] CATEGORY_ORDER = {"央视", "卫视", "影视", "少儿", "纪录", "音乐", "体育", "地方"};

    private static volatile ChannelRepository instance;

    private final Context appContext;
    private final List<Channel> channels = new ArrayList<>();
    private String updated = "";
    private String version = "";
    private int totalLines = 0;

    private ChannelRepository(Context c) {
        appContext = c.getApplicationContext();
        reload();
    }

    public static ChannelRepository get(Context c) {
        if (instance == null) {
            synchronized (ChannelRepository.class) {
                if (instance == null) instance = new ChannelRepository(c);
            }
        }
        return instance;
    }

    /** Re-reads assets/channels.json (used by 设置 → 刷新直播源). */
    public synchronized void reload() {
        List<Channel> loaded = new ArrayList<>();
        int lines = 0;
        String upd = "";
        String ver = "";
        try (InputStream in = appContext.getAssets().open("channels.json");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            JSONObject root = new JSONObject(sb.toString());
            upd = root.optString("updated", "");
            ver = root.optString("version", "");
            JSONArray arr = root.optJSONArray("channels");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    List<String> urls = new ArrayList<>();
                    JSONArray ua = o.optJSONArray("urls");
                    if (ua != null) {
                        for (int j = 0; j < ua.length(); j++) {
                            String u = ua.optString(j, "").trim();
                            if (u.startsWith("http://") || u.startsWith("https://")) urls.add(u);
                        }
                    }
                    if (urls.isEmpty()) continue;
                    List<String> tags = new ArrayList<>();
                    JSONArray ta = o.optJSONArray("tags");
                    if (ta != null) {
                        for (int j = 0; j < ta.length(); j++) tags.add(ta.optString(j, ""));
                    }
                    Channel ch = new Channel(
                            o.optString("id", "ch" + i),
                            o.optString("name", "频道 " + (i + 1)),
                            o.optString("logo", "TV"),
                            o.optString("category", "其他"),
                            o.optString("desc", "正在直播"),
                            tags, urls, o.optBoolean("featured", false));
                    loaded.add(ch);
                    lines += urls.size();
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to load channels.json", e);
        }
        if (!loaded.isEmpty()) {
            channels.clear();
            channels.addAll(loaded);
            totalLines = lines;
            updated = upd;
            version = ver;
        }
    }

    public List<Channel> all() {
        return Collections.unmodifiableList(channels);
    }

    public int size() {
        return channels.size();
    }

    public int totalLines() {
        return totalLines;
    }

    public String updated() {
        return updated;
    }

    public String version() {
        return version;
    }

    public int indexOfId(String id) {
        if (id == null) return -1;
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    public Channel get(int index) {
        return channels.get(index);
    }

    public List<Channel> byCategory(String category) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) {
            if (c.category.equals(category)) out.add(c);
        }
        return out;
    }

    public List<Channel> featured() {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) {
            if (c.featured) out.add(c);
        }
        if (out.isEmpty()) out.addAll(channels);
        return out;
    }

    public List<String> categories() {
        Map<String, Boolean> present = new LinkedHashMap<>();
        for (Channel c : channels) present.put(c.category, true);
        List<String> out = new ArrayList<>();
        for (String cat : CATEGORY_ORDER) {
            if (present.containsKey(cat)) out.add(cat);
        }
        for (String cat : present.keySet()) {
            if (!out.contains(cat)) out.add(cat);
        }
        return out;
    }

    public int countInCategory(String category) {
        int n = 0;
        for (Channel c : channels) if (c.category.equals(category)) n++;
        return n;
    }

    public List<Channel> search(final String query) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) if (c.matches(query)) out.add(c);
        if (query != null && !query.trim().isEmpty()) {
            Collections.sort(out, new Comparator<Channel>() {
                @Override
                public int compare(Channel a, Channel b) {
                    int sa = a.score(query);
                    int sb = b.score(query);
                    if (sa != sb) return sb - sa;
                    return Integer.compare(indexOfId(a.id), indexOfId(b.id));
                }
            });
        }
        return out;
    }

    /** Channels matching a quick chip such as 央视 / 卫视 / 电影 / 体育. */
    public List<Channel> searchKeyword(String keyword) {
        String q = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return new ArrayList<>(channels);
        if ("央视".equals(q) || "cctv".equals(q)) return byCategory("央视");
        if ("卫视".equals(q)) return byCategory("卫视");
        if ("电影".equals(q) || "影视".equals(q)) {
            List<Channel> out = new ArrayList<>();
            for (Channel c : channels) {
                if (c.category.equals("影视") || c.matches("电影") || c.matches("影院") || c.matches("剧场")) out.add(c);
            }
            return out;
        }
        if ("地方".equals(q)) return byCategory("地方");
        if ("少儿".equals(q)) return byCategory("少儿");
        if ("纪录".equals(q)) return byCategory("纪录");
        if ("体育".equals(q)) return byCategory("体育");
        if ("音乐".equals(q)) return byCategory("音乐");
        return search(keyword);
    }
}
