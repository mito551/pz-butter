package pzbutter;

/** KP-5: skip damnlib's per-square LoadGridsquare handler for squares that are no spawn point. */
public final class DamnGate {
    private DamnGate() {}

    /** SHA-256 of damnlib's known DAMN_Spawns.lua (Workshop 3171167894, 42.20, checked 2026-11-18). */
    static final String KNOWN_SHA = "b77ae1f8adeaac04cd951b37171417778807875d5ae98c5b1cd79caa3a2c958a";

    /** The same file as PZButter_DamnSpawns replaces it: its handler, too, only acts on squares in DAMN.Spawns.byLocation. */
    static final String OUR_SHA = "37f142bd56251c164e762d6daf1da02e74734b6489398a36d87e2b5e07f6e7a9";

    static boolean known(String sha) { return KNOWN_SHA.equals(sha) || OUR_SHA.equals(sha); }

    static Object handler;

    /**
     * An updated file is followed when its handler is still {@code function(square) DAMN.Spawns:checkSquare(square) end}:
     * three names and six instructions. Anything else in it would be skipped with it, so it stays unbound.
     */
    static boolean sameShape(Object[] constants, int instructions) {
        return instructions == 6 && constants.length == 3 && "DAMN".equals(constants[0])
            && "Spawns".equals(constants[1]) && "checkSquare".equals(constants[2]);
    }

    static final long EMPTY = Long.MIN_VALUE;   // pack(Integer.MIN_VALUE, 0); add() ignores that pair
    static long[] table = filled(64);
    static int size;

    static long pack(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }
    static int slot(long k, int mask) { return (int) ((k * 0x9E3779B97F4A7C15L) >>> 32) & mask; }   // linear probe from here

    // ponytail: main-thread only (LuaPatches.Call advice and Lua-fed index); add a lock if a Java caller appears
    static void add(int x, int y) {
        long k = pack(x, y);
        if (k == EMPTY) return;
        if (contains(x, y)) return;
        if ((size + 1) * 2 > table.length) {
            long[] old = table;
            table = filled(old.length * 2);
            for (long v : old) if (v != EMPTY) put(v);
        }
        put(k);
        size++;
    }

    static void put(long k) {
        int mask = table.length - 1;
        int i = slot(k, mask);
        while (table[i] != EMPTY) i = (i + 1) & mask;
        table[i] = k;
    }

    static boolean contains(int x, int y) {
        long k = pack(x, y);
        int mask = table.length - 1;
        int i = slot(k, mask);
        while (table[i] != EMPTY) {
            if (table[i] == k) return true;
            i = (i + 1) & mask;
        }
        return false;
    }

    static boolean decide(Object fn, int x, int y) {
        return handler != null && fn == handler && !contains(x, y);
    }

    /** LuaCaller.protectedCallVoid entry: true skips the call. Common path is one compare. */
    static boolean skip(Object fn, Object[] args) {
        try {
            if (fn != handler || handler == null) return false;
            if (args == null || args.length == 0 || !(args[0] instanceof zombie.iso.IsoGridSquare sq)) return false;
            return decide(fn, sq.getX(), sq.getY());
        } catch (Throwable t) { return false; }
    }

    static void bind(Object closure) { handler = closure; }

    static void clear() {
        for (int i = 0; i < table.length; i++) table[i] = EMPTY;   // no Arrays.fill: HookShapeTest wants no open JDK calls
        size = 0;
        handler = null;
    }

    private static long[] filled(int n) {
        long[] a = new long[n];
        for (int i = 0; i < n; i++) a[i] = EMPTY;
        return a;
    }
}
