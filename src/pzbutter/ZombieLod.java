package pzbutter;

import zombie.core.PerformanceSettings;

/**
 * numberZombiesBlended (Tempo 4.5), zombieLodFixed3d (Tempo 4.6, SPEC 3.4) and zombieModelAddBudgetUs (SPEC 3.6): the state and the
 * decision for {@code IsoWorld.sceneCullZombies}. The game's loop hands out 3D models with {@code setSceneCulled(false)} while its
 * counter is under 510 and calls {@code setSceneCulled(true)} past it. Ours counts the loop's grants in stock order and turns the
 * ones past the cap, or past the frame's model-creation budget, into the call stock itself makes past 510. Game thread only: a
 * cull belongs to the thread that opened it, and the shims in ZombiePatches pass every other thread through.
 */
final class ZombieLod {
    private ZombieLod() {}

    static final Guard blendGuard = new Guard("numberZombiesBlended");
    static final Guard capGuard = new Guard("zombieLodFixed3d");
    static final Guard budgetGuard = new Guard("zombieModelAddBudgetUs");
    static final Guard simGuard = new Guard("zombieSimLodTiles");
    static final Guard simDriveGuard = new Guard("zombieSimLodDrive");
    static final double DRIVE_ENGAGE_MS = 17.5, DRIVE_RELEASE_MS = 13.0;
    static final float DRIVE_KMH = 8.0f;
    static final float DRIVE_HALF_TILES = 16f, DRIVE_QUARTER_TILES = 32f;
    static final float HORDE_HALF_TILES = 22f, HORDE_QUARTER_TILES = 45f;
    static double driveFrameMs;
    static boolean driveEngaged;
    static volatile int driveMode;   // 0=off, 1=horde, 2=driving
    private static long driveStamp = -1L;

    static { WorldExit.join("zombieSimLodDrive", ZombieLod::resetDrive); }

    static void resetDrive() {
        driveFrameMs = 0.0;
        driveEngaged = false;
        driveMode = 0;
        driveStamp = -1L;
    }

    /** 0 = stock for each. */
    static int blended;
    static int cap;
    static long budgetNs;
    /** zombieSimLodTiles (0 = off) and zombieSimLodSteps (1 to 3). */
    static int simTiles, simSteps = 1;

    // The cull in progress (encapsulated: transitions run through enterCull/exitIfOpen/onCulledEnter/onCulledExit).
    private static boolean inCull;
    private static Thread cullThread;
    static int grants, adds, effCap;
    private static int depth;
    static long addNs;

    /** The setSceneCulled call in flight (set by onCulledEnter, read and cleared by onCulledExit). */
    private static boolean inflightRewrite;
    private static long inflightT0;

    /** Rewrites by the cap and by the budget since start. */
    static long capped, deferred;

    /** Culls that ran with a key on and the grants of the culls that ended (the zombies line). */
    static long culls, grantsTotal;

    // ---- zombieLodDynamic (Plan 34 Z-LOD, Parity): one level 0..1 over the model cap and the blended-animation count ----

    /**
     * Every decide period the median of the window's game steps above DOWN of the cap's budget lowers the level (more the further over) and blocks
     * climbing for a hold; a p90 under UP of the budget raises it by one small step. Level 1 is stock's 510 models and 20 blended animations.
     */
    static final class Gov {
        static final double DOWN = 0.9, UP = 0.7, STEP = 0.05;
        static final long HOLD_NS = 3_000_000_000L;
        double level = 1;
        private final double[] win = new double[120];
        private int n;
        private long holdUntil;

        void add(double stepMs) { win[n++ % win.length] = stepMs; }

