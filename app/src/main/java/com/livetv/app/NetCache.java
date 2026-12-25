package com.livetv.app;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 小型线程安全的内存缓存：按条数做 LRU，并给每条记录设置过期时间。
 * 用于影视列表 / 详情 / 搜索 / 解析结果的短时复用，避免相同请求反复走网络。
 */
final class NetCache<K, V> {
    private static final class Entry<V> {
        final V value;
        final long expiresAtNanos;

        Entry(V value, long expiresAtNanos) {
            this.value = value;
            this.expiresAtNanos = expiresAtNanos;
        }
    }

    private final int maxEntries;
    private final LinkedHashMap<K, Entry<V>> map;

    NetCache(int maxEntries) {
        this.maxEntries = Math.max(8, maxEntries);
        this.map = new LinkedHashMap<K, NetCache.Entry<V>>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, NetCache.Entry<V>> eldest) {
                return size() > NetCache.this.maxEntries;
            }
        };
    }

    synchronized V get(K key) {
        Entry<V> e = map.get(key);
        if (e == null) return null;
        if (System.nanoTime() - e.expiresAtNanos >= 0L) {
            map.remove(key);
            return null;
        }
        return e.value;
    }

    synchronized void put(K key, V value, long ttlMs) {
        if (key == null || value == null || ttlMs <= 0L) return;
        map.put(key, new Entry<V>(value, System.nanoTime() + ttlMs * 1_000_000L));
    }

    /** 删除所有字符串前缀匹配的条目（例如刷新某个源的分页缓存）。 */
    synchronized void removePrefix(String prefix) {
        if (prefix == null) return;
        Iterator<Map.Entry<K, Entry<V>>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Object k = it.next().getKey();
            if (k instanceof String && ((String) k).startsWith(prefix)) it.remove();
        }
    }

    synchronized void clear() {
        map.clear();
    }

    synchronized int size() {
        return map.size();
    }
}
