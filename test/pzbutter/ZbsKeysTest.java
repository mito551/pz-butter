package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Plan 30 Task 6: signature keys fetched at once, and kept for a few hours; every check still runs. */
final class ZbsKeysTest {
    private ZbsKeysTest() {}

    /** 2026-12-14: zbsFetchParallel=true in the file no longer arms the prefetch (Steam answered it with HTTP 429). */
    private static void parallelStaysRetired() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nzbsFetchParallel=true\n"));
        ZbsKeys.allowParallel = false;
        ZbsKeys.arm();
        if (ZbsKeys.par.on) throw new AssertionError("the parallel prefetch is retired");
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    static void run() throws Exception {
        clampSix();
        parallelStaysRetired();
        emptyNeverCached();
        failureNeverCached();
        expiresAfterHours();
        failedCheckRefetches();
        liveFailureNotRetried();
        zbHashChangeDropsKeys();
        parallelSameKeys();
        prefetchEmptyFallsBackLive();
        prefetchFailureRetriesWithBackoff();
        failedCheckRefetchesPrefetched();
        storeFailureDoesNotFailTheFetch();
        retryOnlyOn429();
        prefetchFailureIsRethrown();
        futureEntryIsNotFresh();
        checkAlwaysRuns();
        sidsOfSkipsKnownAuthors();
        prefixSitesVerify();
    }

    /** A scenario: a cache file of its own, a fake Steam (per-sid key lists, a fetch counter) and a fake verifier. */
    static final class Rig {
        final File file;
        long clock = 1_000_000_000L;
        final java.util.Map<String, List<String>> steam = new java.util.concurrent.ConcurrentHashMap<>();
        final AtomicInteger fetches = new AtomicInteger(), verifies = new AtomicInteger();
        final java.util.Set<String> failing = new java.util.concurrent.ConcurrentSkipListSet<>();   // sids whose fetch throws

        Rig(int hours) throws Exception {
            file = File.createTempFile("zbskeys", ".txt");
            file.delete();
            Settings.load(SelfTest.write("enabled=true\nzbsKeyCacheHours=" + hours + "\nzbsFetchParallel=true\n"));
            ZbsKeys.allowParallel = true;
            ZbsKeys.arm();
            ZbsKeys.cacheFile = () -> file;
            ZbsKeys.zbSha = () -> "zbA";
            ZbsKeys.now = () -> clock;
            ZbsKeys.fetcher = sid -> {
                fetches.incrementAndGet();
                if (failing.contains(sid.toString())) throw new java.io.IOException("steam down " + sid);
                return steam.get(sid.toString());
            };
            ZbsKeys.isPass = o -> "PASS".equals(o);
            ZbsKeys.verifier = (jar, zbs, s, sid, known) -> {   // what the original does: keys from the fetch, a pass when "good" is among them
                verifies.incrementAndGet();
                Object k = ZbsKeys.fetch(sid);
                List<String> keys = k != null ? cast(k) : ZbsKeys.fetcher.fetch(sid);
                return keys != null && keys.contains("good") ? "PASS" : "FAIL";
            };
            ZbsKeys.reset();
        }

        void boot() { ZbsKeys.reset(); }   // a new process: memory gone, disk stays

        Object verify(String sid) throws Exception {
            try { return ZbsKeys.verify(null, null, "x", sid, null); }
            catch (Exception | Error e) { throw e; }
            catch (Throwable t) { throw new AssertionError(t); }
        }

        void close() {
            ZbsKeys.restoreSeams();
            file.delete();
            Settings.load(SelfTest.write("enabled=true\n"));
            ZbsKeys.allowParallel = false;
            ZbsKeys.arm();
        }
    }

