package com.livetv.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 搜索历史记录（影视搜索弹窗使用）：按最近搜索倒序保存，打开搜索弹窗后直接展示，点按任一条即可再次搜索。
 * 本地持久化，去重后置顶；连续输入过程中产生的中间前缀（如「流」→「流浪」→「流浪地球」）会合并成最终关键词。
 */
final class SearchHistory {
    private static final String FILE = "livetv_search_history";
    private static final String K_ITEMS = "items";
    private static final String SEP = "\n";
    /** 最多保留的历史条数。 */
    static final int MAX = 16;

    private static long lastAddAt = 0L;
    private static String lastAdded = "";

    private SearchHistory() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 最近搜索记录（最新在前）。 */
    static synchronized List<String> list(Context c) {
        List<String> out = new ArrayList<>();
        try {
            String raw = sp(c).getString(K_ITEMS, "");
            if (raw != null && !raw.isEmpty()) {
                for (String s : raw.split(SEP)) {
                    String t = s == null ? "" : s.trim();
                    if (!t.isEmpty() && !out.contains(t)) out.add(t);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 记录一次搜索：去重后置顶，并按时间合并连续输入的前缀，避免历史里出现输入碎片。 */
    static synchronized void add(Context c, String keyword) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) return;
        kw = kw.replace('\n', ' ').replace('\r', ' ');
        List<String> items = list(c);
        long now = System.currentTimeMillis();
        if (!lastAdded.isEmpty() && now - lastAddAt < 12000L && !lastAdded.equals(kw)
                && (kw.startsWith(lastAdded) || lastAdded.startsWith(kw)) && !items.isEmpty()
                && items.get(0).equals(lastAdded)) {
            items.remove(0);
        }
        items.remove(kw);
        items.add(0, kw);
        while (items.size() > MAX) items.remove(items.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) sb.append(SEP);
            sb.append(s);
        }
        try {
            sp(c).edit().putString(K_ITEMS, sb.toString()).apply();
        } catch (Throwable ignored) {}
        lastAdded = kw;
        lastAddAt = now;
    }

    static synchronized void clear(Context c) {
        lastAdded = "";
        lastAddAt = 0L;
        try {
            sp(c).edit().remove(K_ITEMS).apply();
        } catch (Throwable ignored) {}
    }
}