        void decide(long nowNs, double budgetMs) {
            int k = Math.min(n, win.length);
            if (k < 20 || budgetMs <= 0) return;
            double[] a = java.util.Arrays.copyOf(win, k);
            java.util.Arrays.sort(a);
            double median = a[k / 2], p90 = a[Math.min(k - 1, (int) Math.ceil(0.9 * k) - 1)];
            if (median > DOWN * budgetMs) {
                level = Math.max(0, level - Math.min(0.5, (median / budgetMs - DOWN) * 0.5 + STEP));
                holdUntil = nowNs + HOLD_NS;
            } else if (p90 < UP * budgetMs && nowNs >= holdUntil) level = Math.min(1, level + STEP);
            n = 0;
        }

        int models(int min3d) { return (int) Math.round(min3d + level * (510 - min3d)); }

        int blended(int minBlend) { return (int) Math.round(minBlend + level * (20 - minBlend)); }
    }

    /**
     * zombieLodPriced (the plan's Beat): price the zombies, not the frame. The game-thread work each modelled zombie costs a frame is
     * measured (its model slot update and its draw data), so the cap is solved for directly: the models there are plus what the unused
     * budget buys at that price. ponytail: render-thread model time is not in the price (it shows as other work), so the cap moves half
     * the way each second, which stays stable while a model's true cost is under four times the measured one.
     */
    static final class Pricer {
        private static final int WIN = 120;
        private final double[] win = new double[WIN];
        private final double[] scratch = new double[WIN];
        private int frames;     // frame() calls since the last restart
        private int sampledFrames;   // frames where modelCost sampled
        private int winHead;
        private long totalNs;   // measured model work since the last restart
        private long models;    // counted modelled zombies since the last restart

        void frame(double stepMs) {
            win[winHead] = stepMs;
            if (++winHead == WIN) winHead = 0;
            frames++;
        }

        void markSampledFrame() { sampledFrames++; }

        /** counted: this call stands for one modelled zombie in this frame (a second kind of work on the same zombie does not). */
        void cost(long ns, boolean counted) {
            totalNs += ns;
            if (counted) models++;
        }

        /** The new cap, or -1 when the window held too little to price a model. */
        int decide(double budgetMs, int cap, int min3d) {
            int denomFrames = sampledFrames > 0 ? sampledFrames : frames;
            if (frames < 20 || models < denomFrames || totalNs <= 0 || budgetMs <= 0) return -1;
            int k = Math.min(frames, WIN);
            double price = (totalNs / 1e6) / models;
            double now = (double) models / denomFrames;
            System.arraycopy(win, 0, scratch, 0, k);
            double median = select(scratch, 0, k - 1, k / 2);
            double target = now + (Gov.DOWN * budgetMs - median) / price;
            target = Math.max(min3d, Math.min(510, target));
            reset();
            if (Math.abs(target - cap) <= 1) return (int) Math.round(target);
            return (int) Math.round(cap + (target - cap) / 2.0);
        }

        private void reset() {
            frames = 0;
            sampledFrames = 0;
            winHead = 0;
            totalNs = 0;
            models = 0;
        }

        /** Hoare quickselect: the value of rank kth within a[lo..hi] (inclusive), reordering the array. */
        private static double select(double[] a, int lo, int hi, int kth) {
            while (lo < hi) {
                double pivot = a[(lo + hi) >>> 1];
                int i = lo, j = hi;
                while (i <= j) {
                    while (a[i] < pivot) i++;
                    while (a[j] > pivot) j--;
                    if (i <= j) {
                        double t = a[i]; a[i] = a[j]; a[j] = t;
                        i++;
                        j--;
                    }
                }
                if (kth <= j) hi = j;
                else if (kth >= i) lo = i;
                else return a[kth];
            }
            return a[kth];
        }
    }

    static boolean pricedOn, pricedWanted;   // wanted: at start; on: now, so devToggle can switch it inside a scene
    static boolean sampleNow;                // true on 1 frame in 8 when pricedOn and a frame budget is active (cuts nanoTime calls by 87.5%)
    static double lastBudgetMs;
    static int band;   // a zombie without a model gets one only this many ranks below the cap
    static int bandKey;   // zombieLodBand: the user's band; 0 = the priced rule (max(5, cap / 10)) when priced, else none
    static final Pricer pricer = new Pricer();

