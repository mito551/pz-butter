package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.function.BooleanSupplier;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.math.PZMath;
import zombie.core.textures.ColorInfo;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * Plan 6 bake-hold planner (bakeScheduler and its numbers). The pure core comes first: dirt classes, the per-frame
 * budget plan, the gate-time decision for one pair, the adaptive budget, the strong-light cap, the global-move test and
 * the light delta (tested in ChunkTest). The per-pair state and the shims the holders in ChunkPatches call follow it.
 *
 * <p>Order in a frame (research "Design available to advice"): plan (before the stock prepare step) -> prepare (every pair,
 * held ones too) -> cutaways -> occlusion (counts granted pairs only) -> lighting -> the bake gate (held pair: the stock
 * preamble is run here and the level answers "not this frame", so stock composites its previous texture).
 */
final class BakeHold {
    private BakeHold() {}

    // classes, most urgent first; NEW and OBJECT are never held
    static final int NEW = 0, OBJECT = 1, CUTAWAY = 2, REDRAW = 3, STRONG = 4, BLOOD = 5, LIGHT = 6;
    /** bakeArrivalQuota: a NEW level with no texture yet. Held by the plan only; its dist is {@link #arrivalKey}. */
    static final int ARRIVAL = 7;

    /** Arrivals go lowest floor first, then nearest. */
    static int arrivalKey(int level, int dist) { return level + 32 << 16 | Math.min(dist, 0xffff); }

    // FBORenderChunk.DIRTY_* values (public static final long in the game; copied so the core needs no game class)
    static final long OBJECT_MASK = 2 | 4 | 8 | 16 | 64 | 128 | 256;
    static final long CREATE = 512;
    static final long CUTAWAY_MASK = 2048 | 4096 | 8192 | 16384;
    static final long REDRAW_FLAG = 1024;
    static final long BLOOD_FLAG = 1;
    static final long LIGHT_FLAG = 32;

    /** One player's caps for a frame. A cap of 0 means no cap for that class (only {@code total} applies). */
    static final class Budget {
        int total, rebake, strong, light;
        int rebakeMaxFrames, lightMaxFrames, lightMs, bloodMs;
        int arrival, arrivalMaxFrames;   // bakeArrivalQuota: its own count, outside total
        int us, leftUs;                  // bakeBudgetPriced: a time budget for the counted pairs (0 = off)
        int[] cost;                      // the planned pairs' prices in us, by index (read when us > 0)
        int leftTotal, leftRebake, leftStrong, leftLight;
    }

    /**
     * The class of a dirty pair from its dirty flags. Nothing is held that has no texture yet, was just created, changed
     * an object, an item or a corpse, or is dirty with no flag at all. STRONG is not set here: the planner promotes a
     * LIGHT pair from its light delta.
     */
    static int classify(long flags, boolean hasTexture) {
        if (!hasTexture || (flags & CREATE) != 0) return NEW;
        if ((flags & OBJECT_MASK) != 0 || flags == 0) return OBJECT;
        if ((flags & CUTAWAY_MASK) != 0) return CUTAWAY;
        if ((flags & REDRAW_FLAG) != 0) return REDRAW;
        if ((flags & BLOOD_FLAG) != 0) return BLOOD;
        if ((flags & LIGHT_FLAG) != 0) return LIGHT;
        return OBJECT;   // dirt with only flags this plan does not know: stock timing
    }

    // a class cap of 0 means no cap: its left* count is then never read or changed
    private static void reset(Budget b) {
        b.leftTotal = b.total;
        b.leftRebake = b.rebake;
        b.leftStrong = b.strong;
        b.leftLight = b.light;
        b.leftUs = b.us;
    }

    private static boolean overdue(int cls, int held, Budget b) {
        return cls <= REDRAW ? held >= b.rebakeMaxFrames : held >= b.lightMaxFrames;
    }

    /** True when the pair is allowed to go now by its own rules, whatever the caps say. */
    private static boolean eligible(int cls, long dirtySinceMs, long lastBakeMs, long nowMs, Budget b) {
        if (cls == BLOOD) return b.bloodMs <= 0 || nowMs - dirtySinceMs >= b.bloodMs;
        if (cls == LIGHT) return b.lightMs <= 0 || nowMs - lastBakeMs >= b.lightMs;
        return true;
    }

    private static boolean roomIn(int cls, Budget b) {
        if (b.leftTotal <= 0 || b.us > 0 && b.leftUs <= 0) return false;
        switch (cls) {
            case CUTAWAY: case REDRAW: return b.rebake <= 0 || b.leftRebake > 0;
            case STRONG: return b.strong <= 0 || b.leftStrong > 0;
            case LIGHT: return b.light <= 0 || b.leftLight > 0;
            default: return true;
        }
    }

    private static void count(int cls, Budget b) {
        if (b.leftTotal > 0) b.leftTotal--;
        switch (cls) {
            case CUTAWAY: case REDRAW: if (b.rebake > 0 && b.leftRebake > 0) b.leftRebake--; break;
            case STRONG: if (b.strong > 0 && b.leftStrong > 0) b.leftStrong--; break;
            case LIGHT: if (b.light > 0 && b.leftLight > 0) b.leftLight--; break;
            default: break;
        }
    }

    private static void spend(Budget b, int i) { if (b.us > 0) b.leftUs -= b.cost[i]; }

    /** bakeBudgetUs scaled like the count budget: total of max pairs keeps that share of the time (idle boost: over 1). */
    static int pricedUs(int budgetUs, int total, int max) { return (int) ((long) budgetUs * total / max); }

    /**
     * bakeBudgetSlack: the redraw time that fits into what recent frames left free before the cap, in us. A frame's free time is 90 % of the
     * cap's less its load, plus what its own redraws cost; the least of the last four frames counts, so one light frame does not open the
     * gate. At least 500 us (the wait ends some time), at most half the cap's time.
     * ponytail: prices are graphics-card time, the load is the longest of the three; a price per thread if the game thread turns out to be the limit.
     */
    static int slackUs(double capMs, double loadMs, int spentUs, int[] free, long frame) {
        free[(int) (frame & 3)] = (int) ((capMs * 0.9 - loadMs) * 1000) + spentUs;
        int least = Math.min(Math.min(free[0], free[1]), Math.min(free[2], free[3]));
        return Math.max(500, Math.min(least, (int) (capMs * 500)));
    }

