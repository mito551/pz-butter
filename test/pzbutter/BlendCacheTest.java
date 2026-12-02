package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** compositeReuse core: one shared value, released to the game only after its last user and its eviction. */
final class BlendCacheTest {
    private BlendCacheTest() {}

    static void run() {
        sharedUntilLastUser();
        evictionWaitsForUsers();
        boundedAndLeastRecentFirst();
        foreignValueIsNotSwallowed();
        dropAndClear();
    }

    private static BlendCache<Object> cache(int max, List<Object> freed) { return new BlendCache<>(max, freed::add); }

    static void sharedUntilLastUser() {
        List<Object> freed = new ArrayList<>();
        var c = cache(4, freed);
        Object tex = new Object();
        assert c.take("a") == null && c.misses == 1;
        c.add("a", tex);                                  // the first user built it
        assert c.take("a") == tex && c.hits == 1;         // the second shares it
        assert c.release(tex) && c.release(tex) : "both releases are swallowed";
        assert freed.isEmpty() : "a cached value stays alive with no users";
        assert c.take("a") == tex : "and can be shared again";
    }

    static void evictionWaitsForUsers() {
        List<Object> freed = new ArrayList<>();
        var c = cache(1, freed);
        Object a = new Object(), b = new Object();
        c.add("a", a);                                    // a: one user
        c.add("b", b);                                    // evicts a, which is still in use
        assert freed.isEmpty() && c.size() == 1 && c.evictions == 1;
        assert c.release(a) : "the last user's release is still swallowed";
        assert freed.size() == 1 && freed.get(0) == a : "and then the value is freed once";
        assert !c.release(a) : "a freed value is no longer ours";
        c.release(b);
        c.add("c", new Object());                         // evicts b with no users: freed at once
        assert freed.size() == 2 && freed.get(1) == b;
    }

    static void boundedAndLeastRecentFirst() {
        List<Object> freed = new ArrayList<>();
        var c = cache(2, freed);
        Object a = new Object(), b = new Object(), d = new Object();
        c.add("a", a); c.release(a);
        c.add("b", b); c.release(b);
        c.take("a"); c.release(a);                        // a is now more recent than b
        c.add("d", d);
        assert c.size() == 2 && freed.size() == 1 && freed.get(0) == b : "b was the least recently used";
    }

    static void foreignValueIsNotSwallowed() {
        var c = cache(2, new ArrayList<>());
        assert !c.release(new Object()) : "a texture the cache never saw goes to the game";
        Object a = new Object();
        c.add("k", a);
        c.add("k", new Object());                         // same key again: the first value stays
        assert c.take("k") == a;
    }

    static void dropAndClear() {
        List<Object> freed = new ArrayList<>();
        var c = cache(4, freed);
        Object a = new Object(), b = new Object();
        c.add("a", a); c.release(a);
        c.add("b", b);                                    // b still has a user
        c.drop("a");
        assert freed.size() == 1 && freed.get(0) == a;
        c.clear();
        assert freed.size() == 1 && c.size() == 0 : "b waits for its user";
        assert c.release(b) && freed.size() == 2 && freed.get(1) == b;
    }
}
