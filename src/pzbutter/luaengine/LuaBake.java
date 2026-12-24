package pzbutter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * luaBake (plan lua-bake-cache, Tasks 2 and 4): remembers the main chunk of every Lua file the game loads, then compiles every function in
 * them that the luaJit compiler accepts, in the background after the world starts, so the next session finds them all in the class cache.
 */
final class LuaBake {
    private LuaBake() {}

    /** Tests: null follows the settings. */
    static volatile Boolean forceWanted;
    private static final Set<Prototype> ROOTS = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private static final java.util.concurrent.ConcurrentHashMap<String, Prototype> BY_PREKEY = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean started;

    static boolean wanted() {
        Boolean f = forceWanted;
        if (f != null) return f;
        return Settings.flag("luaBake") && LuaJit.guard.on && !LuajitCoord.active();
    }

    /** LuaCompiler.loadis / loadstring exit. Never throws. */
    static void collect(Object closure) {
        try {
            if (closure instanceof LuaClosure c && wanted()) ROOTS.add(c.prototype);
        } catch (Throwable t) { /* a bake is an optimisation only */ }
    }

    /** Records a loaded Lua file keyed by LuaPrecompile.preKey for per-file bundling + zero-parse boot cache. */
    static void recordFile(String preKey, Prototype root) {
        if (preKey != null && root != null && wanted()) BY_PREKEY.putIfAbsent(preKey, root);
    }

    static List<Prototype> roots() {
        synchronized (ROOTS) { return new ArrayList<>(ROOTS); }
    }

    static void reset() { ROOTS.clear(); BY_PREKEY.clear(); started = false; forceWanted = null; }

    /** The root and every function nested in it, depth first. */
    static List<Prototype> flatten(Prototype root) {
        List<Prototype> out = new ArrayList<>();
        walk(root, out);
        return out;
    }

    private static void walk(Prototype p, List<Prototype> out) {
        out.add(p);
        if (p.prototypes != null) for (Prototype q : p.prototypes) walk(q, out);
    }

    /** Once, after the world started: one low-priority thread bakes everything collected so far. */
    static void start() {
        if (started || !wanted()) return;
        started = true;
        LuaJitCache.ensure();
        if (!LuaJitCache.keep) return;   // a usable cache is attached and frozen: nothing to add this session
        LuaJitCache.minToSave = 1;
        Thread t = Threads.daemon(() -> {
            try {
                long cap = (long) Settings.num("luaBakeMaxMb") << 20;
                long maxBytes = cap <= 0 ? 32L << 20 : cap;
                if (LuaJitCache.wovenServes() && !BY_PREKEY.isEmpty()) {
                    long t0 = System.nanoTime();
                    String gen = LuaJitCache.generation();
                    LuaBundleCompiler.BatchResult batch = LuaBundleCompiler.compileBatch(new java.util.HashMap<>(BY_PREKEY), gen, maxBytes);
                    if (batch.filesCompiled() > 0) {
                        LuaJitCache.recordBundles(batch.classes(), batch.resources());
                        Log.say("luaBake: bundled " + batch.filesCompiled() + " files (" + batch.functionsCompiled() + " functions, "
                            + batch.functionsSplit() + " split, " + batch.functionsSkipped() + " skipped) in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
                    }
                    return;
                }
                List<Prototype> all = new ArrayList<>();
                for (Prototype r : roots()) all.addAll(flatten(r));
                int n = run(all, 20, cap <= 0 ? 16L << 20 : cap, 50);
                Log.say("luaBake: " + n + " functions compiled from " + all.size() + ", " + (LuaJitCache.keptBytes.get() >> 10) + " KB");
            } catch (Throwable x) { Log.say("luaBake: " + x); }
        }, "pzb-luabake");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /**
     * Compiles the functions entered at least minEntries times this session, most entered first, until the classes of this session pass maxBytes;
     * pauses 5 ms after every perTick compiles. Returns how many classes it made. A function nobody called costs a class load for nothing,
     * and a mod list's later sessions add the functions they enter (the cache grows).
     */
    static int run(List<Prototype> all, int perTick, long maxBytes, int minEntries) throws InterruptedException {
        List<Prototype> todo = new ArrayList<>();
        for (Prototype p : all) if (LuaJit.entries(p) >= minEntries && LuaJit.jit(p) == null) todo.add(p);
        todo.sort((a, b) -> Integer.compare(LuaJit.entries(b), LuaJit.entries(a)));
        int made = 0, sinceSleep = 0;
        for (Prototype p : todo) {
            if (LuaJitCache.keptBytes.get() >= maxBytes) break;
            if (LuaJit.jit(p) != null || LuaJitCache.wasDeclined(LuaJitCompiler.key(p))) continue;
            if (LuaJit.compileNow(p) != null) {
                made++;
                if (++sinceSleep >= perTick) { sinceSleep = 0; Thread.sleep(5); }
            }
        }
        return made;
    }
}