    /** A model slot update (counted) or a model's draw data, on the game thread. */
    static void modelCost(long ns, boolean counted) { pricer.cost(ns, counted); }

    static boolean dynOn;
    static int dynMin3d = 100, dynMinBlend = 4;
    private static final class Cfg { static final int UNCAPPED_FPS = Settings.num("zombieLodUncappedFps"); }
    static final Gov gov = new Gov();
    private static long lastDecideNs;
    /** Test seam: the budget in ms of the active cap (0 = none). */
    static java.util.function.DoubleSupplier budgetMs = () -> {
        int fps = PerformanceSettings.getLockFPS();
        boolean uncapped = PerformanceSettings.instance.isFramerateUncapped() || fps <= 0;
        return uncapped ? (Cfg.UNCAPPED_FPS > 0 ? 1000.0 / Cfg.UNCAPPED_FPS : 0) : 1000.0 / fps;
    };

    static void dynTick(double stepMs, long nowNs) {
        if (stepMs > 0) {
            gov.add(stepMs);
            if (pricedOn) {
                pricer.frame(stepMs);
                sampleNow = lastBudgetMs > 0 && (culls & 7L) == 0;
                if (sampleNow) pricer.markSampledFrame();
            } else sampleNow = false;
        }
        if (nowNs - lastDecideNs >= (pricedOn ? 1_000_000_000L : 500_000_000L)) {
            lastDecideNs = nowNs;
            if (pricedWanted) {
                boolean was = pricedOn;
                pricedOn = Settings.flag("zombieLodPriced");
                if (was != pricedOn) { Log.say(block(was)); blockCulls = culls - 1; blockModels = modelsTotal(); }
            }
            double b = budgetMs.getAsDouble();
            lastBudgetMs = b;
            if (b <= 0) gov.level = 1;   // no target: stock detail
            else {
                int priced = pricedOn ? pricer.decide(b, gov.models(dynMin3d), dynMin3d) : -1;
                if (priced < 0) gov.decide(nowNs, b);   // nothing to price with: the level moves by the frame
                else gov.level = dynMin3d >= 510 ? 1 : (priced - dynMin3d) / (double) (510 - dynMin3d);
            }
        }
        cap = gov.models(dynMin3d);
        blended = gov.blended(dynMinBlend);
        band = bandFor(bandKey, pricedOn, cap);
        // the priced band moves with the cap, so it is logged once; a set zombieLodBand is logged on each change
        if (bandLogged == -1 || (bandKey > 0 && band != bandLogged)) { bandLogged = band; Log.say("zombieLod: band kept " + band + (bandKey > 0 ? " (zombieLodBand)" : " (priced rule)")); }
    }

    private static long blockCulls, blockModels;   // the totals when zombieLodPriced last switched

    /** Zombies that kept or got their model, all culls together. */
    private static long modelsTotal() { return grantsTotal - capped - deferred; }

    /** F-025: the block that just ended when devToggle switches zombieLodPriced: its zombie models a frame, to set beside its frame times. */
    static String block(boolean priced) {
        long n = culls - 1 - blockCulls;   // the running cull has not ended
        return "zombieLod: priced " + (priced ? "on" : "off") + " for " + n + " frames, " + (n > 0 ? (modelsTotal() - blockModels) / n : 0) + " zombie models a frame, cap " + cap;
    }

    private static int bandLogged = -1;   // the last band written to the log: one line per change, not per frame

    /** The band for this cap: the key when set (it needs zombieLodDynamic, as dynTick only runs then), else the priced rule, else none. */
    static int bandFor(int key, boolean priced, int cap) { return key > 0 ? key : priced ? Math.max(5, cap / 10) : 0; }

