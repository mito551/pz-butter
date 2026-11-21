package pzbutter;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * zbsFetchParallel and zbsKeyCacheHours (Plan 30 Task 6, spec 6.11.3). ZombieBuddy's {@code ZBSVerifier.verify} reads an author's
 * {@code JavaModZBS} keys from the Steam profile page ({@code fetchJavaModZBSHexesFromSteam}), one author at a time. Here every unknown
 * author's page is fetched at once up front, and a successful list can be kept for at most 6 hours. The Ed25519 check of every jar still runs on
 * every boot: only the page download is skipped. A jar that fails against cached keys is verified again against a live list before ZombieBuddy sees
 * the failure. Public with public static methods: ZombieBuddy's classes call them.
 */
public final class ZbsKeys {
    private ZbsKeys() {}

    static final Guard par = new Guard("zbsFetchParallel"), cache = new Guard("zbsKeyCacheHours");
    static final int POOL = 4, MAX_HOURS = 6;   // 8 at once drew HTTP 429 from Steam
    static volatile long pauseMs = 1000;   // test seam: the pause before a failed fetch is tried again

    interface Fetcher { List<String> fetch(Object sid) throws Exception; }
    interface Verifier { Object verify(Path jar, Path zbs, String s, Object sid, Map<?, ?> known) throws Throwable; }

    // Seams: the real ZombieBuddy by default; the test swaps them.
    static volatile Fetcher fetcher = ZbsKeys::realFetch;
    static volatile Verifier verifier = ZbsKeys::realVerify;
    static volatile Predicate<Object> isPass = o -> o instanceof me.zed_0xff.zombie_buddy.ZBSVerifier.ValidSignature;
    static volatile Supplier<Long> now = System::currentTimeMillis;
    static volatile Supplier<File> cacheFile = () -> Dirs.state("zbskeys.txt");
    static volatile Supplier<String> zbSha = ZbScan::realZbSha;

    private static final java.util.concurrent.atomic.AtomicInteger live = new java.util.concurrent.atomic.AtomicInteger(), failed = new java.util.concurrent.atomic.AtomicInteger(),
        fromCache = new java.util.concurrent.atomic.AtomicInteger(), prefetchedN = new java.util.concurrent.atomic.AtomicInteger();

    /** One log line at world entry. */
    public static void report() {
        if (live.get() + failed.get() + fromCache.get() + prefetchedN.get() > 0)
            try { Log.say("zbs keys: " + prefetchedN.get() + " authors prefetched, " + live.get() + " pages read, " + failed.get() + " failed, " + fromCache.get() + " from the cache"); } catch (Throwable ignored) {}
    }

    private record Cached(long at, List<String> keys) {}

    private static final ThreadLocal<Boolean> inFetch = ThreadLocal.withInitial(() -> false), inVerify = ThreadLocal.withInitial(() -> false), inContext = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<String> servedFromCache = new ThreadLocal<>();
    private static final Map<String, CompletableFuture<List<String>>> prefetched = new ConcurrentHashMap<>();
    private static final Set<String> forceLive = ConcurrentHashMap.newKeySet();
    private static Map<String, Cached> disk;   // loaded once per boot; guarded by this class

    /** Reads the two keys into the guards (premain). */
    static void arm() {
        par.arm();
        cache.on = Settings.enabled && hours() > 0;
    }

    /** The cache lifetime: the setting clamped to 0..6. */
    static int hours() { return Settings.num("zbsKeyCacheHours", 0, 0, MAX_HOURS); }

    // ---- sites ----

    /** Site ZBSVerifier.fetchJavaModZBSHexesFromSteam(SteamID64): the key list from the cache or the prefetch, else a live fetch here (stock exceptions). */
    public static Object fetch(Object sid) throws Throwable {
        if (inFetch.get() || sid == null || !(par.on || cache.on)) return null;
        String k = sid.toString();
        Throwable prefetchFailure = null;
        if (!forceLive.remove(k)) {
            try {
                List<String> c = fromCache(k);
                if (c != null) return c;
                var f = par.on ? prefetched.get(k) : null;
                if (f != null) {
                    try {
                        List<String> got = f.get();
                        if (got != null && !got.isEmpty()) { servedFromCache.set(k); return got; }   // not live on this thread: a failed check asks again
                    } catch (ExecutionException failed) {
                        // the prefetch already tried (with its retries): its cause is what stock would have thrown, no second full fetch
                        Throwable cause = failed.getCause();
                        prefetchFailure = cause instanceof java.util.concurrent.CompletionException ce && ce.getCause() != null ? ce.getCause() : cause;
                    }
                }
            } catch (Throwable t) { fail(par, t); }
        }
        if (prefetchFailure != null) throw prefetchFailure;
        return live(k, sid);
    }

