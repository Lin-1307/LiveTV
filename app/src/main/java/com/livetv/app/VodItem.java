package com.livetv.app;

import java.util.ArrayList;
import java.util.List;

/** One VOD entry parsed from a CMS JSON feed, including its play groups and episode lists. */
public class VodItem {
    public String vodId = "";
    public String name = "";
    public String pic = "";
    public String remarks = "";
    public String year = "";
    public String area = "";
    public String typeName = "";
    public String actors = "";
    public String director = "";
    public String content = "";
    public String lang = "";
    public String score = "";
    public String playFrom = "";
    public String playUrl = "";
    public String sourceKey = "";
    public String sourceName = "";
    public final List<PlayGroup> groups = new ArrayList<>();

    public static class Episode {
        public String name;
        public String url;

        public Episode(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    public static class PlayGroup {
        public String from = "";
        public final List<Episode> eps = new ArrayList<>();
        /** True when the first episodes point straight at an m3u8/mp4 stream. */
        public boolean direct = false;

        public String label(int index) {
            String f = from == null || from.trim().isEmpty() ? "线路" : from.trim();
            return f;
        }
    }

    public static boolean isDirectUrl(String u) {
        if (u == null) return false;
        String s = u.trim().toLowerCase();
        return s.contains(".m3u8") || s.contains(".mp4");
    }

    /** Splits vod_play_from / vod_play_url into play groups and episodes. */
    public void parseGroups() {
        groups.clear();
        if (playUrl == null || playUrl.trim().isEmpty()) return;
        String[] froms = playFrom == null ? new String[0] : playFrom.split("\\$\\$\\$", -1);
        String[] steps = playUrl.split("\\$\\$\\$", -1);
        for (int gi = 0; gi < steps.length; gi++) {
            String step = steps[gi] == null ? "" : steps[gi].trim();
            if (step.isEmpty()) continue;
            PlayGroup g = new PlayGroup();
            g.from = gi < froms.length ? froms[gi].trim() : "";
            String[] parts = step.split("#");
            int directCount = 0;
            for (String raw : parts) {
                String p = raw == null ? "" : raw.trim();
                if (p.isEmpty()) continue;
                String nm;
                String u;
                int d = p.indexOf('$');
                if (d >= 0) {
                    nm = p.substring(0, d).trim();
                    u = p.substring(d + 1).trim();
                } else {
                    nm = "";
                    u = p;
                }
                if (u.isEmpty()) continue;
                if (nm.isEmpty()) nm = "第" + (g.eps.size() + 1) + "集";
                if (isDirectUrl(u)) directCount++;
                g.eps.add(new Episode(nm, u));
            }
            if (g.eps.isEmpty()) continue;
            g.direct = directCount > 0;
            groups.add(g);
        }
        // Direct-stream groups first, larger episode lists before smaller ones.
        java.util.Collections.sort(groups, new java.util.Comparator<PlayGroup>() {
            @Override
            public int compare(PlayGroup a, PlayGroup b) {
                if (a.direct != b.direct) return a.direct ? -1 : 1;
                return Integer.compare(b.eps.size(), a.eps.size());
            }
        });
    }

    /** Preferred play group: a direct-stream group with the most episodes, else the largest group. */
    public PlayGroup bestGroup() {
        if (groups.isEmpty()) return null;
        return groups.get(0);
    }

    /** Episode count of the preferred group (for badges in the grid). */
    public int episodeHint() {
        String r = remarks == null ? "" : remarks;
        if (!r.isEmpty()) return -1;
        PlayGroup g = bestGroup();
        return g == null ? 0 : g.eps.size();
    }

    public String metaLine() {
        StringBuilder sb = new StringBuilder();
        if (!year.isEmpty()) sb.append(year);
        if (!area.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(area);
        }
        if (!typeName.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(typeName);
        }
        return sb.toString();
    }

    public String initial() {
        String s = name == null ? "" : name.trim();
        if (s.isEmpty()) return "影";
        int cp = s.codePointAt(0);
        return new String(Character.toChars(cp)).toUpperCase();
    }

    /** Plain text description without HTML tags / entities. */
    public String plainContent() {
        if (content == null) return "";
        String s = content.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>", "\n");
        s = s.replaceAll("<[^>]+>", "");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'");
        s = s.replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        s = s.replaceAll("\\n\\s*\\n+", "\n");
        return s.trim();
    }

    public static String cleanText(String s) {
        if (s == null) return "";
        return s.replace('\u00a0', ' ').replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
    }
}