    static Object hook(Object sid) throws Exception {
        try { return ZbsKeys.fetch(sid); }
        catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new AssertionError(t); }
    }

    @SuppressWarnings("unchecked") static List<String> cast(Object o) { return (List<String>) o; }

    static void clampSix() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nzbsKeyCacheHours=24\n"));
        assert ZbsKeys.hours() == 6 : "24 -> 6";
        Settings.load(SelfTest.write("enabled=true\nzbsKeyCacheHours=-3\n"));
        assert ZbsKeys.hours() == 0 : "-3 -> 0";
        Settings.load(SelfTest.write("enabled=true\n"));
        assert ZbsKeys.hours() == 0 : "default off";
    }

    static void emptyNeverCached() throws Exception {
        Rig r = new Rig(3);
        try {
            r.steam.put("1", List.of());
            assert r.verify("1").equals("FAIL");
            r.boot();
            r.verify("1");
            assert r.fetches.get() == 2 && !r.file.exists() : "an empty list is never written: " + r.fetches.get();
        } finally { r.close(); }
    }

    static void failureNeverCached() throws Exception {
        Rig r = new Rig(3);
        try {
            r.failing.add("1");
            try { r.verify("1"); assert false : "stock throws"; } catch (java.io.IOException expected) { }
            assert !r.file.exists() : "a failed fetch is never written";
        } finally { r.close(); }
    }

    static void expiresAfterHours() throws Exception {
        Rig r = new Rig(2);
        try {
            r.steam.put("1", List.of("good"));
            r.verify("1");
            r.boot();
            r.clock += 2 * 3_600_000L;
            r.verify("1");
            assert r.fetches.get() == 1 : "exactly 2 h old is still fresh";
            r.boot();
            r.clock += 1;
            r.verify("1");
            assert r.fetches.get() == 2 : "2 h + 1 ms goes live";
        } finally { r.close(); }
    }

    static void failedCheckRefetches() throws Exception {
        Rig r = new Rig(3);
        try {
            ZbsKeys.seed("1", List.of("k1"));   // an earlier boot cached the old key
            r.boot();
            r.steam.put("1", List.of("good"));   // the author rotated the key
            int before = r.fetches.get();
            assert r.verify("1").equals("PASS") : "a stale key never decides alone";
            assert r.fetches.get() == before + 1 : "one live fetch";
            r.boot();
            assert ZbsKeys.cached("1").equals(List.of("good")) : "the cache holds the new list";
        } finally { r.close(); }
    }

    static void liveFailureNotRetried() throws Exception {
        Rig r = new Rig(3);
        try {
            r.steam.put("1", List.of("bad"));
            assert r.verify("1").equals("FAIL");
            assert r.fetches.get() == 1 && r.verifies.get() == 1 : "keys were live: no second try";
        } finally { r.close(); }
    }

    static void zbHashChangeDropsKeys() throws Exception {
        Rig r = new Rig(3);
        try {
            r.steam.put("1", List.of("good"));
            r.verify("1");
            assert r.file.exists();
            ZbsKeys.zbSha = () -> "zbB";
            r.boot();
            assert ZbsKeys.entries() == 0 : "another ZombieBuddy jar: nothing loaded";
            r.verify("1");
            assert r.fetches.get() == 2;
        } finally { r.close(); }
    }

    static void parallelSameKeys() throws Exception {
        Rig r = new Rig(0);
        try {
            AtomicInteger inFlight = new AtomicInteger(), max = new AtomicInteger();
            List<Object> sids = new ArrayList<>();
            for (int i = 0; i < 10; i++) { r.steam.put("s" + i, List.of("good", "k" + i)); sids.add("s" + i); }
            ZbsKeys.fetcher = sid -> {
                int n = inFlight.incrementAndGet();
                max.accumulateAndGet(n, Math::max);
                Thread.sleep(40);
                inFlight.decrementAndGet();
                return r.steam.get(sid.toString());
            };
            ZbsKeys.prefetch(sids);
            for (Object sid : sids) assert cast(hook(sid)).equals(r.steam.get(sid.toString())) : sid;
            assert max.get() > 1 && max.get() <= 8 : "fetches overlap but stay within 8: " + max.get();
        } finally { r.close(); }
    }

    /** A page that came back with no key (an error page behind a 200) is a failed fetch: the live fetch decides. */
    static void prefetchEmptyFallsBackLive() throws Exception {
        Rig r = new Rig(0);
        try {
            AtomicInteger n = new AtomicInteger();
            ZbsKeys.fetcher = sid -> n.incrementAndGet() == 1 ? List.of() : List.of("good");
            ZbsKeys.prefetch(List.of("s1"));
            assert cast(hook("s1")).equals(List.of("good")) : "empty prefetch -> live fetch";
            assert n.get() == 2;
        } finally { r.close(); }
    }

    /** Steam answers a burst with HTTP 429: a failed fetch is tried again after a pause before the failure is passed on. */
    static void prefetchFailureRetriesWithBackoff() throws Exception {
        Rig r = new Rig(0);
        try {
            ZbsKeys.pauseMs = 1;
            AtomicInteger n = new AtomicInteger();
            ZbsKeys.fetcher = sid -> { if (n.incrementAndGet() <= 2) throw new java.io.IOException("HTTP 429"); return List.of("good"); };
            assert cast(hook("s1")).equals(List.of("good")) : "two 429s, then the page";
            assert n.get() == 3;
            n.set(-100);
            try { hook("s2"); assert false : "a failure that does not go away reaches ZombieBuddy"; } catch (java.io.IOException expected) { }
        } finally { ZbsKeys.pauseMs = 1000; r.close(); }
    }

    /** Keys that came from the prefetch are not trusted to fail alone either: one live fetch, then the second verdict. */
    static void failedCheckRefetchesPrefetched() throws Exception {
        Rig r = new Rig(0);
        try {
            AtomicInteger n = new AtomicInteger();
            ZbsKeys.fetcher = sid -> n.incrementAndGet() == 1 ? List.of("bad") : List.of("good");
            ZbsKeys.prefetch(List.of("1"));
            assert r.verify("1").equals("PASS") : "a prefetched list that fails is checked again against a live one";
            assert n.get() == 2;
        } finally { r.close(); }
    }

    /** A cache that cannot be written is not a failed fetch: the page that was read is used. */
    static void storeFailureDoesNotFailTheFetch() throws Exception {
        Rig r = new Rig(3);
        try {
            File dir = java.nio.file.Files.createTempDirectory("zbskeys-dir").toFile();
            ZbsKeys.cacheFile = () -> dir;   // a directory: the atomic move onto it fails
            r.steam.put("1", List.of("good"));
            assert r.verify("1").equals("PASS") : "the fetched keys were used";
            assert r.fetches.get() == 1 : "no retry for a write failure: " + r.fetches.get();
        } finally { r.close(); }
    }

    /** Only Steam's rate limit is worth waiting for; a timeout or a 404 is tried once, as in stock. */
    static void retryOnlyOn429() throws Exception {
        Rig r = new Rig(0);
        try {
            ZbsKeys.pauseMs = 1;
            AtomicInteger n = new AtomicInteger();
            ZbsKeys.fetcher = sid -> { n.incrementAndGet(); throw new java.io.IOException("Connect timed out"); };
            try { hook("s1"); assert false; } catch (java.io.IOException expected) { }
            assert n.get() == 1 : "one attempt: " + n.get();
        } finally { ZbsKeys.pauseMs = 1000; r.close(); }
    }

    /** A prefetch that failed already tried (with its retries): its cause reaches ZombieBuddy, no second full fetch. */
    static void prefetchFailureIsRethrown() throws Exception {
        Rig r = new Rig(0);
        try {
            AtomicInteger n = new AtomicInteger();
            ZbsKeys.fetcher = sid -> { n.incrementAndGet(); throw new java.io.IOException("boom"); };
            ZbsKeys.prefetch(List.of("s1"));
            try { hook("s1"); assert false; } catch (java.io.IOException e) { assert e.getMessage().equals("boom"); }
            assert n.get() == 1 : "no second fetch: " + n.get();
        } finally { r.close(); }
    }

    /** An entry stamped in the future (a clock that was wrong) is not trusted past the cap. */
    static void futureEntryIsNotFresh() throws Exception {
        Rig r = new Rig(3);
        try {
            r.steam.put("1", List.of("good"));
            ZbsKeys.seed("1", List.of("good"));   // stamped now
            r.boot();
            r.clock -= 10 * 3_600_000L;   // the clock was corrected: the entry is 10 hours in the future
            r.verify("1");
            assert r.fetches.get() == 1 : "a future entry goes live: " + r.fetches.get();
        } finally { r.close(); }
    }

    static void checkAlwaysRuns() throws Exception {
        Rig r = new Rig(3);
        try {
            r.steam.put("1", List.of("good"));
            r.verify("1");
            r.boot();
            for (int i = 0; i < 3; i++) assert r.verify("1").equals("PASS");
            assert r.verifies.get() == 4 : "the verifier ran for every jar: " + r.verifies.get();
            assert r.fetches.get() == 1 : "and the page was read once";
        } finally { r.close(); }
    }

    static void sidsOfSkipsKnownAuthors() throws Exception {
        Class<?> sidC = Class.forName("me.zed_0xff.zombie_buddy.SteamWorkshop$SteamID64"), detC = Class.forName("me.zed_0xff.zombie_buddy.SteamWorkshop$ItemDetails"),
            banC = Class.forName("me.zed_0xff.zombie_buddy.SteamWorkshop$BanInfo"), ctxC = Class.forName("me.zed_0xff.zombie_buddy.Loader$ZBSContext"),
            authC = Class.forName("me.zed_0xff.zombie_buddy.KnownAuthors$AuthorEntry");
        Object a = sidC.getConstructor(long.class).newInstance(1L), b = sidC.getConstructor(long.class).newInstance(2L);
        java.lang.reflect.Constructor<?> dc = detC.getConstructor(banC, sidC);
        java.util.Map<Object, Object> details = new java.util.LinkedHashMap<>();
        details.put("i1", dc.newInstance(null, a));
        details.put("i2", dc.newInstance(null, b));
        details.put("i3", dc.newInstance(null, a));   // the same author twice
        Object known = authC.getConstructor().newInstance();
        authC.getField("keys").set(known, List.of("abcd"));
        java.util.Map<Object, Object> knownBy = java.util.Map.of(b, known);
        var ctor = ctxC.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object ctx = ctor.newInstance(details, knownBy);
        List<Object> sids = ZbsKeys.sidsOf(ctx);
        assert sids.size() == 1 && sids.get(0).equals(a) : "one unknown author, once: " + sids;
    }

    static void prefixSitesVerify() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nzbsFetchParallel=true\nzbsKeyCacheHours=1\n"));
        int n = 0;
        for (ZbTransform.Site s : ZbTransform.SITES) {
            if (!(s.key().contains("zbsFetchParallel") || s.key().contains("zbsKeyCacheHours"))) continue;
            String cls = s.cls().replace('.', '/');
            byte[] out = new ZbTransform(List.of(s)).transform(null, ClassLoader.getSystemClassLoader(), cls, null, null, ZbTransformTest.bytes(cls));
            assert out != null && java.lang.classfile.ClassFile.of().verify(out).isEmpty() : s.id() + " " + ZbTransform.status;
            n++;
        }
        assert n == 3 : n;
        Settings.load(SelfTest.write("enabled=true\n"));
    }
}