    // scratch of plan: O(N) distance buckets (0..DIST_BUCKETS-1) + overflow list per class, generation-stamped (zero fill)
    private static final int DIST_BUCKETS = 64;
    private static int[] vNext = new int[256];
    private static final int[][] vHead = new int[LIGHT + 1][DIST_BUCKETS + 1];
    private static final int[][] vTail = new int[LIGHT + 1][DIST_BUCKETS + 1];
    private static final int[][] vGen = new int[LIGHT + 1][DIST_BUCKETS + 1];
    private static final int[] vMinBk = new int[LIGHT + 1], vMaxBk = new int[LIGHT + 1];
    private static int planGen;

    /**
     * Decides every dirty on-screen pair of one player for this frame. Fills {@code grant[0..n)}, sets the {@code left*}
     * counts in {@code b} (what the gate may still hand out) and returns the number of counted grants. NEW and OBJECT
     * go and are not counted; overdue pairs go first and are counted even past the caps (the counts stop at 0); then
     * the eligible ones in (class, distance, index) order while the total and their class cap have room. ARRIVAL pairs have
     * their own quota (see {@link #grantArrivals}) and are not counted. Any other class above LIGHT is treated as OBJECT.
     */
    static int plan(int n, int[] cls, int[] dist, int[] held, long[] dirtySinceMs, long[] lastBakeMs, long nowMs, Budget b, boolean[] grant) {
        reset(b);
        if (n == 0) return 0;
        if (vNext.length < n) vNext = new int[n + (n >> 1)];
        int gen = ++planGen;
        if (gen == 0) {
            for (int c = CUTAWAY; c <= LIGHT; c++) java.util.Arrays.fill(vGen[c], 0);
            gen = planGen = 1;
        }
        int counted = 0, seenMask = 0;
        boolean hasArrival = false;
        // Fused pass A+B: NEW/OBJECT/overdue granted immediately; eligible held candidates bucketed in O(N)
        for (int i = 0; i < n; i++) {
            int c = cls[i];
            if (c == ARRIVAL) { grant[i] = false; hasArrival = true; continue; }
            if (c <= OBJECT || c > LIGHT) { grant[i] = true; continue; }
            if (overdue(c, held[i], b)) { grant[i] = true; count(c, b); spend(b, i); counted++; continue; }
            grant[i] = false;
            if (eligible(c, dirtySinceMs[i], lastBakeMs[i], nowMs, b)) {
                int d = dist[i];
                int bk = d < 0 ? 0 : d < DIST_BUCKETS ? d : DIST_BUCKETS;
                vNext[i] = -1;
                int bit = 1 << c;
                if ((seenMask & bit) == 0) {
                    seenMask |= bit;
                    vMinBk[c] = bk;
                    vMaxBk[c] = bk;
                } else {
                    if (bk < vMinBk[c]) vMinBk[c] = bk;
                    if (bk > vMaxBk[c]) vMaxBk[c] = bk;
                }
                int[] cg = vGen[c], ch = vHead[c], ct = vTail[c];
                if (cg[bk] != gen) { cg[bk] = gen; ch[bk] = ct[bk] = i; }
                else { vNext[ct[bk]] = i; ct[bk] = i; }
            }
        }
        // pass C: per class, ascending distance bucket (O(N)); overflow bucket uses min-dist scan
        if (seenMask != 0 && b.leftTotal > 0) {
            for (int c = CUTAWAY; c <= LIGHT; c++) {
                if ((seenMask & (1 << c)) == 0) continue;
                if (b.leftTotal <= 0) break;
                if (!roomIn(c, b)) continue;
                int[] heads = vHead[c], gens = vGen[c];
                int loBk = vMinBk[c], hiBk = Math.min(vMaxBk[c], DIST_BUCKETS - 1);
                for (int bk = loBk; bk <= hiBk; bk++) {
                    if (gens[bk] != gen) continue;
                    for (int j = heads[bk]; j != -1; j = vNext[j]) {
                        if (!roomIn(c, b)) break;
                        grant[j] = true;
                        count(c, b);
                        spend(b, j);
                        counted++;
                    }
                    if (b.leftTotal <= 0 || !roomIn(c, b)) break;
                }
                if (b.leftTotal > 0 && roomIn(c, b) && vMaxBk[c] == DIST_BUCKETS && gens[DIST_BUCKETS] == gen) {
                    for (;;) {
                        int best = -1, bestPrev = -1, bestD = 0, prev = -1;
                        for (int j = heads[DIST_BUCKETS]; j != -1; prev = j, j = vNext[j]) {
                            int d = Math.min(dist[j], 0x7fff);
                            if (best < 0 || d < bestD) { best = j; bestPrev = prev; bestD = d; }
                        }
                        if (best < 0 || !roomIn(c, b)) break;
                        grant[best] = true;
                        count(c, b);
                        spend(b, best);
                        counted++;
                        if (bestPrev < 0) heads[DIST_BUCKETS] = vNext[best];
                        else vNext[bestPrev] = vNext[best];
                    }
                }
            }
        }
        if (hasArrival) grantArrivals(n, cls, dist, held, b, grant);
        return counted;
    }

    /** Arrivals that waited arrivalMaxFrames go whatever the quota; each uses a place of it, and the rest fill it by key. */
    private static void grantArrivals(int n, int[] cls, int[] key, int[] held, Budget b, boolean[] grant) {
        int left = b.arrival;
        for (int i = 0; i < n; i++)
            if (cls[i] == ARRIVAL && held[i] >= b.arrivalMaxFrames) { grant[i] = true; left--; }
        for (; left > 0; left--) {   // ponytail: a scan per place; the quota and the waiting list are both small
            int best = -1;
            for (int i = 0; i < n; i++) if (cls[i] == ARRIVAL && !grant[i] && (best < 0 || key[i] < key[best])) best = i;
            if (best < 0) return;
            grant[best] = true;
        }
    }