    /**
     * Per-zombie hysteresis: a zombie that has its model keeps it up to the cap; one without gets it only below cap - band. The band lies inside
     * the cap: past it, up to a tenth more models were drawn, which cost about 3 % on S6 (F-025, nine pairs).
     */
    static boolean keep(boolean wasModelled, int rank, int cap, int band) { return rank < (wasModelled ? cap : Math.max(1, cap - band)); }

    static void init() {
        dynOn = Settings.enabled && Settings.flag("zombieLodDynamic");
        dynMin3d = 100;
        dynMinBlend = 4;
        gov.level = 1;
        pricedOn = pricedWanted = dynOn && Settings.flag("zombieLodPriced");
        bandKey = dynOn ? Settings.num("zombieLodBand") : 0;
        band = 0;
        blended = Settings.enabled ? Settings.num("numberZombiesBlended") : 0;
        int c = Settings.enabled ? Settings.num("zombieLodFixed3d") : 0;
        cap = c == 0 ? 0 : Math.max(50, c);
        budgetNs = Settings.enabled ? Settings.num("zombieModelAddBudgetUs") * 1000L : 0;
        if (dynOn) { cap = 510; blended = 20; }
        blendGuard.on = blended > 0;
        capGuard.on = cap > 0;
        budgetGuard.on = budgetNs > 0;
        simTiles = Settings.enabled ? Settings.num("zombieSimLodTiles") : 0;
        simSteps = Settings.num("zombieSimLodSteps");
        simGuard.on = simTiles > 0;
        simDriveGuard.on = Settings.enabled && Settings.flag("zombieSimLodDrive");
        resetDrive();
    }

    /**
     * One more update tier: for each of the first {@code steps} steps, a minimum distance past {@code tiles << i} lowers the level by
     * one (the game's own thresholds are 30, 60 and 80). A NaN distance never lowers.
     */
    static zombie.UpdateSchedulerSimulationLevel lower(zombie.UpdateSchedulerSimulationLevel lvl, float minDist, int tiles, int steps) {
        for (int i = 0; i < steps; i++) if (minDist > (float) (tiles << i)) lvl = lvl.less();
        return lvl;
    }

    /** Updates driving/horde auto sim-LOD hysteresis (engage > 17.5 ms, release < 13 ms or wanted == 0). */
    static int updateDriveMode(double frameMs, int wanted) {
        if (frameMs > 0.0 && frameMs < 1000.0) {
            driveFrameMs = driveFrameMs == 0.0 ? frameMs : driveFrameMs * 0.85 + frameMs * 0.15;
        }
        if (wanted <= 0) {
            driveEngaged = false;
            driveMode = 0;
            return 0;
        }
        if (!driveEngaged && driveFrameMs > DRIVE_ENGAGE_MS) driveEngaged = true;
        else if (driveEngaged && driveFrameMs < DRIVE_RELEASE_MS) driveEngaged = false;
        driveMode = driveEngaged ? wanted : 0;
        return driveMode;
    }

    /** Main-thread per-frame refresh of driveMode (safe for worker reads in PipeBatch). */
    static void refreshDriveMode() {
        if (!simDriveGuard.on) { driveMode = 0; return; }
        long f = FrameClock.frameNo;
        if (f == driveStamp) return;
        driveStamp = f;
        int wanted = anyPlayerDriving() ? 2 : (pzbutter.horde.Sched.hordeActive() ? 1 : 0);
        updateDriveMode(FrameClock.intervalMs, wanted);
    }

