package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.ConcurrentHashMap;

import se.krka.kahlua.vm.KahluaTable;

/**
 * luaIndexCache + luaMetaKeyVersion (Plan 34 L-INDEX): a miss in an instance's own map walks the {@code __index} chain through the class tables
 * (stock KahluaThread.tableget). The answer of that walk depends only on the instance's metatable, so it is kept on the metatable (a
 * ConcurrentHashMap key -> entry in the injected field pzb$icache). An entry is valid while neither the global meta version nor the key's bucket
 * version moved. Every table the walk reads is marked (pzb$meta) first; the rewritten write paths of a marked table bump: a write to key K the
 * bucket of K (1,024 buckets), a write to "__index", a wipe, a load or a setMetatable the global version. setmetatable on an unmarked table (every
 * constructor) bumps nothing, and a class that keeps a counter flushes only its counter's bucket. A function {@code __index} or anything that is not
 * a plain table ends the cacheable chain: the stock walk runs ({@link #UNHANDLED}). String keys only. Core.debug keeps the stock walk.
 */
public final class LuaIndex {
    private LuaIndex() {}

    public static final Guard guard = new Guard("luaIndexCache");
    /** get() answer: the stock code must run. */
    public static final Object UNHANDLED = new Object();
    /** Standing for a cached nil. */
    public static final Object NIL = new Object();
    static final int BUCKETS = 1024, LIMIT = 100;
    public static volatile boolean on;

    private static final int[] bucket = new int[BUCKETS];
    private static final VarHandle B = MethodHandles.arrayElementVarHandle(int[].class);
    private static int global;
    private static final VarHandle G;
    static {
        try { G = MethodHandles.lookup().findStaticVarHandle(LuaIndex.class, "global", int.class); }
        catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    /** The injected fields of the table class (bound at init, or by a test for a rewritten copy). */
    private static VarHandle META, ICACHE;

    private record Entry(int g, int b, Object v) {}

    // ---- called by the rewritten KahluaTableImpl (marked tables only) ----

    /** A write to key k of a marked table. */
    public static void touch(Object k) {
        if (k instanceof String s) {
            if (s.equals("__index")) bump();
            else B.getAndAdd(bucket, s.hashCode() & (BUCKETS - 1), 1);
        }
    }

    /** wipe, load or setMetatable of a marked table. */
    public static void bump() { G.getAndAdd(1); }

    // ---- the lookup ----

    static void bind(Class<?> table) throws ReflectiveOperationException {
        var lookup = MethodHandles.publicLookup();
        klass = null;
        META = lookup.unreflectVarHandle(table.getField("pzb$meta"));
        ICACHE = lookup.unreflectVarHandle(table.getField("pzb$icache"));
        klass = table;
    }

    static void init() {
        guard.arm();
        on = false;
        if (!guard.on) return;
        try { bind(se.krka.kahlua.j2se.KahluaTableImpl.class); on = true; }
        catch (Throwable t) { guard.on = false; Log.say("luaIndexCache off: the table class has no index fields (the rewrite did not apply)"); }
    }

    private static Class<?> klass;

    private static boolean plain(Object t) { Class<?> k = klass; return k != null && k.isInstance(t); }

    private static void mark(Object t) { META.set(t, 1); }

    /** The value of {@code key} through the {@code __index} chain of {@code table}'s metatable, or UNHANDLED. */
    public static Object get(Object table, Object key) {
        if (!(table instanceof KahluaTable o) || !(key instanceof String) || !plain(table)) return UNHANDLED;
        Object v = o.rawget(key);
        if (v != null) return v;
        Object mt = o.getMetatable();
        if (!plain(mt)) return UNHANDLED;
        @SuppressWarnings("unchecked") var cache = (ConcurrentHashMap<String, Entry>) ICACHE.get(mt);
        if (cache == null) {
            cache = new ConcurrentHashMap<>();
            mark(mt);
            if (!ICACHE.compareAndSet(mt, null, cache)) { @SuppressWarnings("unchecked") var other = (ConcurrentHashMap<String, Entry>) ICACHE.get(mt); cache = other; }
        }
        int g = (int) G.getVolatile(), b = (int) B.getVolatile(bucket, key.hashCode() & (BUCKETS - 1));
        Entry e = cache.get(key);
        if (e != null && e.g == g && e.b == b) return e.v == NIL ? null : e.v == UNHANDLED ? UNHANDLED : e.v;
        Object r = walk((KahluaTable) mt, key);
        cache.put((String) key, new Entry(g, b, r == null ? NIL : r));
        return r;
    }

    /** What stock does after the instance's own miss: tables only, marking every one it reads before reading it. */
    static Object walk(KahluaTable mt, Object key) {
        mark(mt);
        Object cur = mt.rawget("__index");
        for (int i = 1; i < LIMIT; i++) {
            if (cur == null) return null;                             // no __index: a table answers nil
            if (!(cur instanceof KahluaTable ct) || !plain(cur)) return UNHANDLED;   // a function or a foreign object: stock calls it
            mark(cur);
            Object v = ct.rawget(key);
            if (v != null) return v;
            Object m2 = ct.getMetatable();
            if (m2 == null) return null;
            if (!(m2 instanceof KahluaTable mt2) || !plain(m2)) return UNHANDLED;
            mark(m2);
            cur = mt2.rawget("__index");
        }
        return UNHANDLED;                                             // stock's "loop in gettable"
    }

    static long globalForTest() { return (int) G.getVolatile(); }

    static int[] bucketsForTest() { return bucket.clone(); }

    static void resetForTest() {
        java.util.Arrays.fill(bucket, 0);
        G.setVolatile(0);
        META = ICACHE = null;
        klass = null;
    }
}