    /** bakeDeadlinePct: the frame's work before the bake plan already took more than pct % of the cap's time. */
    static boolean lateUpdate(double elapsedMs, double capMs, int pct) {
        return pct > 0 && capMs > 0 && elapsedMs > capMs * pct / 100;
    }

    /** True once when player p's floor differs from the last call's. */
    static boolean newFloor(int[] last, int p, int floor) {
        boolean changed = last[p] != Integer.MIN_VALUE && last[p] != floor;
        last[p] = floor;
        return changed;
    }

    /** The gate's grant test without the side effects: the same rules as {@link #grantOne}, nothing counted. */
    static boolean wouldGrant(int cls, int held, long dirtySinceMs, long lastBakeMs, long nowMs, Budget b) {
        if (cls <= OBJECT || cls > LIGHT || overdue(cls, held, b)) return true;
        return eligible(cls, dirtySinceMs, lastBakeMs, nowMs, b) && roomIn(cls, b);
    }

    /** One pair decided after the plan, at the gate: the same rules, using and decrementing the plan's counts. */
    static boolean grantOne(int cls, int held, long dirtySinceMs, long lastBakeMs, long nowMs, Budget b) {
        if (!wouldGrant(cls, held, dirtySinceMs, lastBakeMs, nowMs, b)) return false;
        if (cls > OBJECT && cls <= LIGHT) count(cls, b);
        return true;
    }

    static final int CALM_FRAMES = 4;

    /**
     * The budget for the next frame: halves after a frame over 90 % of the cap's time; grows by one only after
     * {@link #CALM_FRAMES} frames in a row under 60 % (calm[p] counts them, so a load that dips for a frame or two does
     * not move it). An unknown cap (capMs <= 0) uses the maximum. Never below min(floor, max).
     */
    static int adaptive(int cur, int max, int floor, double ms, double capMs, int[] calm, int p) {
        if (capMs <= 0) { calm[p] = 0; return max; }
        int r = cur;
        if (ms >= 0.6 * capMs) {
            calm[p] = 0;
            if (ms > 0.9 * capMs) r = cur / 2;
        } else if (++calm[p] >= CALM_FRAMES) { calm[p] = 0; r = cur + 1; }
        return Math.min(max, Math.max(floor, r));
    }

    /** {@link #adaptive} fed by BakeFence's sample instead of a time: late is over the cap, fitted is calm, none keeps the budget. */
    static int paced(int cur, int max, int floor, int sample, double capMs, int[] calm, int p) {
        if (sample == 0 && capMs > 0) return cur;
        return adaptive(cur, max, floor, sample < 0 ? capMs : 0, capMs, calm, p);
    }

    private static long fenceFrame = -1;
    private static int fenceSample;

    /** One sample per frame, shared by the split-screen players' plans. */
    private static int fenceSample(long frame) {
        if (frame != fenceFrame) { fenceFrame = frame; fenceSample = BakeFence.take(); }
        return fenceSample;
    }

    /** A long frame step halves the strong-light cap for the next plan (0 stays "no cap"). */
    static int strongCap(int cap, double stepMs, int frameMs) {
        return cap > 0 && frameMs > 0 && stepMs > frameMs ? Math.max(1, cap / 2) : cap;
    }

    /** A light move across most of the screen: at least half the on-screen pairs are lighting-dirty and the mean delta is pct % of 255. */
    static boolean globalMove(int lightPairs, int onScreenPairs, double meanDelta, int pct) {
        return pct > 0 && onScreenPairs > 0 && lightPairs * 2 >= onScreenPairs && meanDelta >= pct * 255.0 / 100;
    }

    /** The largest channel move between two light snapshots (bytes read as 0-255). */
    static int maxDelta(byte[] a, byte[] b, int n) {
        int m = 0, i = 0;
        for (int lim = n & ~3; i < lim; i += 4) {
            int d0 = Math.abs((a[i] & 255) - (b[i] & 255));
            int d1 = Math.abs((a[i + 1] & 255) - (b[i + 1] & 255));
            int d2 = Math.abs((a[i + 2] & 255) - (b[i + 2] & 255));
            int d3 = Math.abs((a[i + 3] & 255) - (b[i + 3] & 255));
            m = Math.max(m, Math.max(Math.max(d0, d1), Math.max(d2, d3)));
        }
        for (; i < n; i++) m = Math.max(m, Math.abs((a[i] & 255) - (b[i] & 255)));
        return m;
    }

    /** A light channel as stock compares it: {@code (int) (c * 255)}, clamped to a byte's range. */
    static int q(float c) {
        int v = (int) (c * 255f);
        return v < 0 ? 0 : Math.min(v, 255);
    }

    // ---- per-pair state, numbers, shims ----

    /** What the planner remembers about one pair of levels (one texture). Game thread only. */
    static final class PairState {
        long planFrame = -1;
        boolean held;
        int heldFrames;
        long dirtySinceMs = -1;
        long lastBakeMs = Long.MIN_VALUE / 2;
        byte[] light;   // square light at the last grant: 2 levels x 64 squares x r, g, b
        int cls;        // the class of the last decision (for the tests and the ledger)
        int sprites, spriteStart = -1;   // bakeBudgetPriced: the last bake's sprite count; the count when this bake began
        boolean noHold; // set by ChunkTrees for the follow-up bake of a corner tree's render-square chunk: classed OBJECT until baked
    }

    static final int SNAP = 2 * 64 * 3;
    static final int PLAYERS = 4;

    // numbers (Settings clamps)
    static int frameBudget = 8, rebakeBudget = 4;
    static int strongDelta = 6, bloodMs = 250;
    /** Read once, at the first baked frame after init(): static finals the JIT folds. */
    private static final class Cfg {
        static final int REBAKE_MAX_FRAMES = Settings.num("rebakeMaxFrames"), LIGHT_BUDGET = Settings.num("lightingRebakeBudget"),
            LIGHT_MAX_FRAMES = Settings.num("lightingRebakeMaxFrames"), LIGHT_MS = Settings.num("lightingRebakeMs"),
            STRONG_BUDGET = Settings.num("lightingStrongBudget"), STRONG_FRAME_MS = Settings.num("lightingStrongFrameMs"),
            GLOBAL_PCT = Settings.num("lightingGlobalDeltaPct"), ARRIVAL_QUOTA = Settings.num("bakeArrivalQuota"),
            DEADLINE_PCT = Settings.num("bakeDeadlinePct");
    }
    static boolean adaptiveOn, occlusionGranted;
    static int arrivalMaxFrames = 8, budgetUs = 2000;
    static boolean pricedOn, slackOn;
    private static final int[][] slackFree = new int[PLAYERS][4];
    /** Set by the renderOneLevel entry: arrivals are held only once the hook that leaves them out has run. */
    static boolean arrivalHookSeen;
    private static final int[] lastFloor = new int[PLAYERS];