    private static boolean anyPlayerDriving() {
        try {
            zombie.characters.IsoPlayer[] ps = zombie.characters.IsoPlayer.players;
            if (ps == null) return false;
            for (int i = 0; i < ps.length; i++) {
                zombie.characters.IsoPlayer p = ps[i];
                if (p == null) continue;
                zombie.vehicles.BaseVehicle v = p.getVehicle();
                if (v != null && Math.abs(v.getCurrentSpeedKmHour()) > DRIVE_KMH) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** Pure G5 level decision: zombies only, never coarser than QUARTER; 16/32 driving, 22/45 horde. */
    static zombie.UpdateSchedulerSimulationLevel lowerDrive(zombie.UpdateSchedulerSimulationLevel lvl, float minDist, int mode, boolean isZombie) {
        if (!isZombie || mode <= 0 || Float.isNaN(minDist)) return lvl;
        if (lvl.ordinal() <= zombie.UpdateSchedulerSimulationLevel.QUARTER.ordinal()) return lvl;
        float halfR = mode == 2 ? DRIVE_HALF_TILES : HORDE_HALF_TILES;
        float quarterR = mode == 2 ? DRIVE_QUARTER_TILES : HORDE_QUARTER_TILES;
        zombie.UpdateSchedulerSimulationLevel cap = minDist > quarterR ? zombie.UpdateSchedulerSimulationLevel.QUARTER
            : (minDist > halfR ? zombie.UpdateSchedulerSimulationLevel.HALF : lvl);
        return cap.ordinal() < lvl.ordinal() ? cap : lvl;
    }

    /** Coarser of zombieSimLodTiles and zombieSimLodDrive (when enabled). */
    static zombie.UpdateSchedulerSimulationLevel effectiveSimLevel(zombie.UpdateSchedulerSimulationLevel lvl, float minDist, boolean isZombie) {
        zombie.UpdateSchedulerSimulationLevel a = simGuard.on ? lower(lvl, minDist, simTiles, simSteps) : lvl;
        zombie.UpdateSchedulerSimulationLevel b = simDriveGuard.on ? lowerDrive(lvl, minDist, driveMode, isZombie) : lvl;
        return a.ordinal() <= b.ordinal() ? a : b;
    }

    /**
     * The guard a failure of the shared cull code is charged to: the cap's while it is on, else the budget's, else the blend count's
     * (the code that threw serves all three; the budget's own clock reads are charged to its guard where they happen).
     */
    static Guard cullGuard() { return capGuard.on ? capGuard : budgetGuard.on ? budgetGuard : blendGuard; }

    /** sceneCullZombies entry: the blend count, then (when the cap or the budget is on) the cull's counters. */
    static void enterCull() {
        culls++;
        if (dynOn) try { dynTick(FrameClock.stepMs, System.nanoTime()); } catch (Throwable t) { cullGuard().fail(t); }
        if (blendGuard.on && PerformanceSettings.numberZombiesBlended != blended) PerformanceSettings.numberZombiesBlended = blended;
        if (capGuard.on || budgetGuard.on) beginCull(PerformanceSettings.numberZombiesBlended);
    }

    static void beginCull(int blendNow) {
        grants = adds = depth = 0;
        addNs = 0;
        inflightRewrite = false;
        inflightT0 = 0;
        effCap = effectiveCap(capGuard.on ? cap : 0, blendNow);
        cullThread = Thread.currentThread();
        inCull = true;
    }

    static void endCull() {
        grantsTotal += grants;
        inCull = false;
    }

    /** Closes a cull opened by the current thread, whatever the keys say now. */
    static void exitIfOpen() {
        if (!inCull) return;
        try {
            if (Thread.currentThread() == cullThread) endCull();
        } catch (Throwable t) { cullGuard().fail(t); }
    }

    /** IsoGameCharacter.setSceneCulled entry transition. */
    static boolean onCulledEnter(Object self, boolean culled) {
        if (!inCull) return culled;
        try {
            if (Thread.currentThread() != cullThread) return culled;
            if (depth++ > 0 || culled) return culled;
            boolean added = ((zombie.characters.IsoGameCharacter) self).isAddedToModelManager();
            // a body Project Real Limbs owns keeps its model: a culled one gets no bone pass and falls back to the game's ragdoll
            if (self instanceof zombie.characters.IsoZombie && LimbsCoord.owns(self)) { grants++; return false; }
            if (decide(false, added)) {
                inflightRewrite = true;
                return true;
            }
            if (!added && budgetGuard.on) {
                try { inflightT0 = System.nanoTime(); }
                catch (Throwable t) { budgetGuard.fail(t); }
            }
            return false;
        } catch (Throwable t) {
            cullGuard().fail(t);
            inflightRewrite = false;
            inflightT0 = 0;
            return culled;
        }
    }

    /** IsoGameCharacter.setSceneCulled exit transition (also on a throw). */
    static void onCulledExit(Object self) {
        if (!inCull) return;
        try {
            if (Thread.currentThread() != cullThread) return;
            if (depth > 0 && --depth > 0) return;
            boolean rewritten = inflightRewrite;
            long t0 = inflightT0;
            if (!rewritten && t0 == 0) return;
            inflightRewrite = false;
            inflightT0 = 0;
            if (rewritten) {
                // stock's culled branch also ends the blend: the call stock would have made past its own limit
                zombie.characters.IsoGameCharacter c = (zombie.characters.IsoGameCharacter) self;
                if (c.hasAnimationPlayer()) c.getAnimationPlayer().doBlending = false;
            } else {
                // the clock is armed only for a zombie not yet in the model manager, so this is always a first-time add
                try { granted(false, System.nanoTime() - t0); }
                catch (Throwable t) { budgetGuard.fail(t); }
            }
        } catch (Throwable t) { cullGuard().fail(t); }
    }

    static boolean inCull() { return inCull; }
    static Thread cullThread() { return cullThread; }
    static int depth() { return depth; }
    static boolean inflightClean() { return !inflightRewrite && inflightT0 == 0; }
    static void setDepthForTest(int d) { depth = d; }

    /** Tempo: the cap never starves the blend budget. 0 stays 0 (no cap). */
    static int effectiveCap(int cap, int blendNow) { return cap <= 0 ? 0 : Math.max(cap, blendNow); }

    /**
     * The stock call {@code setSceneCulled(culled)} of the cull loop for a zombie ({@code added}: it is already in the model manager).
     * Returns true when a grant must become a culled call. Culled calls are stock's own and pass uncounted.
     */
    static boolean decide(boolean culled, boolean added) {
        if (culled) return false;
        int n = grants++;
        if (effCap > 0 && !keep(added, n, effCap, band)) { capped++; return true; }
        if (budgetGuard.on && !added && (!ZombieSpawn.modelAddsAllowed() || budgetNs > 0 && adds > 0 && addNs >= budgetNs)) { deferred++; return true; }
        if (!added && adds > 0 && !FrameBudget.take(FrameBudget.Lane.MODEL_ADD, addNs / adds)) { deferred++; return true; }
        return false;
    }

    private static final java.util.concurrent.atomic.LongAdder PAIRS = Work.counter("devZombieLodPricedPairs");   // first-time model adds timed for zombieModelAddBudgetUs; not zombieLodPriced's readings

    /** After a grant that was not rewritten: a first-time add costs its time against the cull's budget. */
    static void granted(boolean added, long ns) {
        if (!added) { adds++; addNs += ns; PAIRS.increment(); FrameBudget.spent(FrameBudget.Lane.MODEL_ADD, ns); }
    }

    static void resetForTest() {
        blendGuard.on = capGuard.on = budgetGuard.on = false;
        blended = cap = 0;
        budgetNs = 0;
        simGuard.on = false;
        simTiles = 0;
        simSteps = 1;
        inCull = false;
        cullThread = null;
        pricedOn = pricedWanted = false;
        band = 0;
        grants = adds = effCap = depth = 0;
        addNs = 0;
        inflightRewrite = false;
        inflightT0 = 0;
        capped = deferred = culls = grantsTotal = blockCulls = blockModels = 0;
    }
}