    /** Site ZBSVerifier.verify(5 args): the original once; a failure against cached keys is verified again against a live list. */
    public static Object verify(Path jar, Path zbs, String s, Object sid, Map<?, ?> known) throws Throwable {
        if (inVerify.get() || !(cache.on || par.on)) return null;
        servedFromCache.remove();
        Object r = call(jar, zbs, s, sid, known);
        String served = servedFromCache.get();
        servedFromCache.remove();
        if (served == null || isPass.test(r)) return r;
        try { drop(served); forceLive.add(served); } catch (Throwable t) { fail(cache, t); return r; }
        return call(jar, zbs, s, sid, known);
    }

    private static Object call(Path jar, Path zbs, String s, Object sid, Map<?, ?> known) throws Throwable {
        inVerify.set(true);
        try { return verifier.verify(jar, zbs, s, sid, known); }
        finally { inVerify.set(false); }
    }

    /** Site Loader.loadZBSContext(Iterable): the original's context, after the key pages of its unknown authors are on their way. */
    public static Object context(Iterable<?> items) throws Throwable {
        if (inContext.get() || !par.on) return null;
        Object ctx;
        inContext.set(true);
        try { ctx = realContext(items); }
        finally { inContext.set(false); }
        try { prefetch(sidsOf(ctx)); } catch (Throwable t) { fail(par, t); }
        return ctx;
    }

    private static void fail(Guard g, Throwable t) {
        try { Log.say("zbs keys failure: " + t); } catch (Throwable ignored) {}
        g.fail(t);
    }

    // ---- fetch, prefetch, cache ----

    /** The page, read here and now; a normal return with at least one key is kept (when the cache is on). */
    private static List<String> live(String k, Object sid) throws Exception {
        inFetch.set(true);
        try {
            for (int attempt = 0; ; attempt++) {
                try {
                    List<String> r = fetcher.fetch(sid);
                    live.incrementAndGet();
                    try { store(k, r); } catch (Throwable t) { fail(cache, t); }   // a cache that cannot be written is not a failed fetch
                    return r;
                } catch (Exception e) {
                    if (attempt >= 2 || !rateLimited(e)) { failed.incrementAndGet(); throw e; }   // only Steam's HTTP 429 is worth a pause; anything else is tried once, as in stock
                    try { Thread.sleep(pauseMs * (attempt + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); failed.incrementAndGet(); throw e; }
                }
            }
        } finally { inFetch.set(false); }
    }

    private static boolean rateLimited(Exception e) { return e.getMessage() != null && e.getMessage().contains("429"); }

    /** Starts every author's fetch, at most POOL at a time; a fresh cache entry is not fetched. */
    static void prefetch(Collection<Object> sids) {
        if (!par.on || sids.isEmpty()) return;
        ExecutorService ex = Executors.newFixedThreadPool(Math.min(POOL, sids.size()), r -> {
            Thread t = new Thread(r, "PZButter zbsFetch");
            t.setDaemon(true);
            return t;
        });
        for (Object sid : sids) {
            String k = sid.toString();
            if (fresh(k) != null) continue;
            prefetchedN.incrementAndGet();
            prefetched.computeIfAbsent(k, x -> CompletableFuture.supplyAsync(() -> {
                try { return live(k, sid); }
                catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
            }, ex));
        }
        ex.shutdown();   // the queued fetches still run
    }

    /** The unknown authors of a ZBSContext: each workshop item's creator, minus authors whose keys ZombieBuddy already knows. */
    static List<Object> sidsOf(Object ctx) throws Exception {
        Map<?, ?> details = (Map<?, ?>) accessor(ctx, "workshopDetailsById"), known = (Map<?, ?>) accessor(ctx, "knownAuthorsBySteamId");
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object d : details.values()) {
            Object sid = d == null ? null : accessor(d, "creatorSteamId64");
            if (sid == null || out.containsKey(sid.toString())) continue;
            Object entry = known == null ? null : known.get(sid);
            if (entry != null && entry.getClass().getField("keys").get(entry) instanceof List<?> l && !l.isEmpty()) continue;
            out.put(sid.toString(), sid);
        }
        return new ArrayList<>(out.values());
    }

    private static Object accessor(Object o, String name) throws Exception {
        Method m = o.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(o);
    }