    static final Budget[] budgets = new Budget[PLAYERS];   // package: tests set a frame's caps
    private static final int[] adaptiveTotal = new int[PLAYERS], adaptiveCalm = new int[PLAYERS];
    private static int budgetFloor = 2;
    private static final long[] globalFrame = new long[PLAYERS];   // the frame in which the plan found a global light move
    static { for (int i = 0; i < PLAYERS; i++) budgets[i] = new Budget(); }

    // private game members, read through handles (FBORenderChunkManager.xoff / yoff are package-private floats)
    private static VarHandle xoffH, yoffH;

    /** Resolves the offset handles once; ZoomRetain's preamble needs them with bakeScheduler off too (C-183 left them null there: zoom retain switched itself off). */
    private static void handles() {
        if (xoffH == null) xoffH = Game.field(FBORenderChunkManager.class, "xoff", float.class);
        if (yoffH == null) yoffH = Game.field(FBORenderChunkManager.class, "yoff", float.class);
    }

    static void init() {
        frameBudget = Settings.num("bakeFrameBudget");
        rebakeBudget = Settings.num("rebakeBudget");
        strongDelta = Settings.num("lightingStrongDelta");
        bloodMs = Settings.num("bloodRebakeCoalesceMs");
        adaptiveOn = Settings.flag("bakeBudgetAdaptive");
        budgetFloor = 2;
        occlusionGranted = Settings.flag("occlusionGrantedOnly");
        arrivalMaxFrames = 8;
        budgetUs = 2000;
        BakePrice.reset();
        java.util.Arrays.fill(lastFloor, Integer.MIN_VALUE);
        idleBoostOn = Settings.flag("idleBakeBoost");
        java.util.Arrays.fill(adaptiveTotal, frameBudget);
        java.util.Arrays.fill(adaptiveCalm, 0);
        java.util.Arrays.fill(globalFrame, -1);
        clearStates();   // position-keyed entries must not leak across runs (the pooled instance never gave that for free)
        boolean want = Settings.flag("bakeScheduler");
        if (want) handles();
        ChunkPatches.holdGuard.on = want && LightChecks.hasChunkHandles() && xoffH != null && yoffH != null;
        if (want && !ChunkPatches.holdGuard.on) Log.say("bakeScheduler off: game members not found");
        pricedOn = ChunkPatches.holdGuard.on && Settings.flag("bakeBudgetPriced");
        slackOn = pricedOn && Settings.flag("bakeBudgetSlack");
        for (int[] f : slackFree) java.util.Arrays.fill(f, 0);
        GpuTimer.renderMode = ChunkPatches.holdGuard.on && (adaptiveOn || slackOn);
        BakeFence.guard.on = ChunkPatches.holdGuard.on && adaptiveOn && Settings.flag("bakeBudgetFence");
    }

    /**
     * Pair state by the pair's world position + player ({@link ChunkPatches#chunkKey}, player in the low two bits): IsoChunk
     * and its FBORenderLevels are pooled, so an identity-keyed entry would be reused by the next chunk life at another
     * position. Not weakly held: the cap sweep in {@link #state} drops entries whose pairs were not planned for 600 frames.
     */
    /** Zero-boxing open-addressed long -> PairState[] map with 1-slot last-chunk cache (eliminates ~1000-2000 boxed Long allocs/frame). */
    private static final int STATES_CAP = 8192;
    private static final long STATE_EMPTY = Long.MIN_VALUE;
    private static long[] stKeys = initStateKeys(1024);
    private static PairState[][] stVals = new PairState[1024][];
    private static int stMask = 1023, stSize;
    private static long lastStKey = STATE_EMPTY;
    private static PairState[] lastStVal;

    private static long[] initStateKeys(int cap) {
        long[] k = new long[cap];
        java.util.Arrays.fill(k, STATE_EMPTY);
        return k;
    }

    private static void clearStates() {
        java.util.Arrays.fill(stKeys, STATE_EMPTY);
        java.util.Arrays.fill(stVals, null);
        stSize = 0;
        lastStKey = STATE_EMPTY;
        lastStVal = null;
    }

