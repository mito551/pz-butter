package pzbutter;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.TreeSet;

/** Spaces the handlers of listed Lua events to luaTickHz when the frame rate is higher. Main thread only. */
final class LuaTick {
    static final Guard guard = new Guard("luaTickHz");

    // handler flags
    private static final int MEASURED = 1, PINNED = 2, EVERY = 4, CHECKED = 8;
    // call kinds (low two bits of a call word)
    private static final int K_UNTRACKED = 0, K_MEASURE = 1, K_SKIPPED = 2;
    private static final int RING = 5;
    private static final long EMPTY = -1L;

    private static int hz;
    private static int maxStale = 8;
    private static long cheapNs = 20_000L;
    private static String[] eventNames = new String[0];
    private static String[] modList = new String[0];

    // frame clock
    private static long frame;
    private static double fps = 60;
    private static boolean havePrev;
    private static long prevNs;
    private static final long[] ring = new long[RING];
    private static final long[] scratch = new long[RING];
    private static int ringN;

    // handler table: tab[3i] key (EMPTY when free), tab[3i+1] last-run frame, tab[3i+2] cost EWMA ns; flags[i]
    private static long[] tab = new long[3 * 64];
    private static int[] flags = new int[64];
    private static int count;

    // event stack
    private static int[] evSlot = new int[16], evBase = new int[16], evNext = new int[16];
    private static int evTop;
    // call stack: calls[2p] = kind | slot<<2 | handler<<32 (tracked only), calls[2p+1] = start ns
    private static long[] calls = new long[2 * 64];
    private static int callTop;

    private static final IdentityHashMap<Object, Integer> slotCache = new IdentityHashMap<>();
    private static Object lastEvent;
    private static int lastSlot = -1;

    static {
        clearTable();
    }

    private LuaTick() {}

    static void init() {
        int hzv = Settings.enabled ? Settings.num("luaTickHz", 0, 0, 240) : 0;
        String[] evs = split(Settings.text("luaTickEvents", "OnTick,OnPlayerUpdate,OnTickEvenPaused"));
        int stale = Settings.num("luaTickMaxStaleFrames", 8, 1, 600);
        long cheap = Settings.num("luaTickCheapUs", 20, 0, 10000) * 1000L;
        String[] mods = split(Settings.text("luaTickModsEveryFrame", ""));
        configure(hzv, new TreeSet<>(Arrays.asList(evs)), stale, cheap, mods);
    }

    static void configure(int hzNew, Set<String> ev, int stale, long cheap, String... mods) {
        reset();
        hz = hzNew;
        maxStale = Math.max(1, stale);
        cheapNs = cheap;
        eventNames = new TreeSet<>(ev).toArray(new String[0]);
        modList = mods.clone();
        guard.on = hzNew > 0;
    }

    static void reset() {
        frame = 0;
        fps = 60;
        havePrev = false;
        ringN = 0;
        clearTable();
        evTop = 0;
        callTop = 0;
        slotCache.clear();
        lastEvent = null;
        lastSlot = -1;
    }

    static void setFpsForTest(double f) {
        fps = f;
    }

    static long frame() {
        return frame;
    }

    static void frameEnd(long nowNs) {
        frame++;
        if (havePrev) {
            long dt = nowNs - prevNs;
            if (dt > 0) {
                ring[(int) (ringN % RING)] = dt;
                ringN++;
            }
        }
        havePrev = true;
        prevNs = nowNs;
        if (ringN > 0) {
            int n = Math.min(ringN, RING);
            for (int i = 0; i < n; i++) {
                long v = ring[i];
                int j = i;
                while (j > 0 && scratch[j - 1] > v) {
                    scratch[j] = scratch[j - 1];
                    j--;
                }
                scratch[j] = v;
            }
            fps = 1e9 / scratch[n / 2];
        }
    }

    static boolean due(int slot, int handler, long frameNo) {
        if (!guard.on) return true;
        return dueAt(find(key(slot, handler), true), frameNo);
    }

    static void ran(int slot, int handler, long ns) {
        record(find(key(slot, handler), true), ns);
    }

    static void pin(int slot, int handler, String reason) {
        flags[find(key(slot, handler), true)] |= PINNED;
    }

    static void eventEnter(Object event) {
        if (evTop == evSlot.length) {
            int cap = evTop * 2;
            evSlot = Arrays.copyOf(evSlot, cap);
            evBase = Arrays.copyOf(evBase, cap);
            evNext = Arrays.copyOf(evNext, cap);
        }
        evSlot[evTop] = guard.on ? slotOf(event) : -1;
        evBase[evTop] = callTop;
        evNext[evTop] = 0;
        evTop++;
    }

    static void eventExit() {
        if (evTop > 0) evTop--;
    }

