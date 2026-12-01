package com.kijiji.monitor.app;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Tiny in-memory TTL cache. Bounded by clearing when full (ponytail: swap for Caffeine if hit rate matters). */
public final class TtlCache<K, V> {
    private record Entry<V>(V value, long expiresAt) {}
    private final Map<K, Entry<V>> map = new ConcurrentHashMap<>();
    private final long ttlMillis;
    private final int max;
    public volatile long hits, misses;

    public TtlCache(long ttlMillis, int max) { this.ttlMillis = ttlMillis; this.max = max; }

    public V get(K key, Function<K, V> loader) {
        long now = System.currentTimeMillis();
        Entry<V> e = map.get(key);
        if (e != null && e.expiresAt > now) { hits++; return e.value; }
        misses++;
        V v = loader.apply(key);
        if (map.size() >= max) map.clear();
        map.put(key, new Entry<>(v, now + ttlMillis));
        return v;
    }
}
