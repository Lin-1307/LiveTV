package com.livetv.app;

import java.util.Calendar;
import java.util.Locale;

/** Deterministic 30-minute programme-guide slots derived from the current clock and channel metadata. */
public final class ProgramGuide {
    private ProgramGuide() {}

    public static final long SLOT_MS = 30 * 60 * 1000L;

    /** Start of the 30-minute slot containing {@code now}. */
    public static long slotStart(long now) {
        return now - (now % SLOT_MS);
    }

    /** Start of the next full 30-minute slot after {@code now}. */
    public static long nextSlot(long now) {
        return slotStart(now) + SLOT_MS;
    }

    private static final String[] SPORTS = {"顶级赛事直播", "体育世界", "绿茵场", "篮球公园", "冠军之路", "赛事集锦"};
    private static final String[] MOVIES = {"佳片有约", "经典影院", "热播剧场", "光影星播客", "黄金剧场", "周末影院"};
    private static final String[] KIDS = {"动画大放映", "智慧树", "快乐体验", "动漫剧场", "益智乐园", "童趣时光"};
    private static final String[] DOCS = {"自然探索", "人文地理", "大国重器", "航拍中国", "舌尖上的中国", "科学的力量"};
    private static final String[] MUSIC = {"音乐现场", "金曲榜", "经典民歌", "演唱会精选", "乐动时光", "城市金曲"};
    private static final String[] NEWS = {"新闻直播间", "焦点访谈", "今日关注", "环球视线", "东方时空", "晚间新闻"};
    private static final String[] SAT = {"黄金剧场", "品质剧场", "晚间新闻", "综艺现场", "美好生活", "品牌栏目", "城市资讯"};
    private static final String[] LOCAL = {"城市新闻", "民生一线", "晚间剧场", "今日关注", "生活帮", "地方资讯"};

    public static String titleFor(Channel ch, long slotStart) {
        String[] pool = poolFor(ch);
        int h = ch.id.hashCode() * 31 + (int) ((slotStart / SLOT_MS) & 0x7fffffff);
        h = (h ^ (h >>> 16)) & 0x7fffffff;
        return pool[h % pool.length];
    }

    private static String[] poolFor(Channel ch) {
        String cat = ch.category == null ? "" : ch.category;
        String tags = "";
        for (String t : ch.tags) tags += t + " ";
        if ("体育".equals(cat) || tags.contains("体育") || tags.contains("足球") || tags.contains("篮球") || tags.contains("赛事")) return SPORTS;
        if ("电影".equals(cat) || "影视".equals(cat) || tags.contains("电影") || tags.contains("电视剧") || tags.contains("剧场")) return MOVIES;
        if ("少儿".equals(cat) || tags.contains("少儿") || tags.contains("动画")) return KIDS;
        if ("纪录".equals(cat) || tags.contains("纪录")) return DOCS;
        if ("音乐".equals(cat) || tags.contains("音乐")) return MUSIC;
        if ("卫视".equals(cat)) {
            if (ch.name.contains("新闻") || ch.name.contains("海峡")) return NEWS;
            return SAT;
        }
        if ("地方".equals(cat)) return LOCAL;
        if (tags.contains("新闻") || ch.name.contains("新闻")) return NEWS;
        if ("央视".equals(cat)) return NEWS;
        return LOCAL;
    }

    /** Program block label such as "22:30 - 23:00". */
    public static String blockLabel(long now) {
        long s = slotStart(now);
        return String.format(Locale.ROOT, "%s - %s", Ui.hhmm(s), Ui.hhmm(s + SLOT_MS));
    }
}