    private static int stHash(long k) {
        long h = (k ^ (k >>> 32)) * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32));
    }

    private static PairState[] getStateArr(long key) {
        if (key == lastStKey) return lastStVal;
        long[] ks = stKeys;
        int m = stMask, i = stHash(key) & m;
        for (;;) {
            long k = ks[i];
            if (k == key) { PairState[] v = stVals[i]; lastStKey = key; lastStVal = v; return v; }
            if (k == STATE_EMPTY) return null;
            i = (i + 1) & m;
        }
    }

    private static PairState[] getOrCreateStateArr(long key) {
        if (key == lastStKey) return lastStVal;
        if (stSize > STATES_CAP) sweepStates(FrameClock.frameNo);
        if ((stSize + 1) * 2 >= stKeys.length) growStates();
        long[] ks = stKeys;
        int m = stMask, i = stHash(key) & m;
        for (;;) {
            long k = ks[i];
            if (k == key) { PairState[] v = stVals[i]; lastStKey = key; lastStVal = v; return v; }
            if (k == STATE_EMPTY) {
                PairState[] v = new PairState[32];
                ks[i] = key;
                stVals[i] = v;
                stSize++;
                lastStKey = key;
                lastStVal = v;
                return v;
            }
            i = (i + 1) & m;
        }
    }

    private static void growStates() {
        long[] ok = stKeys;
        PairState[][] ov = stVals;
        int cap = ok.length << 1, m = cap - 1;
        long[] nk = initStateKeys(cap);
        PairState[][] nv = new PairState[cap][];
        for (int i = 0; i < ok.length; i++) {
            long k = ok[i];
            if (k == STATE_EMPTY) continue;
            int j = stHash(k) & m;
            while (nk[j] != STATE_EMPTY) j = (j + 1) & m;
            nk[j] = k;
            nv[j] = ov[i];
        }
        stKeys = nk; stVals = nv; stMask = m;
    }

    private static long stateKey(IsoChunk chunk, int p) { return (ChunkPatches.chunkKey(chunk.wx, chunk.wy) << 2) | p; }

    /** Index of the pair that holds a level: stock indexForLevel (calculateMinLevel(level) + 32) / 2. */
    static int slot(int level) { return (Math.floorDiv(level, 2) * 2 + 32) / 2; }

    static PairState state(IsoChunk chunk, int p, int level) {
        PairState[] a = getOrCreateStateArr(stateKey(chunk, p));
        int i = slot(level);
        PairState st = a[i];
        if (st == null) a[i] = st = new PairState();
        return st;
    }

    /** The pair's state when it has one (never creates). */
    static PairState peek(IsoChunk chunk, int p, int level) {
        PairState[] a = getStateArr(stateKey(chunk, p));
        return a == null ? null : a[slot(level)];
    }

    /** A key's state is dead when none of its pairs was planned recently: the position is off screen or unloaded. */
    private static void sweepStates(long frame) {
        long[] ok = stKeys;
        PairState[][] ov = stVals;
        int cap = ok.length, m = cap - 1;
        long[] nk = initStateKeys(cap);
        PairState[][] nv = new PairState[cap][];
        int kept = 0;
        for (int idx = 0; idx < cap; idx++) {
            long k = ok[idx];
            if (k == STATE_EMPTY) continue;
            PairState[] a = ov[idx];
            boolean live = false;
            for (int i = 0; i < a.length && !live; i++) {
                PairState s = a[i];
                live = s != null && frame - s.planFrame <= 600;
            }
            if (live) {
                int j = stHash(k) & m;
                while (nk[j] != STATE_EMPTY) j = (j + 1) & m;
                nk[j] = k;
                nv[j] = a;
                kept++;
            }
        }
        stKeys = nk; stVals = nv; stSize = kept;
        lastStKey = STATE_EMPTY; lastStVal = null;
    }

    // ---- seams (pure, tested) ----

    /**
     * True when the pair is held this frame. One decision per pair per frame: the plan's, or the first gate call's for dirt
     * that came after the plan; the pair's second level repeats it (it would draw into the main frame otherwise).
     */
    static boolean gateDecision(PairState st, long frame, int cls, long nowMs, Budget b) {
        if (st.planFrame == frame) return st.held;
        st.planFrame = frame;
        st.cls = cls;
        boolean held = !grantOne(cls, st.heldFrames, st.dirtySinceMs, st.lastBakeMs, nowMs, b);
        if (!held && b.us > 0 && cls > OBJECT && cls <= LIGHT) b.leftUs -= BakePrice.cost(st.sprites);
        st.held = held;
        if (held) st.heldFrames++;
        return held;
    }

    /** The pair waits this frame (its plan held it). Its prepare still runs (C-376). */
    static boolean waits(PairState st, long frame) { return st.planFrame == frame && st.held; }

    /** The occlusion check does not count a pair that waits this frame. */
    static boolean countsForOcclusion(PairState st, long frame) { return !waits(st, frame); }

    /** A pair is baked this frame: its wait is over. */
    static void granted(PairState st, long nowMs) {
        st.heldFrames = 0;
        st.dirtySinceMs = -1;
        st.lastBakeMs = nowMs;
        st.noHold = false;
    }

    /** FBORenderChunkManager.beginRenderChunkLevel offsets 50-116, float operations in stock order. */
    static float yoff(int min, int top, int ppl, int extra) {
        float y = (float) ((top - min + 1) * ppl);
        y += (float) (min * ppl);
        y += (float) extra;
        return y;
    }

    // ---- classification ----

    /** The pair's dirt class from its flags and texture, read with the public dirt queries (5 calls at most). */
    private static int classifyPair(FBORenderLevels levels, int lvl, float zoom) {
        long flags;
        if (levels.isDirty(lvl, OBJECT_MASK | CREATE, zoom)) flags = OBJECT_MASK;   // either means never held
        else {
            flags = 0;
            if (levels.isDirty(lvl, CUTAWAY_MASK, zoom)) flags |= CUTAWAY_MASK;
            if (levels.isDirty(lvl, REDRAW_FLAG, zoom)) flags |= REDRAW_FLAG;
            if (levels.isDirty(lvl, BLOOD_FLAG, zoom)) flags |= BLOOD_FLAG;
            if (levels.isDirty(lvl, LIGHT_FLAG, zoom)) flags |= LIGHT_FLAG;
        }
        FBORenderChunk fbo = levels.getFBOForLevel(lvl, zoom);
        return classify(flags, fbo != null && fbo.isInit);
    }

    /**
     * Square light of the pair's two levels as bytes (r, g, b x 255, quantised as stock compares them): the pair's lower level
     * first, then the upper one. A level the chunk does not have (a basement chunk's pair, a one-level chunk) or a missing
     * square reads 0, so the layout is the same for every snapshot of a pair.
     */
    static void snapshot(IsoChunk c, FBORenderLevels levels, int level, int p, byte[] out) {
        int lo = levels.getMinLevel(level), hi = levels.getMaxLevel(level), base = Math.floorDiv(level, 2) * 2;
        int o = 0;
        for (int z = base; z <= base + 1; z++) {
            boolean have = z >= lo && z <= hi;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    IsoGridSquare sq = have ? c.getGridSquare(x, y, z) : null;
                    ColorInfo ci = sq == null ? null : sq.getLightInfo(p);
                    if (ci == null) { out[o++] = 0; out[o++] = 0; out[o++] = 0; }
                    else { out[o++] = (byte) q(ci.r); out[o++] = (byte) q(ci.g); out[o++] = (byte) q(ci.b); }
                }
            }
        }
    }

    private static byte[] cur = new byte[SNAP];   // scratch snapshot; the gate hands it to a pair on a grant and takes the old one back

    /** Mean absolute channel move between two snapshots (0-255). */
    static double meanDelta(byte[] a, byte[] b, int n) {
        int sum = 0, i = 0;
        for (int lim = n & ~3; i < lim; i += 4) {
            sum += Math.abs((a[i] & 255) - (b[i] & 255))
                + Math.abs((a[i + 1] & 255) - (b[i + 1] & 255))
                + Math.abs((a[i + 2] & 255) - (b[i + 2] & 255))
                + Math.abs((a[i + 3] & 255) - (b[i + 3] & 255));
        }
        for (; i < n; i++) sum += Math.abs((a[i] & 255) - (b[i] & 255));
        return n == 0 ? 0 : sum / (double) n;
    }

    static long nowMs() { return System.nanoTime() / 1_000_000L; }

    // ---- plan ----

    private static PairState[] pSt = new PairState[256];
    private static int[] pCls = new int[256], pDist = new int[256], pHeld = new int[256];
    private static long[] pSince = new long[256], pLast = new long[256];
    private static boolean[] pGrant = new boolean[256];
    private static int[] pLevel = new int[256], pCost = new int[256];

    private static void growPlan(int need) {
        if (need <= pSt.length) return;
        int n = Math.max(need, pSt.length * 2);
        pSt = java.util.Arrays.copyOf(pSt, n);
        pCls = java.util.Arrays.copyOf(pCls, n);
        pDist = java.util.Arrays.copyOf(pDist, n);
        pHeld = java.util.Arrays.copyOf(pHeld, n);
        pSince = java.util.Arrays.copyOf(pSince, n);
        pLast = java.util.Arrays.copyOf(pLast, n);
        pGrant = new boolean[n];
        pLevel = java.util.Arrays.copyOf(pLevel, n);
        pCost = java.util.Arrays.copyOf(pCost, n);
    }

    private static double capMs() {
        int fps = PerformanceSettings.getLockFPS();
        return fps <= 0 || fps > 1000 ? 0 : 1000.0 / fps;
    }

    // ---- idleBakeBoost: extra bake pairs while the player stands still and bakes wait (SPEC 1040) ----

    static boolean idleBoostOn;
    static final int BOOST_TOTAL = 4, BOOST_REBAKE = 2;   // counts, not ms: the SPEC's 25 ms ≈ four chunk-level pairs; tune in game
    static final long IDLE_MS = 1000, WAITS_MS = 2000, BOOST_MS = 45_000, REST_MS = 30_000;

    static long stillStartMs = Long.MIN_VALUE / 2, boostStartMs = Long.MIN_VALUE / 2, restUntilMs = Long.MIN_VALUE / 2, lastWaitSeenMs = Long.MIN_VALUE / 2;
    static boolean boosting;
    static boolean boosting() { return boosting; }
    static long machineFrame = Long.MIN_VALUE / 2;

    /** Seams stand in for the player state (headless tests replace them; the defaults read the first player). IDLE_SEAM = "not moving at this observation"; the machine keeps the 1 s. */
    public static BooleanSupplier IDLE_SEAM = BakeHold::playerIdle, BUSY_SEAM = BakeHold::playerBusy;

    static void resetBoost() {
        stillStartMs = boostStartMs = restUntilMs = lastWaitSeenMs = machineFrame = Long.MIN_VALUE / 2;
        boosting = false;
    }

    /** A bakes-waiting frame was seen within the last WAITS_MS. */
    private static boolean waiting(long now) { return now - lastWaitSeenMs < WAITS_MS; }

    /** Called after each plan: one held pair means bakes are waiting. */
    static void noteWaiting(boolean held, long now) {
        if (held) lastWaitSeenMs = now;
    }

    /** The plan's Budget seam: steps the machine once per frame, then adds the boost's pairs while it holds. */
    static void applyBoost(Budget b, long now, long frame) {
        if (!idleBoostOn) return;
        if (frame != machineFrame) {
            machineFrame = frame;
            if (boosting) {
                if (BUSY_SEAM.getAsBoolean() || !IDLE_SEAM.getAsBoolean() || !waiting(now) || now - boostStartMs >= BOOST_MS) {
                    boosting = false;
                    restUntilMs = now + REST_MS;
                }
            } else if (now >= restUntilMs) {
                if (!IDLE_SEAM.getAsBoolean()) {
                    stillStartMs = Long.MIN_VALUE / 2;
                } else {
                    if (stillStartMs == Long.MIN_VALUE / 2) stillStartMs = now;
                    if (waiting(now) && now - stillStartMs >= IDLE_MS) { boosting = true; boostStartMs = now; }
                }
            }
        }
        if (boosting) { b.total += BOOST_TOTAL; b.rebake += BOOST_REBAKE; }
    }

    private static long lastMoveMs = Long.MIN_VALUE / 2;
    private static float px = Float.NaN, py, pz;   // NaN: the first observation never matches

    private static boolean playerBusy() {
        try {
            IsoPlayer pl = IsoPlayer.getInstance();
            return pl != null
                && (nowMs() - lastMoveMs < IDLE_MS || pl.getVehicle() != null || pl.isAiming() || pl.isAttacking());
        } catch (Throwable t) { return false; }
    }

    private static boolean playerIdle() {
        try {
            IsoPlayer pl = IsoPlayer.getInstance();
            if (pl == null) return false;
            if (pl.getX() != px || pl.getY() != py || pl.getZ() != pz) {
                px = pl.getX(); py = pl.getY(); pz = pl.getZ();
                lastMoveMs = nowMs();
                return false;
            }
            return true;   // the machine keeps the 1 s of stillness
        } catch (Throwable t) { return false; }
    }

    /** FBORenderCell.prepareChunksForUpdating entry: decides every dirty on-screen pair of player p for this frame. */
    static void plan(Object cell, int p) {
        if (!FrameClock.on || p < 0 || p >= PLAYERS) return;
        ArrayList<?> chunks = LightChecks.onScreen(cell, p);
        if (chunks == null) return;
        planChunks(chunks, p, Core.getInstance().getZoom(p), FrameClock.frameNo, nowMs());
    }

    static void planChunks(ArrayList<?> chunks, int p, float zoom, long frame, long now) {
        IsoCamera.FrameState fs = IsoCamera.frameState;
        int camCx = Math.floorDiv(PZMath.fastfloor(fs.camCharacterX), 8), camCy = Math.floorDiv(PZMath.fastfloor(fs.camCharacterY), 8);
        int n = 0, onScreen = 0, lightPairs = 0, deltaPairs = 0;
        double deltaSum = 0;
        int floor = PZMath.fastfloor(fs.camCharacterZ);
        boolean burst = newFloor(lastFloor, p, floor), holdArrivals = Cfg.ARRIVAL_QUOTA > 0 && arrivalHookSeen;
        for (int i = 0; i < chunks.size(); i++) {
            IsoChunk c = (IsoChunk) chunks.get(i);
            FBORenderLevels levels = c.getRenderLevels(p);
            for (int lvl = c.minLevel; lvl <= c.maxLevel; lvl++) {
                if (lvl != levels.getMinLevel(lvl) || !levels.isOnScreen(lvl)) continue;
                onScreen++;
                if (!levels.isDirty(lvl, zoom)) {
                    PairState idle = peek(c, p, lvl);
                    if (idle != null) { idle.heldFrames = 0; idle.dirtySinceMs = -1; }
                    continue;
                }
                PairState st = state(c, p, lvl);
                if (st.dirtySinceMs < 0) st.dirtySinceMs = now;
                int cls = classifyPair(levels, lvl, zoom);
                if (st.noHold && cls > OBJECT) cls = OBJECT;
                if (cls == LIGHT) {
                    lightPairs++;
                    if (strongDelta == 0) cls = STRONG;
                    else if (st.light != null) {
                        snapshot(c, levels, lvl, p, cur);
                        if (maxDelta(st.light, cur, SNAP) >= strongDelta) cls = STRONG;
                        if (Cfg.GLOBAL_PCT > 0) { deltaSum += meanDelta(st.light, cur, SNAP); deltaPairs++; }
                    }
                }
                // the new floor's levels all arrive in the frame the floor changes
                if (cls == NEW && holdArrivals && !st.noHold && !(burst && slot(lvl) == slot(floor))
                        && levels.getFBOForLevel(lvl, zoom) == null) cls = ARRIVAL;
                growPlan(n + 1);
                pSt[n] = st;
                pCls[n] = cls;
                int d = Math.max(Math.abs(c.wx - camCx), Math.abs(c.wy - camCy));
                pDist[n] = cls == ARRIVAL ? arrivalKey(lvl, d) : d;
                pHeld[n] = st.heldFrames;
                pSince[n] = st.dirtySinceMs;
                pLast[n] = st.lastBakeMs;
                n++;
            }
        }
        if (globalMove(lightPairs, onScreen, deltaPairs == 0 ? 0 : deltaSum / deltaPairs, Cfg.GLOBAL_PCT)) {
            globalFrame[p] = frame;
            for (int i = 0; i < n; i++) if (pCls[i] == STRONG) pCls[i] = LIGHT;
        }
        Budget b = budgets[p];
        int extra = ArrivalBurst.active ? ArrivalBurst.EXTRA_BAKES : 0;
        if (!adaptiveOn) b.total = frameBudget + extra;
        else if (BakeFence.guard.on) b.total = adaptiveTotal[p] = paced(adaptiveTotal[p], frameBudget, budgetFloor, fenceSample(frame), capMs(), adaptiveCalm, p);
        else b.total = adaptiveTotal[p] = adaptive(adaptiveTotal[p], frameBudget, budgetFloor, GpuTimer.loadMs(FrameClock.stepMs), capMs(), adaptiveCalm, p);
        if (adaptiveOn) b.total += extra;
        b.rebake = rebakeBudget;
        if (idleBoostOn) applyBoost(b, now, frame);
        if (Cfg.DEADLINE_PCT > 0 && lateUpdate((System.nanoTime() - FrameClock.frameStartNs) / 1e6, capMs(), Cfg.DEADLINE_PCT)) b.total = 0;
        b.arrival = Cfg.ARRIVAL_QUOTA;
        b.arrivalMaxFrames = arrivalMaxFrames;
        int spent = b.us > 0 ? Math.max(0, b.us - b.leftUs) : 0;   // the last frame's, before the plan resets it
        b.us = 0;
        if (pricedOn) {
            BakePrice.frame();
            if (BakePrice.cost(0) > 0 && b.total > 0) {   // calibrated: time takes over from the count
                for (int i = 0; i < n; i++) pCost[i] = BakePrice.cost(pSt[i].sprites);
                b.cost = pCost;
                double cap = slackOn ? capMs() : 0;
                b.us = cap > 0 ? slackUs(cap, GpuTimer.loadMs(FrameClock.stepMs), spent, slackFree[p], frame) / Math.max(1, IsoPlayer.numPlayers)
                    : pricedUs(budgetUs, b.total, frameBudget);
                b.total = 1 << 20;
            }
        }
        b.strong = strongCap(Cfg.STRONG_BUDGET, FrameClock.stepMs, Cfg.STRONG_FRAME_MS);
        b.light = Cfg.LIGHT_BUDGET;
        b.rebakeMaxFrames = Cfg.REBAKE_MAX_FRAMES;
        b.lightMaxFrames = Cfg.LIGHT_MAX_FRAMES;
        b.lightMs = Cfg.LIGHT_MS;
        b.bloodMs = bloodMs;
        BakeHold.plan(n, pCls, pDist, pHeld, pSince, pLast, now, b, pGrant);
        grantedLog(now);
        for (int i = 0; i < n; i++) {
            PairState st = pSt[i];
            st.planFrame = frame;
            st.cls = pCls[i];
            st.held = !pGrant[i];
            if (st.held) st.heldFrames++;
            else if (pCls[i] >= 0 && pCls[i] < granted.length) granted[pCls[i]]++;
            pSt[i] = null;
        }
        if (idleBoostOn) {
            boolean anyHeld = false;
            for (int i = 0; i < n; i++) if (!pGrant[i]) { anyHeld = true; break; }
            noteWaiting(anyHeld, now);
        }
    }

    /** F9/F11 probe (treeAppend, bloodAppend): level bakes granted per dirt class, logged once a minute while the scheduler runs. */
    private static final long[] granted = new long[16];
    private static long nextGrantedLogMs;
    private static final String[] CLASS_NAMES = {"new", "object", "cutaway", "redraw", "strong", "blood", "light", "arrival"};

    private static void grantedLog(long nowMs) {
        if (nowMs < nextGrantedLogMs) return;
        if (nextGrantedLogMs != 0) {
            StringBuilder sb = new StringBuilder();
            long total = 0;
            for (int k = 0; k < granted.length; k++) if (granted[k] > 0) {
                sb.append(' ').append(k < CLASS_NAMES.length ? CLASS_NAMES[k] : "class" + k).append(' ').append(granted[k]);
                total += granted[k];
            }
            if (total > 0) Log.say("bakeScheduler: level bakes granted in the last minute:" + sb);
        }
        nextGrantedLogMs = nowMs + 60_000;
        java.util.Arrays.fill(granted, 0);
    }

    // ---- gate ----

    /** FBORenderChunkManager.beginRenderChunkLevel entry: true = this level is held (stock skipped, it answers "not baked"). */
    static boolean gate(Object mgr, IsoChunk chunk, int level, float zoom) {
        if (!FrameClock.on) return false;
        return gate(mgr, chunk, level, zoom, IsoCamera.frameState.playerIndex, FrameClock.frameNo, nowMs());
    }

    /**
     * A level that answers "not this frame" without running stock's beginRenderChunkLevel still gets endRenderChunkLevel from renderOneLevel, which reads
     * the manager's renderChunk, xoff and yoff: run stock's preamble (offsets 0-116) here. False when the level has no texture to show (missing, or made
     * just now): the caller lets stock begin run and bake it. Without it, end read a null renderChunk (NPE) or the previous level's (C-183).
     */
    static boolean preamble(Object mgr, FBORenderLevels levels, int level, float zoom) {
        handles();
        if (xoffH == null || yoffH == null) return false;
        FBORenderChunk before = levels.getFBOForLevel(level, zoom);
        FBORenderChunk rc = levels.getOrCreateFBOForLevel(level, zoom);
        if (rc != before || rc == null) return false;
        ((FBORenderChunkManager) mgr).renderChunk = rc;
        xoffH.set(mgr, rc.w / 2f);
        yoffH.set(mgr, yoff(rc.getMinLevel(), rc.getTopLevel(), GameFields.pixelsPerLevel(),
                            FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel())));
        return true;
    }

    static boolean gate(Object mgr, IsoChunk chunk, int level, float zoom, int p, long frame, long now) {
        if (p < 0 || p >= PLAYERS) return false;
        FBORenderLevels levels = chunk.getRenderLevels(p);
        if (!levels.isDirty(level, zoom)) return false;   // stock returns false itself
        PairState st = state(chunk, p, level);
        Budget b = budgets[p];
        boolean fresh = false;   // `cur` holds the light of this pair as of now
        int cls;
        if (st.planFrame == frame) cls = st.cls;
        else {
            cls = gateClass(levels, level, zoom, st, now);
            // Light dirt that reached a clean pair after the plan (the stock lighting refresh runs later). A pair that goes anyway
            // needs no STRONG decision; one that would wait is STRONG when a square moved a lot, unless the plan saw a global move.
            if (cls == LIGHT) {
                if (strongDelta == 0) cls = STRONG;
                else if (st.light != null && globalFrame[p] != frame && roomIn(STRONG, b) && !wouldGrant(cls, st.heldFrames, st.dirtySinceMs, st.lastBakeMs, now, b)) {
                    snapshot(chunk, levels, level, p, cur);
                    fresh = true;
                    if (maxDelta(st.light, cur, SNAP) >= strongDelta) cls = STRONG;
                }
            }
        }
        boolean held = gateDecision(st, frame, cls, now, b);
        if (held) {
            if (preamble(mgr, levels, level, zoom)) return true;
            st.held = false;   // the texture was missing or had to be re-made: nothing to show, bake it now
        }
        if (level == levels.getMinLevel(level)) {
            granted(st, now);
            if (strongDelta > 0) {
                if (fresh && st.light != null) { byte[] old = st.light; st.light = cur; cur = old; }   // reuse the decision's snapshot
                else {
                    if (st.light == null) st.light = new byte[SNAP];
                    snapshot(chunk, levels, level, p, st.light);
                }
            }
        }
        return false;
    }

    /** A pair that became dirty after the plan: classified from its flags (the light delta is the gate's job, only for a pair that would wait). */
    private static int gateClass(FBORenderLevels levels, int level, float zoom, PairState st, long now) {
        if (st.dirtySinceMs < 0) st.dirtySinceMs = now;
        int cls = classifyPair(levels, level, zoom);
        return st.noHold && cls > OBJECT ? OBJECT : cls;
    }

    // ---- prepare, occlusion ----

    /** FBORenderCell.renderOneLevel entry: true = this level has no texture and waits, so nothing of it is drawn this frame. */
    static boolean arrivalHeld(IsoChunk chunk, int p, int level, long frame) {
        if (chunk == null || p < 0 || p >= PLAYERS) return false;
        PairState st = peek(chunk, p, level);
        return st != null && st.cls == ARRIVAL && waits(st, frame);
    }

    /** bakeBudgetPriced: a pair's main-thread bake starts (at its lowest level) with this many sprites recorded this frame. */
    static void bakeStarted(IsoChunk chunk, int p, int level, int numSprites) {
        PairState st = peek(chunk, p, level);
        if (st != null) st.spriteStart = numSprites;
    }

    /** The bake ends (at the pair's top level): the sprites recorded since its start are its size. */
    static void bakeEnded(IsoChunk chunk, int p, int level, int numSprites) {
        PairState st = peek(chunk, p, level);
        if (st == null || st.spriteStart < 0) return;
        int n = numSprites - st.spriteStart;
        st.spriteStart = -1;
        if (n <= 0) return;
        st.sprites = n;
        BakePrice.baked(n);
    }

    /** Whether the occlusion check counts this dirty level: not when its pair waits this frame. */
    static boolean countsLevel(IsoChunk chunk, int p, int level, long frame) {
        PairState st = peek(chunk, p, level);
        return st == null || countsForOcclusion(st, frame);
    }
}
