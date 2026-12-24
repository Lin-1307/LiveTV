package com.livetv.app;

import android.content.Context;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pinyin-initial search helpers (no third-party libraries).
 *
 * Initials come from the platform's zh-CN pinyin Collator: a Han character's leading letter is the
 * last of the 23 boundary characters 啊(a) 芭(b) 擦(c) ... 匝(z) that sorts at or before it.
 * Titles seen while browsing / searching (and the ones found online by initials) are kept in a
 * small index, persisted across launches, so suggestions are offered instantly as the user types
 * Chinese or Latin initials (e.g. "lldq" → 流浪地球).
 */
public final class PinyinUtil {
    private static final String PREF = "pinyin_index";
    private static final String KEY_TITLES = "titles";
    private static final String BOUNDARY = "啊芭擦搭蛾发噶哈击喀垃妈拿哦趴期然撒塌挖昔压匝";
    private static final char[] LETTERS = {
            'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j', 'k', 'l', 'm',
            'n', 'o', 'p', 'q', 'r', 's', 't', 'w', 'x', 'y', 'z'
    };
    private static final int MAX_INDEX = 3000;
    private static boolean INDEX_LOADED = false;
    private static Collator collator;
    /** title → pinyin initials, insertion ordered. */
    private static final Map<String, String> INDEX = new LinkedHashMap<>();

    private PinyinUtil() {}

    private static synchronized Collator col() {
        if (collator == null) {
            Collator c = Collator.getInstance(Locale.CHINA);
            c.setStrength(Collator.PRIMARY);
            collator = c;
        }
        return collator;
    }

    /** Lower-case leading letter (a-z / 0-9) of one character, or 0 when it has none. */
    public static char initialOf(char ch) {
        if (ch >= 'a' && ch <= 'z') return ch;
        if (ch >= 'A' && ch <= 'Z') return (char) (ch + 32);
        if (ch >= '0' && ch <= '9') return ch;
        if (ch < 0x3400) return 0;
        try {
            Collator c = col();
            int lo = 0, hi = BOUNDARY.length() - 1, ans = 0;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (c.compare(String.valueOf(ch), String.valueOf(BOUNDARY.charAt(mid))) >= 0) {
                    ans = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return LETTERS[Math.max(0, Math.min(LETTERS.length - 1, ans))];
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Pinyin initials of a title: "流浪地球2" → "lldq2". */
    public static String initials(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char li = initialOf(s.charAt(i));
            if (li != 0) sb.append(li);
        }
        return sb.toString();
    }

    /** True when the query is ASCII letters (digits allowed, at least one letter), e.g. "lldq" / "lldq2". */
    public static boolean isAsciiLetters(String q) {
        if (q == null) return false;
        String s = q.trim();
        if (s.isEmpty()) return false;
        boolean letter = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 'a' && ch <= 'z') { letter = true; continue; }
            if (ch >= 'A' && ch <= 'Z') { letter = true; continue; }
            if (ch >= '0' && ch <= '9') continue;
            return false;
        }
        return letter;
    }

    /**
     * Does the title match the query? Substring (Chinese or Latin) always matches; for Latin
     * queries the pinyin initials are matched too ("lldq" matches 流浪地球, "ld" matches 流浪地球2).
     */
    public static boolean matches(String name, String query) {
        return matchScore(name, query) >= 0;
    }

    /** Lower score = better match, -1 = no match. */
    public static int matchScore(String name, String query) {
        if (name == null || query == null) return -1;
        String n = name.trim().toLowerCase(Locale.ROOT);
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (n.isEmpty() || q.isEmpty()) return -1;
        String ini = null;
        if (n.startsWith(q)) return 0;
        if (isAsciiLetters(q)) {
            ini = initials(name);
            if (ini.startsWith(q)) return 1;
        }
        if (n.contains(q)) return 2;
        if (isAsciiLetters(q)) {
            if (ini == null) ini = initials(name);
            if (ini.contains(q)) return 3;
        }
        return -1;
    }

    // ------------------------------------------------------------------ title index (suggestions)

    /** Restore persisted titles once per process (call from the UI thread before suggest()). */
    public static synchronized void init(Context c) {
        if (INDEX_LOADED || c == null) return;
        INDEX_LOADED = true;
        try {
            String raw = c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString(KEY_TITLES, "");
            if (raw == null || raw.isEmpty()) return;
            for (String s : raw.split("\n")) {
                String t = s.trim();
                if (t.isEmpty() || INDEX.containsKey(t) || INDEX.size() >= MAX_INDEX) continue;
                INDEX.put(t, initials(t));
            }
        } catch (Throwable ignored) {}
    }

    /** Persist the title index so the next launch can suggest initials before any network reply. */
    public static synchronized void save(Context c) {
        if (c == null) return;
        try {
            StringBuilder sb = new StringBuilder();
            for (String n : INDEX.keySet()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(n);
            }
            c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .edit().putString(KEY_TITLES, sb.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static synchronized void record(String name) {
        if (name == null) return;
        String n = name.trim();
        if (n.isEmpty() || INDEX.containsKey(n)) return;
        if (INDEX.size() >= MAX_INDEX) {
            Iterator<String> it = INDEX.keySet().iterator();
            for (int i = 0; i < 500 && it.hasNext(); i++) {
                it.next();
                it.remove();
            }
        }
        INDEX.put(n, initials(n));
    }

    public static synchronized void recordAll(List<VodItem> items) {
        if (items == null) return;
        for (VodItem it : items) {
            if (it != null && it.name != null) record(it.name);
        }
    }

    /** Instant local suggestions for a query (title substring or pinyin initials). */
    public static synchronized List<String> suggest(String query, int limit) {
        List<String> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty() || limit <= 0) return out;
        String q = query.trim().toLowerCase(Locale.ROOT);
        boolean ascii = isAsciiLetters(q);
        final int n = INDEX.size();
        String[] names = new String[n];
        int[] scores = new int[n];
        int count = 0;
        int k = 0;
        for (Map.Entry<String, String> e : INDEX.entrySet()) {
            String name = e.getKey();
            String ini = e.getValue();
            String low = name.toLowerCase(Locale.ROOT);
            int sc = -1;
            if (low.startsWith(q)) sc = 0;
            else if (ascii && ini.startsWith(q)) sc = 1;
            else if (low.contains(q)) sc = 2;
            else if (ascii && ini.contains(q)) sc = 3;
            if (sc >= 0) {
                names[count] = name;
                scores[count] = sc;
                count++;
                k++;
            }
        }
        // pick best scores, stable by insertion order for ties
        for (int s = 0; s <= 3 && out.size() < limit; s++) {
            for (int i = 0; i < count && out.size() < limit; i++) {
                if (scores[i] == s) out.add(names[i]);
            }
        }
        return out;
    }
}