    private static List<String> fresh(String k) {
        if (!cache.on) return null;
        long life = hours() * 3_600_000L;
        Cached c;
        synchronized (ZbsKeys.class) { c = load().get(k); }
        if (c == null) return null;
        long age = now.get() - c.at();
        return age >= 0 && age <= life ? c.keys() : null;   // an entry stamped in the future (a clock that was wrong) is not trusted
    }

    private static List<String> fromCache(String k) {
        List<String> c = fresh(k);
        if (c != null) { servedFromCache.set(k); fromCache.incrementAndGet(); }
        return c;
    }

    private static void store(String k, List<String> keys) throws IOException {
        if (!cache.on || keys == null || keys.isEmpty()) return;
        synchronized (ZbsKeys.class) {
            load().put(k, new Cached(now.get(), List.copyOf(keys)));
            save();
        }
    }

    private static void drop(String k) throws IOException {
        synchronized (ZbsKeys.class) { if (load().remove(k) != null) save(); }
    }

    // ---- the file: "zb <sha>" then "<sid> <epochMs> <hex>,<hex>..." ----

    private static Map<String, Cached> load() {
        if (disk != null) return disk;
        disk = new LinkedHashMap<>();
        try {
            File f = cacheFile.get();
            if (!f.isFile()) return disk;
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals("zb " + zbSha.get())) return disk;   // another ZombieBuddy jar: drop every entry
            for (String l : lines.subList(1, lines.size())) {
                String[] p = l.split(" ");
                if (p.length != 3 || p[2].isEmpty()) continue;
                disk.put(p[0], new Cached(Long.parseLong(p[1]), List.of(p[2].split(","))));
            }
        } catch (Throwable t) { disk.clear(); }
        return disk;
    }

    private static void save() throws IOException {
        File f = cacheFile.get();
        f.getParentFile().mkdirs();
        StringBuilder sb = new StringBuilder("zb ").append(zbSha.get()).append('\n');
        for (var e : disk.entrySet()) sb.append(e.getKey()).append(' ').append(e.getValue().at()).append(' ').append(String.join(",", e.getValue().keys())).append('\n');
        Path tmp = Files.createTempFile(f.getParentFile().toPath(), "zbk", ".tmp");
        Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    // ---- tests ----

    /** A new process: memory gone, the file stays. */
    static synchronized void reset() {
        disk = null;
        prefetched.clear();
        forceLive.clear();
        servedFromCache.remove();
    }

    static synchronized int entries() { return load().size(); }

    static synchronized List<String> cached(String k) { Cached c = load().get(k); return c == null ? null : c.keys(); }

    static synchronized void seed(String k, List<String> keys) throws IOException {
        load().put(k, new Cached(now.get(), keys));
        save();
    }

    static void restoreSeams() {
        fetcher = ZbsKeys::realFetch;
        verifier = ZbsKeys::realVerify;
        isPass = o -> o instanceof me.zed_0xff.zombie_buddy.ZBSVerifier.ValidSignature;
        now = System::currentTimeMillis;
        cacheFile = () -> Dirs.state("zbskeys.txt");
        zbSha = ZbScan::realZbSha;
        reset();
    }

    // ---- the real ZombieBuddy ----

    @SuppressWarnings("unchecked")
    private static List<String> realFetch(Object sid) throws Exception {
        Method m = me.zed_0xff.zombie_buddy.ZBSVerifier.class.getDeclaredMethod("fetchJavaModZBSHexesFromSteam", sid.getClass());
        m.setAccessible(true);
        try { return (List<String>) m.invoke(null, sid); }
        catch (java.lang.reflect.InvocationTargetException e) { if (e.getCause() instanceof Exception x) throw x; throw e; }
    }

    private static Object realVerify(Path jar, Path zbs, String s, Object sid, Map<?, ?> known) throws Throwable {
        Method m = me.zed_0xff.zombie_buddy.ZBSVerifier.class.getMethod("verify", Path.class, Path.class, String.class, sid == null ? me.zed_0xff.zombie_buddy.SteamWorkshop.SteamID64.class : sid.getClass(), Map.class);
        try { return m.invoke(null, jar, zbs, s, sid, known); }
        catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
    }

    private static Object realContext(Iterable<?> items) throws Throwable {
        Method m = me.zed_0xff.zombie_buddy.Loader.class.getDeclaredMethod("loadZBSContext", Iterable.class);
        m.setAccessible(true);
        try { return m.invoke(null, items); }
        catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
    }
}