    static boolean callEnter(Object fn, boolean alreadySkipped) {
        int kind = K_UNTRACKED, slot = -1, h = 0;
        boolean skip = false;
        long start = 0;
        if (guard.on && evTop > 0 && evBase[evTop - 1] == callTop && evSlot[evTop - 1] >= 0) {
            slot = evSlot[evTop - 1];
            h = evNext[evTop - 1]++;
            int i = find(key(slot, h), true);
            if ((flags[i] & CHECKED) == 0) checkPath(i, fn);
            if (alreadySkipped) {
                kind = K_SKIPPED;
            } else if (!dueAt(i, frame)) {
                kind = K_SKIPPED;
                skip = true;
            } else {
                kind = K_MEASURE;
                start = System.nanoTime();
            }
        }
        if (2 * callTop + 2 > calls.length) calls = Arrays.copyOf(calls, calls.length * 2);
        int p = 2 * callTop;
        calls[p] = kind == K_UNTRACKED ? K_UNTRACKED : (kind | ((long) slot << 2) | ((long) h << 32));
        calls[p + 1] = start;
        callTop++;
        return skip;
    }

    static void callExit() {
        if (callTop == 0) return;
        callTop--;
        int p = 2 * callTop;
        long w = calls[p];
        if ((w & 3) == K_MEASURE) {
            int slot = (int) ((w >>> 2) & 0x3FFFFFFFL);
            int h = (int) (w >>> 32);
            ran(slot, h, System.nanoTime() - calls[p + 1]);
        }
    }

    // ---- internals ----

    private static long key(int slot, int handler) {
        return ((long) slot << 20) | handler;
    }

    private static int hash(long k) {
        return (int) ((k * 0x9E3779B97F4A7C15L) >>> 32);
    }

    private static void clearTable() {
        for (int i = 0; i < flags.length; i++) tab[3 * i] = EMPTY;
        count = 0;
    }

    /** Index of the key's entry; creates a zeroed one when asked, -1 when absent and not creating. */
    private static int find(long key, boolean create) {
        int mask = flags.length - 1;
        int i = hash(key) & mask;
        while (true) {
            long k = tab[3 * i];
            if (k == key) return i;
            if (k == EMPTY) {
                if (!create) return -1;
                if ((count + 1) * 2 > flags.length) {
                    grow();
                    return find(key, true);
                }
                tab[3 * i] = key;
                tab[3 * i + 1] = 0;
                tab[3 * i + 2] = 0;
                flags[i] = 0;
                count++;
                return i;
            }
            i = (i + 1) & mask;
        }
    }

    private static void grow() {
        long[] old = tab;
        int[] oldF = flags;
        int oldCap = oldF.length, cap = oldCap * 2, mask = cap - 1;
        tab = new long[3 * cap];
        flags = new int[cap];
        for (int i = 0; i < cap; i++) tab[3 * i] = EMPTY;
        for (int j = 0; j < oldCap; j++) {
            long k = old[3 * j];
            if (k == EMPTY) continue;
            int i = hash(k) & mask;
            while (tab[3 * i] != EMPTY) i = (i + 1) & mask;
            tab[3 * i] = k;
            tab[3 * i + 1] = old[3 * j + 1];
            tab[3 * i + 2] = old[3 * j + 2];
            flags[i] = oldF[j];
        }
    }

    private static void record(int i, long ns) {
        if ((flags[i] & MEASURED) == 0) {
            tab[3 * i + 2] = ns;
            flags[i] |= MEASURED;
        } else {
            tab[3 * i + 2] += (ns - tab[3 * i + 2]) >> 4;
        }
    }

    private static boolean dueAt(int i, long frameNo) {
        int f = flags[i];
        boolean every = (f & (PINNED | EVERY)) != 0 || (f & MEASURED) == 0 || tab[3 * i + 2] < cheapNs;
        if (!every) {
            int n = (int) Math.min(maxStale, Math.max(1L, Math.round(fps / hz)));
            if (frameNo - tab[3 * i + 1] < n) return false;
        }
        tab[3 * i + 1] = frameNo;
        return true;
    }

    private static void checkPath(int i, Object fn) {
        flags[i] |= CHECKED;
        String path;
        try {
            path = LuaBudget.pathOf.apply(fn);
        } catch (Throwable t) {
            return;
        }
        if (path == null) return;
        path = path.replace('\\', '/');   // Windows paths
        for (String m : modList) {
            if (path.contains("/" + m + "/")) {
                flags[i] |= EVERY;
                return;
            }
        }
    }

    private static int slotOf(Object event) {
        if (event == lastEvent) return lastSlot;
        Integer s = slotCache.get(event);
        if (s == null) {
            s = nameSlot(event);
            if (slotCache.size() >= 256) slotCache.clear();
            slotCache.put(event, s);
        }
        lastEvent = event;
        lastSlot = s;
        return s;
    }

    private static int nameSlot(Object event) {
        try {
            Object n = event.getClass().getField("name").get(event);
            if (n instanceof String name) {
                for (int i = 0; i < eventNames.length; i++) if (eventNames[i].equals(name)) return i;
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static String[] split(String s) {
        if (s == null) return new String[0];
        return Arrays.stream(s.split(",")).map(String::trim).filter(t -> !t.isEmpty()).toArray(String[]::new);
    }
}
