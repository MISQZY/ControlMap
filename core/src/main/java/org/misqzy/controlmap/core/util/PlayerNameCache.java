package org.misqzy.controlmap.core.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/**
 * Bounded LRU thread-safe UUID-to-name cache with short negative TTL to prevent
 * repeated disk/usercache lookups without permanently caching unresolved UUID strings.
 */
public final class PlayerNameCache {
    public static final int DEFAULT_LIMIT = 4096;
    private static final long NEGATIVE_TTL_NANOS = 5L * 60L * 1_000_000_000L;

    private record CacheEntry(String value, boolean negative, long expiresAtNanos) {
        boolean isExpired(long now) {
            return negative && now - expiresAtNanos >= 0L;
        }
    }

    private final Map<UUID, CacheEntry> cache;

    public PlayerNameCache() {
        this(DEFAULT_LIMIT);
    }

    public PlayerNameCache(int maxEntries) {
        int limit = Math.max(64, maxEntries);
        this.cache = new LinkedHashMap<>(Math.min(limit, 256), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<UUID, CacheEntry> eldest) {
                return size() > limit;
            }
        };
    }

    public synchronized void put(@Nullable UUID uuid, @Nullable String name) {
        if (uuid == null || name == null || name.isBlank()) {
            return;
        }
        cache.put(uuid, new CacheEntry(name, false, 0L));
    }

    public synchronized @Nullable String getCached(@Nullable UUID uuid) {
        if (uuid == null) {
            return null;
        }
        CacheEntry entry = cache.get(uuid);
        if (entry == null) {
            return null;
        }
        if (entry.negative()) {
            if (entry.isExpired(System.nanoTime())) {
                cache.remove(uuid);
            }
            return null;
        }
        return entry.value();
    }

    /**
     * Resolves a player's name using the LRU cache first, falling back to {@code loader}.
     * Unresolved results are cached only for a short negative TTL so later logins/renames recover cleanly.
     */
    public String resolve(@Nullable UUID uuid, Function<UUID, @Nullable String> loader) {
        if (uuid == null) {
            return "";
        }
        long now = System.nanoTime();
        synchronized (this) {
            CacheEntry existing = cache.get(uuid);
            if (existing != null && !existing.isExpired(now)) {
                return existing.value();
            }
        }
        String loaded = null;
        try {
            loaded = loader.apply(uuid);
        } catch (RuntimeException | LinkageError ignored) {
        }
        boolean resolved = loaded != null && !loaded.isBlank();
        String effective = resolved ? loaded : uuid.toString();
        synchronized (this) {
            CacheEntry current = cache.get(uuid);
            if (current != null && !current.negative()) {
                return current.value();
            }
            cache.put(uuid, resolved
                    ? new CacheEntry(effective, false, 0L)
                    : new CacheEntry(effective, true, System.nanoTime() + NEGATIVE_TTL_NANOS));
        }
        return effective;
    }

    public synchronized void clear() {
        cache.clear();
    }

    public synchronized int size() {
        return cache.size();
    }
}
