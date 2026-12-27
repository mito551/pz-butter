package pzbutter;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

/**
 * compositeReuse, the part with no game types: a bounded, use-counted cache of finished values (clothing textures) by key.
 * The game hands every blend result back through {@code TextureCombiner.releaseTexture}, so a value two users share must not be
 * released until both are done and the entry has left the cache: {@link #release} swallows the game's release while the cache
 * owns the value; {@code free} runs once, when an evicted value's last user is done. Render thread only, no locking.
 */
final class BlendCache<T> {
    private static final class Entry<T> {
        final Object key;
        final T value;
        int users;
        boolean evicted;
        Entry(Object key, T value) { this.key = key; this.value = value; }
    }

    private final int max;
    private final Consumer<T> free;
    private final LinkedHashMap<Object, Entry<T>> byKey = new LinkedHashMap<>(16, 0.75f, true);   // access order: eldest = least recently used
    private final IdentityHashMap<T, Entry<T>> byValue = new IdentityHashMap<>();
    long hits, misses, evictions;

    BlendCache(int max, Consumer<T> free) {
        this.max = max;
        this.free = free;
    }

    /** The cached value for key, now with one more user, or null. */
    T take(String key) { return take((Object) key); }

    T take(Object key) {
        Entry<T> e = byKey.get(key);
        if (e == null) { misses++; return null; }
        hits++;
        e.users++;
        return e.value;
    }

    /** The caller built value for key and keeps one use of it. A key already cached keeps its first value; the new one stays the caller's. */
    boolean add(String key, T value) { return add((Object) key, value); }

    boolean add(Object key, T value) {
        if (byValue.containsKey(value) || byKey.containsKey(key)) return false;
        Entry<T> e = new Entry<>(key, value);
        e.users = 1;
        byKey.put(key, e);
        byValue.put(value, e);
        if (byKey.size() > max) {
            for (Iterator<Entry<T>> it = byKey.values().iterator(); byKey.size() > max && it.hasNext(); ) {
                Entry<T> old = it.next();
                if (old == e) continue;
                it.remove();
                evict(old);
            }
        }
        return true;
    }

    /** The game wants to release value: true means the cache owns it and the release must not reach the game. */
    boolean release(T value) {
        Entry<T> e = byValue.get(value);
        if (e == null) return false;
        if (e.users > 0) e.users--;
        if (e.evicted && e.users == 0) { byValue.remove(value); free.accept(value); }
        return true;
    }

    /** Drops one key (a value found destroyed): its users keep it until they release it. */
    void drop(String key) { drop((Object) key); }

    void drop(Object key) {
        Entry<T> e = byKey.remove(key);
        if (e != null) evict(e);
    }

    /** Empties the cache: unused values are freed now, used ones when their last user releases them. */
    void clear() {
        for (Iterator<Entry<T>> it = byKey.values().iterator(); it.hasNext(); ) {
            Entry<T> e = it.next();
            it.remove();
            evict(e);
        }
    }

    int size() { return byKey.size(); }

    /** Any value the cache still owns, including evicted ones whose users have not released them. */
    boolean owns() { return !byValue.isEmpty(); }

    private void evict(Entry<T> e) {
        evictions++;
        e.evicted = true;
        if (e.users == 0) { byValue.remove(e.value); free.accept(e.value); }
    }
}
