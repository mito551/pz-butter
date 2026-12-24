package pzbutter;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.TreeSet;

// TODO: Variant rounds (V-004)
/** Spaces the handlers of listed Lua events to luaTickHz when the frame rate is higher. Main thread only. */
final class LuaTick {
    static final Guard guard = new Guard("luaTickHz");
    static { FrameEnd.join(guard, now -> { if (guard.on) frameEnd(now); }); }

    // handler flags
    static final int MEASURED = 1, PINNED = 2, EVERY = 4, FORCED = 16, CAPPED = 32, WAKE = 64;
    // call kinds (low two bits of a call word)
    private static final int K_UNTRACKED = 0, K_MEASURE = 1, K_SKIPPED = 2;
    private static final int RING = 5;
    private static final long EMPTY = -1L;

    private static int hz;
    private static boolean stagger, costAware, scanOn;
    private static Set<String> scanKinds = Set.of();
    private static int maxStale = 8;
    private static long cheapNs = 20_000L;
    private static String[] eventNames = new String[0];
    private static String[] modList = new String[0], cappedList = new String[0];
    private static long maxStaleNs = 250_000_000L;
    private static boolean wakeOn;
    static java.util.function.BooleanSupplier inputNow = InputWake::active;
    private static long[] lastRunNs = new long[64];  // the frame time the handler last ran
    private static int[] runs = new int[64];         // per handler, so that handlers taking turns do not share a sampling phase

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
    /** identityHashCode of the function whose bits an entry holds: the same function again needs no lookup of its path and scan. */
    private static int[] fnHash = new int[64];
    private static long[] dueFrame = new long[64];   // stagger: the frame the handler is next due on
    private static long[] lastFire = new long[64];   // the handler's event fire count when it last ran (0: never)
    private static long[] slotFires = new long[0];   // per event slot: how many times the event fired
    // game-time compensation per call-stack entry: GameTime.perObjectMultiplier before the call, NaN when the call was not scaled
    private static float[] savedPom = new float[64];
    private static int scaledCalls;
    private static float basePom;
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
        int hzv = Settings.enabled ? Settings.num("luaTickHz") : 0;
        String[] evs = split("OnTick,OnPlayerUpdate,OnTickEvenPaused");
        int stale = 8;
        long cheap = 20 * 1000L;
        String[] mods = split(Settings.text("luaTickModsEveryFrame"));
        configure(hzv, new TreeSet<>(Arrays.asList(evs)), stale, cheap, mods);
        maxStaleNs = Settings.num("luaTickMaxStaleMs") * 1_000_000L;
        cappedList = split(Settings.text("luaTickModsCapped"));
        setWake(Settings.flag("luaTickInputWake"));
        slackOn = Settings.flag("luaTickSlack");
        stagger = Settings.flag("luaTickStagger");
        costAware = Settings.flag("luaTickCostAware");
        setScan(Settings.flag("luaTickScan"), new TreeSet<>(Arrays.asList(split(LuaTickScan.KINDS))));
    }

    static void setScan(boolean on, Set<String> kinds) {
        scanOn = on;
        scanKinds = kinds;
    }

    /** Test view: the frame the handler is next due on (stagger). */
    static long dueFrameOf(int slot, int handler) {
        int i = find(key(slot, handler), false);
        return i < 0 ? -1 : dueFrame[i];
    }

    static void setWake(boolean on) { wakeOn = on; }

    static void setStagger(boolean staggerOn, boolean costAwareOn) {
        stagger = staggerOn;
        costAware = costAwareOn;
    }

    static void configure(int hzNew, Set<String> ev, int stale, long cheap, String... mods) {
        reset();
        hz = hzNew;
        stagger = false;
        costAware = false;
        scanOn = false;
        maxStale = Math.max(1, stale);
        maxStaleNs = 250_000_000L;
        cappedList = new String[0];
        wakeOn = false;
        cheapNs = cheap;
        eventNames = new TreeSet<>(ev).toArray(new String[0]);
        modList = mods.clone();
        guard.on = hzNew > 0;
        splitOn = Settings.flag("devLuaTickSplit");
    }

    static void reset() {
        frame = 0;
        fps = 60;
        havePrev = false;
        ringN = 0;
        clearTable();
        loads = new Load[0];
        evTop = 0;
        callTop = 0;
        slotCache.clear();
        fnBits.clear();
        slotFires = new long[0];
        slotCalls = new int[0];
        scaledCalls = 0;
        lastEvent = null;
        lastSlot = -1;
    }

    static void setFpsForTest(double f) {
        fps = f;
    }

    static long frame() {
        return frame;
    }

    // ---- devLuaTickSplit: who skips the handler calls (diagnostic, changes nothing) ----
    static boolean splitOn;
    private static long[] splitCnt = new long[0];

    /** Counts one call of event {@code slot}: kind 0 ran, 1 skipped by LuaBudget before luaTick looked, 2 skipped by luaTick. */
    private static void split(int slot, int kind) {
        if (3 * slot + 3 > splitCnt.length) splitCnt = Arrays.copyOf(splitCnt, Math.max(3 * slot + 3, 3 * eventNames.length));
        splitCnt[3 * slot + kind]++;
    }

    // per frame: time inside handlers luaTick let run (worst frame of the 600), and how big the stand-in multipliers k were
    private static long frameRunNs, maxFrameNs, maxRunNs;
    private static boolean maxRunScaled;
    private static Object maxRunFn;
    private static Object[] splitFn;   // the function of each call in flight, kept only while the split is on
    private static final long[] kHist = new long[5];   // k = 2, 3, 4-7, 8-15, 16 and more

    private static String pathOfFn(Object fn) {
        try { String p = fn == null ? null : LuaBudget.pathOf.apply(fn); return p == null ? "unknown handler" : p; } catch (Throwable t) { return "unknown handler"; }
    }

    private static void splitK(int k) { kHist[k < 4 ? k - 2 : k < 8 ? 2 : k < 16 ? 3 : 4]++; }

    private static void splitFrame() { if (frameRunNs > maxFrameNs) maxFrameNs = frameRunNs; frameRunNs = 0; }

    private static void splitReport() {
        Log.say("devLuaTickSplit: worst frame " + maxFrameNs / 1000 + " us in luaTick-run handlers, worst single run " + maxRunNs / 1000 + " us (" + (maxRunScaled ? "with a stand-in multiplier" : "at the normal multiplier") + ", " + pathOfFn(maxRunFn) + "); stand-in multiplier k=2: " + kHist[0] + ", 3: " + kHist[1] + ", 4-7: " + kHist[2] + ", 8-15: " + kHist[3] + ", 16+: " + kHist[4]);
        maxFrameNs = maxRunNs = 0;
        maxRunFn = null;
        Arrays.fill(kHist, 0);
        for (int s = 0; 3 * s + 3 <= splitCnt.length; s++) {
            long r = splitCnt[3 * s], b = splitCnt[3 * s + 1], t = splitCnt[3 * s + 2];
            if (r + b + t > 0) Log.say("devLuaTickSplit: " + (s < eventNames.length ? eventNames[s] : "slot " + s) + ": " + r + " ran, " + b + " skipped by LuaBudget, " + t + " skipped by luaTick, in the last 600 frames");
        }
        Arrays.fill(splitCnt, 0);
    }

    static void frameEnd(long nowNs) {
        frame++;
        if (splitOn) { splitFrame(); if (frame % 600 == 0) splitReport(); }
        if (stagger && guard.on && frame % REBALANCE == 0) for (int s = 0; s < eventNames.length; s++) rebalance(s);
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
        flags[find(key(slot, handler), true)] |= FORCED;
    }

    static void eventEnter(Object event) {
        if (evTop == evSlot.length) {
            int cap = evTop * 2;
            evSlot = Arrays.copyOf(evSlot, cap);
            evBase = Arrays.copyOf(evBase, cap);
            evNext = Arrays.copyOf(evNext, cap);
        }
        evSlot[evTop] = guard.on ? slotOf(event) : -1;
        int fired = evSlot[evTop];
        if (fired >= 0) {
            if (fired >= slotFires.length) slotFires = Arrays.copyOf(slotFires, Math.max(fired + 1, eventNames.length));
            slotFires[fired]++;
            if (slackOn) plan(fired, frame);
        }
        evBase[evTop] = callTop;
        evNext[evTop] = 0;
        evTop++;
    }

    static void eventExit() {
        if (evTop == 0) return;
        evTop--;
        int slot = evSlot[evTop];
        if (slot >= 0) {
            if (slot >= slotCalls.length) slotCalls = Arrays.copyOf(slotCalls, Math.max(slot + 1, eventNames.length));
            slotCalls[slot] = evNext[evTop];
        }
    }

    static boolean callEnter(Object fn, boolean alreadySkipped) {
        int kind = K_UNTRACKED, slot = -1, h = 0, i0 = -1;
        boolean skip = false;
        long start = 0;
        if (guard.on && evTop > 0 && evBase[evTop - 1] == callTop && evSlot[evTop - 1] >= 0) {
            slot = evSlot[evTop - 1];
            h = evNext[evTop - 1]++;
            i0 = find(key(slot, h), true);
            int i = i0;
            int fh = System.identityHashCode(fn);
            if (fnHash[i] != fh) { applyFn(i, fn); fnHash[i] = fh; }   // flags other than these bits do not depend on the function
            if (alreadySkipped) {
                kind = K_SKIPPED;
                if (splitOn) split(slot, 1);
            } else if (!dueAt(i, frame)) {
                kind = K_SKIPPED;
                skip = true;
                if (splitOn) split(slot, 2);
            } else {
                kind = K_MEASURE;
                if (splitOn) split(slot, 0);
                start = sampleAt(i) || splitOn ? System.nanoTime() : 0;   // the split times every run
            }
        }
        if (2 * callTop + 2 > calls.length) calls = Arrays.copyOf(calls, calls.length * 2);
        if (callTop >= savedPom.length) savedPom = Arrays.copyOf(savedPom, savedPom.length * 2);
        savedPom[callTop] = Float.NaN;
        if (splitOn) {
            if (splitFn == null || callTop >= splitFn.length) splitFn = Arrays.copyOf(splitFn == null ? new Object[64] : splitFn, Math.max(64, 2 * callTop + 2));
            splitFn[callTop] = fn;
        }
        if (kind == K_MEASURE) {
            int i = i0;   // the entry found above: nothing moved the table since
            long fires = slot < slotFires.length ? slotFires[slot] : 0;
            int k = missed(lastFire[i], fires);
            lastFire[i] = fires;
            if (k > 1) { scale(k); if (splitOn) splitK(k); }
        }
        int p = 2 * callTop;
        calls[p] = kind == K_UNTRACKED ? K_UNTRACKED : (kind | ((long) slot << 2) | ((long) h << 32));
        calls[p + 1] = start;
        callTop++;
        return skip;
    }

    static void callExit() {
        if (callTop == 0) return;
        callTop--;
        boolean wasScaled = !Float.isNaN(savedPom[callTop]);
        if (wasScaled) {
            zombie.GameTime gt = zombie.GameTime.instance;
            if (gt != null) gt.perObjectMultiplier = savedPom[callTop];
            savedPom[callTop] = Float.NaN;
            scaledCalls--;
        }
        int p = 2 * callTop;
        long w = calls[p];
        if ((w & 3) == K_MEASURE && calls[p + 1] != 0) {
            int slot = (int) ((w >>> 2) & 0x3FFFFFFFL);
            int h = (int) (w >>> 32);
            long took = System.nanoTime() - calls[p + 1];
            if (splitOn) { frameRunNs += took; if (took > maxRunNs) { maxRunNs = took; maxRunScaled = wasScaled; maxRunFn = splitFn != null && callTop < splitFn.length ? splitFn[callTop] : null; } }
            ran(slot, h, took);
        }
    }

    /**
     * How many of the event's fires this run stands for: the fires since the handler last ran (1 for a handler that runs every time),
     * 1 on its first run. The game's frame-time getters (getMultiplier, getTimeDelta, the seconds since the last update) all scale
     * with GameTime.perObjectMultiplier, the game's own "this object updates one frame in n" factor, so a spaced handler that adds
     * getMultiplier() to a timer keeps stock's game-time rate. ponytail: assumes the frames it stands for had about this frame's
     * length; sum fpsMultiplier per frame if a handler needs exact time across a frame-rate swing.
     */
    static int missed(long lastFires, long fires) {
        if (lastFires <= 0 || fires <= lastFires) return 1;
        return (int) Math.min(fires - lastFires, 1000);
    }

    /** Scales the per-object multiplier for the call being entered (callTop's entry), from the outermost scaled call's base. */
    private static void scale(int k) {
        zombie.GameTime gt = zombie.GameTime.instance;
        if (gt == null) return;
        if (scaledCalls == 0) basePom = gt.perObjectMultiplier;
        savedPom[callTop] = gt.perObjectMultiplier;
        gt.perObjectMultiplier = basePom * k;
        scaledCalls++;
    }

    /** True while a scaled call runs: its exit must restore GameTime even if the key went off meanwhile. */
    static boolean scaling() { return scaledCalls > 0; }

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
                dueFrame[i] = 0;
                lastFire[i] = 0;
                lastRunNs[i] = prevNs;
                runs[i] = 0;
                planned[i] = -1;
                fnHash[i] = 0;
                count++;
                return i;
            }
            i = (i + 1) & mask;
        }
    }

    private static void grow() {
        long[] old = tab, oldDue = dueFrame, oldFire = lastFire, oldNs = lastRunNs;
        int[] oldF = flags, oldRuns = runs;
        int oldCap = oldF.length, cap = oldCap * 2, mask = cap - 1;
        tab = new long[3 * cap];
        flags = new int[cap];
        dueFrame = new long[cap];
        lastFire = new long[cap];
        lastRunNs = new long[cap];
        runs = new int[cap];
        int[] oldFn = fnHash;
        fnHash = new int[cap];
        long[] oldPlanned = planned;
        planned = newPlanned(cap);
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
            dueFrame[i] = oldDue[j];
            lastFire[i] = oldFire[j];
            lastRunNs[i] = oldNs[j];
            runs[i] = oldRuns[j];
            fnHash[i] = oldFn[j];
            planned[i] = oldPlanned[j];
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

    /** Runs every frame: unmeasured, pinned after an error, or (outside the capped mods) pinned, listed or cheap. */
    static boolean every(int f, long costNs) {
        if ((f & FORCED) != 0 || (f & MEASURED) == 0) return true;
        return (f & CAPPED) == 0 && ((f & (PINNED | EVERY)) != 0 || costNs < cheapNs);
    }

    /** One run in four is timed (every one until the first measurement). */
    private static boolean sampleAt(int i) { return (flags[i] & MEASURED) == 0 || (++runs[i] & 3) == 0; }

    static boolean sample(int slot, int handler) { return sampleAt(find(key(slot, handler), true)); }

    /**
     * luaTickSlack (Plan 34 L-ADAPT): the frame's mod-Lua budget is the slack left before the cap when the first due handler asks (SlackWork.roomNs);
     * a due handler whose measured cost still fits is admitted and its cost booked, one that does not fit waits a frame (a stale one never waits).
     * Before an event runs, plan() offers its due handlers to the gate cheapest first (water-filling over indivisible costs), so a costly
     * handler early in the list cannot use the room of the cheap ones behind it. A handler the plan did not see asks at its call.
     */
    static final class Gate {
        private long frameNo = -1, spent, budget;
        java.util.function.LongSupplier room = () -> SlackWork.active() ? SlackWork.roomNs(System.nanoTime()) : Long.MAX_VALUE;

        // TODO: Variant rounds (V-019)
        boolean admit(long frame, long costNs) {
            if (frame != frameNo) { frameNo = frame; spent = 0; budget = room.getAsLong(); }
            if (spent + costNs > budget) return false;
            spent += costNs;
            return true;
        }
    }

    static final Gate gate = new Gate();
    static boolean slackOn;

    // the plan per handler: frame << 1 | admitted (-1: never planned); calls per event slot at its last fire; sort scratch cost << 20 | handler
    private static long[] planned = newPlanned(64);
    private static int[] slotCalls = new int[0];
    private static long[] order = new long[64];

    private static long[] newPlanned(int n) {
        long[] a = new long[n];
        Arrays.fill(a, -1);
        return a;
    }

    /** Offers the slot's due handlers to the gate, cheapest first; dueAt reads the answers. Stale and every-frame handlers need none. */
    private static void plan(int slot, long frameNo) {
        int n = slot < slotCalls.length ? slotCalls[slot] : 0;
        if (order.length < n) order = new long[2 * n];
        int m = 0;
        for (int h = 0; h < n; h++) {
            int i = find(key(slot, h), false);
            if (i < 0 || every(flags[i], tab[3 * i + 2]) || stale(i) || !timeDue(i, frameNo)) continue;
            order[m++] = Math.min(tab[3 * i + 2], 1L << 40) << 20 | h;
        }
        Arrays.sort(order, 0, m);
        for (int k = 0; k < m; k++) {
            int i = find(key(slot, (int) (order[k] & 0xFFFFF)), false);
            planned[i] = frameNo << 1 | (gate.admit(frameNo, order[k] >>> 20) ? 1 : 0);
        }
    }

    private static boolean fits(int i, long frameNo) {
        long p = planned[i];
        return p >>> 1 == frameNo ? (p & 1) != 0 : gate.admit(frameNo, tab[3 * i + 2]);
    }

    /** Due whatever the frames say: waited long enough in time, or waiting for input and there is some. */
    private static boolean stale(int i) {
        return prevNs - lastRunNs[i] >= maxStaleNs || (flags[i] & WAKE) != 0 && inputNow.getAsBoolean();
    }

    private static boolean timeDue(int i, long frameNo) {
        return stagger ? frameNo >= dueFrame[i] : frameNo - tab[3 * i + 1] >= spacing();
    }

    private static boolean dueAt(int i, long frameNo) {
        if (!every(flags[i], tab[3 * i + 2])) {
            int n = spacing();
            boolean stale = stale(i);
            if (!stale && !timeDue(i, frameNo)) return false;
            if (slackOn && !stale && !fits(i, frameNo)) return false;   // kept due: asked again next frame
            if (stagger) {
                tab[3 * i + 1] = frameNo;
                int window = Math.min(n / 2, maxStale - n);
                long k = tab[3 * i];
                dueFrame[i] = place((int) (k >>> 20), (int) (k & 0xFFFFF), frameNo + n, Math.max(0, window), weight(i), frameNo + 1);
                lastRunNs[i] = prevNs;
                return true;
            }
        }
        tab[3 * i + 1] = frameNo;
        lastRunNs[i] = prevNs;
        return true;
    }

    private static int spacing() {
        return (int) Math.min(maxStale, Math.max(1L, Math.round(fps / hz)));
    }

    private static long weight(int i) {
        return costAware ? Math.max(1L, tab[3 * i + 2]) : 1L;
    }

    // ---- luaTickStagger: projected load per future frame, per event slot ----

    static final int REBALANCE = 240, LOAD_FRAMES = 1024;

    private static final class Load {
        final long[] v = new long[LOAD_FRAMES], tag = new long[LOAD_FRAMES];
        long at(long f) { int j = (int) (f & (LOAD_FRAMES - 1)); return tag[j] == f ? v[j] : 0; }
        void book(long f, long w) { int j = (int) (f & (LOAD_FRAMES - 1)); if (tag[j] != f) { tag[j] = f; v[j] = 0; } v[j] += w; }
    }

    private static Load[] loads = new Load[0];

    private static Load load(int slot) {
        if (slot >= loads.length) loads = Arrays.copyOf(loads, slot + 1);
        Load l = loads[slot];
        if (l == null) loads[slot] = l = new Load();
        return l;
    }

    /**
     * The frame a spaced handler runs next: the least loaded frame in ideal - window .. ideal + window (never before notBefore),
     * ties to the frame nearest the ideal (the lower one first). Its weight is booked on that frame.
     */
    static long place(int slot, int handler, long ideal, int window, long weight, long notBefore) {
        Load l = load(slot);
        long lo = Math.max(ideal - window, notBefore), hi = Math.max(ideal + window, lo);
        long best = -1, bestLoad = Long.MAX_VALUE;
        for (long d = 0; ideal - d >= lo || ideal + d <= hi; d++) {
            long f = ideal - d;
            if (f >= lo && f <= hi && l.at(f) < bestLoad) { best = f; bestLoad = l.at(f); }
            f = ideal + d;
            if (d > 0 && f >= lo && f <= hi && l.at(f) < bestLoad) { best = f; bestLoad = l.at(f); }
        }
        if (best < 0) best = lo;
        l.book(best, weight);
        return best;
    }

    /** Every handler of the slot that waits for a future frame is placed again, heaviest first, into the least loaded frame of its next interval. */
    static void rebalance(int slot) {
        Load l = load(slot);
        Arrays.fill(l.tag, -1);
        int n = spacing();
        long[] heaviest = new long[count];   // (2^40 - cost) << 20 | index: ascending is heaviest first, equal costs by index
        int m = 0;
        for (int i = 0; i < flags.length; i++) {
            long k = tab[3 * i];
            if (k == EMPTY || (int) (k >>> 20) != slot || (flags[i] & (PINNED | EVERY | FORCED)) != 0 || (flags[i] & MEASURED) == 0 || tab[3 * i + 2] < cheapNs) continue;
            if (dueFrame[i] <= frame) { l.book(Math.max(dueFrame[i], frame), weight(i)); continue; }   // runs this frame: keeps its place
            heaviest[m++] = (costAware ? (1L << 40) - Math.min(tab[3 * i + 2], 1L << 40) : 0) << 20 | i;
        }
        Arrays.sort(heaviest, 0, m);
        for (int j = 0; j < m; j++) {
            int i = (int) (heaviest[j] & 0xFFFFF);
            long k = tab[3 * i];
            long last = tab[3 * i + 1];
            long lo = Math.max(frame + 1, last + n - n / 2);   // never sooner or later than a normal placement allows
            long hi = Math.max(lo, Math.min(last + n + n / 2, last + maxStale));
            dueFrame[i] = place(slot, (int) (k & 0xFFFFF), lo, (int) (hi - lo), weight(i), lo);
        }
    }

    /** What the handler's own code says (scan, mod path), kept per function: a handler list shifts when one is removed or added. */
    private static final java.util.WeakHashMap<Object, Integer> fnBits = new java.util.WeakHashMap<>();

    private static void applyFn(int i, Object fn) {
        Integer b = fnBits.get(fn);
        if (b == null) {
            b = fnBits(fn);
            if (fnBits.size() > 4096) fnBits.clear();
            fnBits.put(fn, b);
        }
        flags[i] = (flags[i] & ~(PINNED | EVERY | CAPPED | WAKE)) | b;
    }

    private static int fnBits(Object fn) {
        int scanned = 0;
        if (scanOn && fn instanceof se.krka.kahlua.vm.LuaClosure c && LuaTickScan.scan(c, scanKinds) != null)
            scanned = wakeOn && LuaTickScan.wakeable(c, scanKinds) ? WAKE : PINNED;
        if (scanned != 0 && cappedList.length == 0) return scanned;
        String path;
        try {
            path = LuaBudget.pathOf.apply(fn);
        } catch (Throwable t) {
            return scanned;
        }
        if (path == null) return scanned;
        path = path.replace('\\', '/');   // Windows paths
        for (String m : cappedList) if (path.contains("/" + m + "/")) return CAPPED;
        for (String m : modList) if (path.contains("/" + m + "/")) return scanned | EVERY;
        return scanned;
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
