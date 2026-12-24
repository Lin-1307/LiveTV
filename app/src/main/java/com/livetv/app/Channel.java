package com.livetv.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A live TV channel with one or more validated HLS backup URLs. */
public class Channel {
    public final String id;
    public final String name;
    public final String logo;
    public final String category;
    public final String desc;
    public final List<String> tags;
    public final List<String> urls;
    public final boolean featured;

    public Channel(String id, String name, String logo, String category, String desc,
                   List<String> tags, List<String> urls, boolean featured) {
        this.id = id;
        this.name = name;
        this.logo = logo;
        this.category = category;
        this.desc = desc;
        this.tags = tags == null ? new ArrayList<>() : tags;
        this.urls = urls == null ? new ArrayList<>() : urls;
        this.featured = featured;
    }

    private String cachedHaystack;

    public boolean matches(String query) {
        if (query == null) return true;
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return true;
        if (cachedHaystack == null) {
            StringBuilder sb = new StringBuilder();
            sb.append(name).append(' ').append(logo).append(' ').append(category).append(' ')
                    .append(desc).append(' ').append(id);
            for (String t : tags) sb.append(' ').append(t);
            cachedHaystack = sb.toString().toLowerCase(Locale.ROOT);
        }
        String[] parts = q.split("\\s+");
        for (String p : parts) {
            if (!p.isEmpty() && !cachedHaystack.contains(p)) return false;
        }
        return true;
    }

    public int score(String query) {
        if (query == null) return 0;
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return 0;
        String n = name.toLowerCase(Locale.ROOT);
        String l = logo.toLowerCase(Locale.ROOT);
        if (n.equals(q) || l.equals(q)) return 100;
        if (n.startsWith(q) || l.startsWith(q)) return 80;
        if (n.contains(q) || l.contains(q)) return 60;
        for (String t : tags) {
            String tl = t.toLowerCase(Locale.ROOT);
            if (tl.equals(q)) return 55;
            if (tl.startsWith(q)) return 50;
        }
        if (category.toLowerCase(Locale.ROOT).contains(q)) return 40;
        if (desc.toLowerCase(Locale.ROOT).contains(q)) return 30;
        return 10;
    }

    @Override
    public String toString() {
        return name + " (" + urls.size() + " lines)";
    }
}
