package pzbutter;

/** Plan 8 checks (zombies and entities; Task 1: keys and template, Task 2: zero-length facing). Run from SelfTest.main. Later tasks append their calls to run(). */
final class ZombieTest {
    private ZombieTest() {}

    static void run() throws Exception {
        try { runAll(); }
        catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new Exception(t); }
    }

    static void runAll() throws Throwable {
        plan8KeysDefaults();
        settingsTemplateHasPlan8Keys();
        facingPredicateIsStock();
        facingSkipsOnlyWhatStockThrows();
        facingOtherThreadPassesThrough();
        facingHolderSelectsFloatOverload();
        cullCapCountsGrantsInOrder();
        cullCapNeverBelowBlend();
        modelBudgetDefersFirstTimeAdds();
        blendCountWritten();
        blendZeroWritesNothing();
        lodKeysParse();
        cullNestedAndOutsidePassThrough();
        cullHoldersTargetStock();
        cullShimsOpenAndCloseOnGameThread();
        cullFailuresChargeTheRunningFeature();
        cullOtherThreadPassesThrough();
        cullCulledCallsPassAndBalance();
        simLodSteps();
        simLodOffReturnsStock();
        simLodPassesThroughWhenItShould();
        simLodHolderTargetsStock();
        spottedStackMatchesStack();
        spottedAddKeepsSetFresh();
        spottedCopiesAndIsAStack();
        spottedViewWriteAfterRebuild();
        spottedCloneHasItsOwnSet();
        losShimOffTouchesNothing();
        losShimSwapsOnce();
        losHolderTargetsStock();
        cullSortOrderIsStock();
        cullSortCompareArithmetic();
        cullSortLeavesOtherSortsAlone();
        cullSortShimPicksStockOnly();
        cullSortInitFindsGameClass();
        cullSortHolderTargetsStock();
        statsGetMatchesStock();
        statsGetFallsBackToStock();
        statsShimOffTouchesNothing();
        removedFlyweightKeyIsKept();
        smallHoldersTargetStock();
        entityTimingSumsOutermost();
        entityTimingMinuteLine();
        entityTimingIgnoresIdleFrames();
        entityTimingUnbalancedEndsIgnored();
        entityTimingMinuteRolls();
        entityTimingWritesEntityOut();
        entityTimingShimsCountPhases();
        timingHoldersTargetStock();
        frameHolderEndsEntityTiming();
        zombieStatsLine();
        zombieStatsCadence();
        zombieStatsAnimLine();
        zombieStatsFrameEnd();
        zombieFovCone();
        zombieVocalSet();
        zombieShimsOffTouchNothing();
    }

    static final String[] PLAN8_FLAGS = {"zeroFacingFix", "playerLosFast", "zombieCullSortFast", "statsNoBox", "entityTiming", "zombieFovAwareness", "zombieVocalSet"};
    // on by default since 2026-11-12 (S6 frame log)
    static final java.util.Set<String> PLAN8_ON = java.util.Set.of("playerLosFast", "zombieCullSortFast", "zombieVocalSet");

    static void plan8KeysDefaults() {
        Settings.load(SelfTest.write(Settings.render(new java.util.Properties()).replace("\nenabled=false\n", "\nenabled=true\n")));
        for (String k : PLAN8_FLAGS) assert Settings.flag(k) == PLAN8_ON.contains(k) : k;
        assert Settings.num("numberZombiesBlended") == 0 && Settings.num("zombieLodFixed3d") == 0;
        assert Settings.num("zombieModelAddBudgetUs") == 0 && Settings.num("zombieSimLodTiles") == 0;
        assert Settings.num("zombieSimLodSteps") == 1;
    }

    static void settingsTemplateHasPlan8Keys() {
        String t = Settings.render(new java.util.Properties());
        for (String k : new String[] {"zeroFacingFix=false", "numberZombiesBlended=0", "zombieLodFixed3d=0", "zombieModelAddBudgetUs=0",
                "zombieSimLodTiles=0", "zombieSimLodSteps=1", "playerLosFast=true", "zombieCullSortFast=true", "statsNoBox=false",
                "entityTiming=false", "zombieFovAwareness=false", "zombieVocalSet=true"})
            assert SelfTest.dflt(k) : k;
        for (String k : new String[] {"zombieLodFixed3d", "zombieModelAddBudgetUs", "zombieSimLodTiles"})
            assert Keys.BY_NAME.get(k).doc().startsWith(k + ": changes the simulation") : k;
    }

    // ---- Task 2: zero-length facing ----

    /** The game's own throw condition: setForwardDirection runs Vector2.normalize, then PZMath.equal(len, 0f). */
    static boolean stockThrows(float x, float y) {
        zombie.iso.Vector2 v = new zombie.iso.Vector2(x, y);
        return zombie.core.math.PZMath.equal(v.normalize(), 0f);
    }

    static void facingPredicateIsStock() {
        float[] v = {0f, -0f, Float.MIN_VALUE, -Float.MIN_VALUE, 1e-40f, 1e-30f, 1e-23f, 7e-8f, 9.99e-8f, 1e-7f, 1.01e-7f, 1e-6f, 1e-3f,
            0.5f, 0.99999f, 1f, -1f, 1.00001f, 3f, 1e19f, 1e20f, Float.MAX_VALUE, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (float x : v) for (float y : v) assert FacingFix.wouldThrow(x, y) == stockThrows(x, y) : x + "," + y;
        java.util.Random r = new java.util.Random(8);
        for (int i = 0; i < 500_000; i++) {
            float x = i % 2 == 0 ? Float.intBitsToFloat(r.nextInt()) : (float) (r.nextGaussian() * Math.pow(10, -r.nextInt(12)));
            float y = i % 3 == 0 ? 0f : (float) (r.nextGaussian() * Math.pow(10, -r.nextInt(12)));
            assert FacingFix.wouldThrow(x, y) == stockThrows(x, y) : x + "," + y;
        }
    }

    static void facingSkipsOnlyWhatStockThrows() {
        Thread saved = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();   // this test runs on the game thread's stand-in
        try {
            FacingFix.resetForTest(); FacingFix.guard.on = true;
            assert ZombiePatches.onForward(0f, 0f) && ZombiePatches.onForward(1e-30f, 0f) && FacingFix.kept == 2;
            assert !ZombiePatches.onForward(1e-6f, 0f) && !ZombiePatches.onForward(0f, 1f) && !ZombiePatches.onForward(Float.NaN, 0f) && FacingFix.kept == 2;
            FacingFix.guard.on = false;
            assert !ZombiePatches.onForward(0f, 0f) && FacingFix.kept == 2;
            FacingFix.resetForTest();
        } finally { FrameClock.mainThread = saved; }
    }

    // any thread: the zero-length call is skipped and counted on a worker, and before the game thread is known (mainThread null)
    static void facingOtherThreadPassesThrough() throws InterruptedException {
        Thread saved = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        try {
            FacingFix.resetForTest(); FacingFix.guard.on = true;
            boolean[] skipped = {false, false};
            Thread t = new Thread(() -> { skipped[0] = ZombiePatches.onForward(0f, 0f); skipped[1] = ZombiePatches.onForward(0f, 1f); });
            t.start(); t.join(5000);
            assert !t.isAlive() && skipped[0] && !skipped[1] && FacingFix.kept == 1;
            FrameClock.mainThread = null;
            assert ZombiePatches.onForward(0f, 0f) && FacingFix.kept == 2;
            assert FacingFix.drain() == 2 && FacingFix.drain() == 0;
            FacingFix.resetForTest();
        } finally { FrameClock.mainThread = saved; }
    }

    static void facingHolderSelectsFloatOverload() throws Exception {
        java.lang.reflect.Method m = ZombiePatches.ForwardDirection.class.getMethod("enter", float.class, float.class);
        me.zed_0xff.zombie_buddy.Patch p = ZombiePatches.ForwardDirection.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        assert p.className().equals("zombie.characters.IsoGameCharacter") && p.methodName().equals("setForwardDirection");
        assert m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnEnter.class).skipOn();
    }

    // ---- Task 3: blend count, 3D cap and model budget ----

    static void cullCapCountsGrantsInOrder() {
        ZombieLod.resetForTest(); ZombieLod.capGuard.on = true; ZombieLod.cap = 50;
        ZombieLod.beginCull(20);
        for (int i = 0; i < 50; i++) assert !ZombieLod.decide(false, true) : i;
        assert ZombieLod.decide(false, true) && ZombieLod.decide(false, false);   // the 51st and 52nd grants become sprites
        assert !ZombieLod.decide(true, true) && ZombieLod.grants == 52;           // stock's own culled calls pass, uncounted
        assert ZombieLod.capped == 2 && ZombieLod.deferred == 0;
        ZombieLod.endCull();
        ZombieLod.beginCull(20);
        assert !ZombieLod.decide(false, true) && ZombieLod.grants == 1;            // a new cull counts from 0
        ZombieLod.endCull(); ZombieLod.resetForTest();
    }

    static void cullCapNeverBelowBlend() {
        ZombieLod.resetForTest(); ZombieLod.capGuard.on = true; ZombieLod.cap = 50;
        ZombieLod.beginCull(64);
        for (int i = 0; i < 64; i++) assert !ZombieLod.decide(false, true) : i;
        assert ZombieLod.decide(false, true);
        assert ZombieLod.effectiveCap(0, 64) == 0 && ZombieLod.effectiveCap(300, 20) == 300;
        ZombieLod.endCull(); ZombieLod.resetForTest();
    }

    static void modelBudgetDefersFirstTimeAdds() {
        ZombieLod.resetForTest(); ZombieLod.budgetGuard.on = true; ZombieLod.budgetNs = 1_000_000L;
        ZombieLod.beginCull(20);
        assert !ZombieLod.decide(false, false); ZombieLod.granted(false, 2_000_000L);   // the first add of a cull always passes
        assert ZombieLod.decide(false, false);                                          // budget spent: the next first-time add waits
        assert !ZombieLod.decide(false, true);                                          // a zombie that has its model keeps it
        ZombieLod.endCull();
        ZombieLod.beginCull(20);
        assert !ZombieLod.decide(false, false); ZombieLod.granted(false, 300_000L);
        assert !ZombieLod.decide(false, false); ZombieLod.granted(false, 300_000L);
        assert !ZombieLod.decide(false, false); ZombieLod.granted(false, 500_000L);     // 0.6 ms < 1 ms: passes; now 1.1 ms
        assert ZombieLod.decide(false, false) && ZombieLod.deferred == 2;
        ZombieLod.endCull(); ZombieLod.resetForTest();
    }

    static void blendCountWritten() {
        ZombieLod.resetForTest(); ZombieLod.blendGuard.on = true; ZombieLod.blended = 10;
        ZombieLod.enterCull();
        assert zombie.core.PerformanceSettings.numberZombiesBlended == 10 && !ZombieLod.inCull();   // blend alone does not open a cull
        ZombieLod.exitIfOpen();
        zombie.core.PerformanceSettings.numberZombiesBlended = 20; ZombieLod.resetForTest();
    }

    static void blendZeroWritesNothing() {
        ZombieLod.resetForTest();
        zombie.core.PerformanceSettings.numberZombiesBlended = 20;
        ZombieLod.enterCull(); ZombieLod.exitIfOpen();
        assert zombie.core.PerformanceSettings.numberZombiesBlended == 20 && !ZombieLod.inCull();
    }

    static void lodKeysParse() {
        Settings.load(SelfTest.write("enabled=true\nzombieLodFixed3d=10\nnumberZombiesBlended=99\nzombieModelAddBudgetUs=500\n"));
        ZombieLod.init();
        assert ZombieLod.cap == 50 && ZombieLod.blended == 64 && ZombieLod.budgetNs == 500_000L;
        assert ZombieLod.capGuard.on && ZombieLod.blendGuard.on && ZombieLod.budgetGuard.on;
        Settings.load(SelfTest.write("enabled=false\nzombieLodFixed3d=300\n"));
        ZombieLod.init();
        assert ZombieLod.cap == 0 && !ZombieLod.capGuard.on;
        ZombieLod.resetForTest();
    }

    // ---- Task 4: cull hooks ----

    static void cullNestedAndOutsidePassThrough() {
        ZombieLod.resetForTest();
        assert !ZombiePatches.onCulledEnter(null, false) && ZombiePatches.onCulledEnter(null, true);   // no cull open: arguments untouched, self never read
        ZombiePatches.onCulledExit(null);
        ZombieLod.capGuard.on = true; ZombieLod.cap = 50; ZombieLod.beginCull(20);
        ZombieLod.setDepthForTest(1);                                                                 // a call made from inside a setSceneCulled
        assert !ZombiePatches.onCulledEnter(null, false) && ZombieLod.grants == 0 && ZombieLod.depth() == 2;
        ZombiePatches.onCulledExit(null);
        assert ZombieLod.depth() == 1;
        ZombieLod.endCull(); ZombieLod.resetForTest();
    }

    static void cullHoldersTargetStock() {
        java.util.Map<String, String> want = java.util.Map.of("SceneCull", "zombie.iso.IsoWorld.sceneCullZombies",
            "SceneCulled", "zombie.characters.IsoGameCharacter.setSceneCulled");
        for (java.util.Map.Entry<String, String> e : want.entrySet()) {
            Class<?> c = null;
            for (Class<?> x : ZombiePatches.class.getDeclaredClasses()) if (x.getSimpleName().equals(e.getKey())) c = x;
            assert c != null : e.getKey();
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            assert (p.className() + "." + p.methodName()).equals(e.getValue());
            boolean exitOk = false;
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                me.zed_0xff.zombie_buddy.Patch.OnExit x = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
                if (x != null) exitOk = x.onThrowable() == Throwable.class && x.suppress() == Throwable.class;
            }
            assert exitOk : e.getKey();
        }
    }

    // m2: a failure in the cull shims is charged to the feature that is running, so five budget failures switch the budget off, not the cap
    static void cullFailuresChargeTheRunningFeature() {
        Thread saved = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        try {
            ZombieLod.resetForTest();
            ZombieLod.budgetGuard.on = true; ZombieLod.budgetNs = 500_000;
            ZombiePatches.onCullEnter();
            assert ZombieLod.inCull();
            for (int i = 0; i < 5; i++) { ZombieLod.setDepthForTest(0); assert !ZombiePatches.onCulledEnter(new Object(), false); }   // not a character: the shim catches
            assert !ZombieLod.budgetGuard.on && !ZombieLod.capGuard.on : "budget guard charged";
            ZombiePatches.onCullExit();
            ZombieLod.resetForTest();
            ZombieLod.capGuard.on = true; ZombieLod.cap = 50; ZombieLod.budgetGuard.on = true; ZombieLod.budgetNs = 500_000;
            ZombiePatches.onCullEnter();
            for (int i = 0; i < 5; i++) { ZombieLod.setDepthForTest(0); assert !ZombiePatches.onCulledEnter(new Object(), false); }
            assert !ZombieLod.capGuard.on && ZombieLod.budgetGuard.on : "cap charged first while it is on";
            ZombiePatches.onCullExit();
        } finally { FrameClock.mainThread = saved; ZombieLod.resetForTest(); }
    }

    // mine: the entry shim opens a cull only on the game thread with a key on, the exit shim closes it whatever the keys say by then
    static void cullShimsOpenAndCloseOnGameThread() {
        Thread saved = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        try {
            ZombieLod.resetForTest();
            ZombiePatches.onCullEnter();
            assert !ZombieLod.inCull();                                                // every key off: nothing opened
            ZombieLod.capGuard.on = true; ZombieLod.cap = 50;
            FrameClock.mainThread = null;
            ZombiePatches.onCullEnter();
            assert !ZombieLod.inCull();                                                // not the game thread
            FrameClock.mainThread = Thread.currentThread();
            ZombiePatches.onCullEnter();
            assert ZombieLod.inCull() && ZombieLod.cullThread() == Thread.currentThread() && ZombieLod.effCap == 50;
            ZombieLod.capGuard.on = false;                                             // switched off mid-cull: the cull is still closed
            ZombiePatches.onCullExit();
            assert !ZombieLod.inCull();
            ZombiePatches.onCullExit();                                                // no cull open: nothing happens
            ZombieLod.resetForTest();
        } finally { FrameClock.mainThread = saved; ZombieLod.resetForTest(); }
    }

    // mine: a setSceneCulled call from another thread during a cull keeps its argument and leaves the counters alone
    static void cullOtherThreadPassesThrough() throws InterruptedException {
        ZombieLod.resetForTest();
        ZombieLod.capGuard.on = true; ZombieLod.cap = 50; ZombieLod.beginCull(20);
        boolean[] r = {false, true};
        Thread t = new Thread(() -> {
            r[0] = ZombiePatches.onCulledEnter(null, false);
            r[1] = ZombiePatches.onCulledEnter(null, true);
            ZombiePatches.onCulledExit(null);
            ZombiePatches.onCullExit();                                                // does not close the main thread's cull
        });
        t.start(); t.join(5000);
        assert !t.isAlive() && !r[0] && r[1] && ZombieLod.grants == 0 && ZombieLod.depth() == 0 && ZombieLod.inCull();
        ZombieLod.endCull(); ZombieLod.resetForTest();
    }

    // mine: stock's own culled calls pass, count a depth and balance at the exit; self is never read for them
    static void cullCulledCallsPassAndBalance() {
        ZombieLod.resetForTest();
        ZombieLod.capGuard.on = true; ZombieLod.cap = 50; ZombieLod.beginCull(20);
        for (int i = 0; i < 100; i++) {
            assert ZombiePatches.onCulledEnter(null, true) && ZombieLod.depth() == 1 : i;
            ZombiePatches.onCulledExit(null);
            assert ZombieLod.depth() == 0 : i;
        }
        assert ZombieLod.grants == 0 && ZombieLod.inflightClean();
        ZombieLod.endCull(); ZombieLod.resetForTest();
    }

    // ---- Task 5: one more update tier ----

    static void simLodSteps() {
        zombie.UpdateSchedulerSimulationLevel FULL = zombie.UpdateSchedulerSimulationLevel.FULL, HALF = zombie.UpdateSchedulerSimulationLevel.HALF,
            QUARTER = zombie.UpdateSchedulerSimulationLevel.QUARTER, SIXTEENTH = zombie.UpdateSchedulerSimulationLevel.SIXTEENTH;
        assert ZombieLod.lower(FULL, 19.9f, 20, 1) == FULL && ZombieLod.lower(FULL, 20f, 20, 1) == FULL && ZombieLod.lower(FULL, 20.01f, 20, 1) == HALF;
        assert ZombieLod.lower(FULL, 39f, 20, 2) == HALF && ZombieLod.lower(FULL, 41f, 20, 2) == QUARTER;
        assert ZombieLod.lower(HALF, 100f, 20, 3) == SIXTEENTH && ZombieLod.lower(SIXTEENTH, 1000f, 20, 3) == SIXTEENTH;
        assert ZombieLod.lower(FULL, Float.NaN, 20, 3) == FULL;
    }

    static void simLodOffReturnsStock() {
        ZombieLod.resetForTest();
        zombie.UpdateSchedulerSimulationLevel r = zombie.UpdateSchedulerSimulationLevel.HALF;
        assert ZombiePatches.onSimLevel(null, null, r) == r;          // key off: nothing read
        Settings.load(SelfTest.write("enabled=true\nzombieSimLodTiles=20\nzombieSimLodSteps=7\n"));
        ZombieLod.init();
        assert ZombieLod.simGuard.on && ZombieLod.simTiles == 20 && ZombieLod.simSteps == 3;
        Settings.load(SelfTest.write("enabled=false\nzombieSimLodTiles=20\n"));
        ZombieLod.init();
        assert !ZombieLod.simGuard.on && ZombieLod.simTiles == 0;
        ZombieLod.resetForTest();
    }

    // mine: with the key on the shim still hands back the game's level off the game thread, for a null level and for the lowest level,
    // without touching the scheduler or the object (both null here)
    static void simLodPassesThroughWhenItShould() throws InterruptedException {
        Thread saved = FrameClock.mainThread;
        ZombieLod.resetForTest();
        ZombieLod.simGuard.on = true; ZombieLod.simTiles = 20; ZombieLod.simSteps = 3;
        try {
            zombie.UpdateSchedulerSimulationLevel half = zombie.UpdateSchedulerSimulationLevel.HALF;
            FrameClock.mainThread = Thread.currentThread();
            assert ZombiePatches.onSimLevel(null, null, null) == null;
            assert ZombiePatches.onSimLevel(null, null, zombie.UpdateSchedulerSimulationLevel.SIXTEENTH) == zombie.UpdateSchedulerSimulationLevel.SIXTEENTH;
            FrameClock.mainThread = null;
            assert ZombiePatches.onSimLevel(null, null, half) == half;                    // not the game thread: a null scheduler is never read
            FrameClock.mainThread = Thread.currentThread();
            zombie.UpdateSchedulerSimulationLevel[] got = {null};
            Thread t = new Thread(() -> got[0] = ZombiePatches.onSimLevel(null, null, half));
            t.start(); t.join(5000);
            assert !t.isAlive() && got[0] == half;
            // a failure on the game thread (null scheduler) hands back the game's level and counts against the guard
            assert ZombiePatches.onSimLevel(null, null, half) == half;
        } finally { FrameClock.mainThread = saved; ZombieLod.resetForTest(); }
    }

    static void simLodHolderTargetsStock() throws Exception {
        me.zed_0xff.zombie_buddy.Patch p = ZombiePatches.SimLevel.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        assert p.className().equals("zombie.MovingObjectUpdateScheduler") && p.methodName().equals("getUpdateSchedulerSimulationLevelForObject");
        boolean exit = false;
        for (java.lang.reflect.Method m : ZombiePatches.SimLevel.class.getDeclaredMethods()) {
            me.zed_0xff.zombie_buddy.Patch.OnExit x = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
            if (x != null) exit = x.onThrowable() != Throwable.class;
        }
        assert exit;                                                                     // no onThrowable: the classifier's own exception passes
    }

    // ---- Task 6: player sight memo ----

    static void spottedStackMatchesStack() {
        java.util.Random r = new java.util.Random(88);
        Object[] pool = new Object[40];
        for (int i = 0; i < pool.length; i++) pool[i] = new Object();
        for (int run = 0; run < 200; run++) {
            java.util.Stack<Object> a = new java.util.Stack<>();
            SpottedStack<Object> b = new SpottedStack<>();
            for (int step = 0; step < 400; step++) {
                Object o = pool[r.nextInt(pool.length)];
                int n = a.size();
                switch (r.nextInt(17)) {
                    case 0 -> { assert a.add(o) == b.add(o); }
                    case 1 -> { a.push(o); b.push(o); }
                    case 2 -> { a.addElement(o); b.addElement(o); }
                    case 3 -> { assert a.remove(o) == b.remove(o); }
                    case 4 -> { if (n > 0) { int i = r.nextInt(n); assert a.remove(i) == b.remove(i); } }
                    case 5 -> { if (n > 0) assert a.pop() == b.pop(); }
                    case 6 -> { if (n > 0) { int i = r.nextInt(n); assert a.set(i, o) == b.set(i, o); } }
                    case 7 -> { if (n > 0) { int i = r.nextInt(n); a.setElementAt(o, i); b.setElementAt(o, i); } }
                    case 8 -> { int i = r.nextInt(n + 1); a.insertElementAt(o, i); b.insertElementAt(o, i); }
                    case 9 -> { java.util.List<Object> l = java.util.List.of(o, pool[r.nextInt(pool.length)]); assert a.addAll(l) == b.addAll(l); }
                    case 10 -> { java.util.Set<Object> s = java.util.Set.of(o); assert a.removeAll(s) == b.removeAll(s); }
                    case 11 -> { assert a.removeIf(x -> x == o) == b.removeIf(x -> x == o); }
                    case 12 -> { if (r.nextInt(20) == 0) { a.clear(); b.clear(); } }
                    case 13 -> { java.util.Iterator<Object> ia = a.iterator(), ib = b.iterator(); while (ia.hasNext()) { Object x = ia.next(); ib.next(); if (x == o) { ia.remove(); ib.remove(); } } }
                    case 14 -> { if (n > 0) { int i = r.nextInt(n); a.subList(i, n).clear(); b.subList(i, n).clear(); } }
                    case 15 -> { if (n > 0) { java.util.ListIterator<Object> la = a.listIterator(), lb = b.listIterator(); la.next(); lb.next(); la.set(o); lb.set(o); } }
                    default -> { if (r.nextInt(30) == 0) { a.removeAllElements(); b.removeAllElements(); } }
                }
                assert a.equals(b) : run + "/" + step;
                for (Object p : pool) assert a.contains(p) == b.contains(p) && a.indexOf(p) == b.indexOf(p) && a.lastIndexOf(p) == b.lastIndexOf(p);
            }
        }
    }

    static void spottedAddKeepsSetFresh() {
        SpottedStack<Object> b = new SpottedStack<>();
        long r0 = SpottedStack.rebuilds;
        for (int i = 0; i < 1000; i++) { Object o = new Object(); assert !b.contains(o); b.add(o); assert b.contains(o) && b.indexOf(o) == i; }
        b.clear();
        assert !b.contains(new Object()) && SpottedStack.rebuilds == r0;           // updateLOS's own operations never rebuild
    }

    static void spottedCopiesAndIsAStack() {
        java.util.Stack<Object> s = new java.util.Stack<>();
        Object x = new Object(), y = new Object();
        s.add(x); s.add(y); s.add(x);
        SpottedStack<Object> c = new SpottedStack<>(s);
        assert c.equals(s) && c.contains(x) && c.contains(y) && c.size() == 3 && c instanceof java.util.Stack;
        assert c.remove(x) && c.contains(x) && c.remove(x) && !c.contains(x);       // duplicates: present until the last copy goes
    }

    // mine: a view made before a rebuild writes after it; the set still follows (the modCount check, and the overridden set())
    static void spottedViewWriteAfterRebuild() {
        Object x = new Object(), y = new Object(), z = new Object();
        SpottedStack<Object> b = new SpottedStack<>();
        b.add(x); b.add(y);
        java.util.Iterator<Object> it = b.iterator();
        assert b.contains(x) && b.contains(y);                                      // rebuilds: the views predate it
        it.next(); it.remove();
        assert !b.contains(x) && b.contains(y) && b.size() == 1;
        java.util.List<Object> sub = b.subList(0, 1);
        assert b.contains(y);
        sub.set(0, z);
        assert !b.contains(y) && b.contains(z) && b.indexOf(z) == 0;
        sub.clear();
        assert !b.contains(z) && b.isEmpty();
    }

    // mine: a clone does not share the set
    static void spottedCloneHasItsOwnSet() {
        Object x = new Object(), y = new Object();
        SpottedStack<Object> b = new SpottedStack<>();
        b.add(x);
        @SuppressWarnings("unchecked") SpottedStack<Object> c = (SpottedStack<Object>) b.clone();
        c.add(y);
        assert c.contains(x) && c.contains(y) && b.contains(x) && !b.contains(y) && b.size() == 1 && c.size() == 2;
        b.clear();
        assert c.contains(x) && !b.contains(x);
    }

    static void losShimOffTouchesNothing() {
        ZombiePatches.losGuard.on = false;
        ZombiePatches.onLosEnter(null); ZombiePatches.onLosExit();                   // no throw, no player read
    }

    // mine: with the key on, a non-game thread and a failing call leave the player alone and never throw; the guard counts the failure
    static void losShimSwapsOnce() throws InterruptedException {
        Thread saved = FrameClock.mainThread;
        ZombiePatches.losGuard.on = true;
        try {
            FrameClock.mainThread = Thread.currentThread();
            ZombiePatches.onLosEnter(null);                                           // a null player: caught, stock path
            FrameClock.mainThread = null;
            ZombiePatches.onLosEnter(new Object());                                   // not the game thread: the player is never read
            assert ZombiePatches.losGuard.on;
        } finally { FrameClock.mainThread = saved; ZombiePatches.losGuard.on = false; }
    }

    static void losHolderTargetsStock() throws Exception {
        me.zed_0xff.zombie_buddy.Patch p = ZombiePatches.UpdateLos.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        assert p.className().equals("zombie.characters.IsoPlayer") && p.methodName().equals("updateLOS");
        boolean exit = false;
        for (java.lang.reflect.Method m : ZombiePatches.UpdateLos.class.getDeclaredMethods()) {
            me.zed_0xff.zombie_buddy.Patch.OnExit x = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
            if (x != null) exit = x.onThrowable() == Throwable.class && x.suppress() == Throwable.class;
        }
        assert exit;
    }

    // ---- Task 7: cull sort memo ----

    static void cullSortOrderIsStock() throws Throwable {
        java.util.Random r = new java.util.Random(808);
        int threw = 0;
        for (int run = 0; run < 300; run++) {
            int n = run < 12 ? run : r.nextInt(3000);
            Object[] items = new Object[n];
            java.util.IdentityHashMap<Object, Float> sc = new java.util.IdentityHashMap<>();
            for (int i = 0; i < n; i++) {
                items[i] = new Object();
                float f = switch (r.nextInt(8)) { case 0 -> Float.NaN; case 1 -> 0f; case 2 -> -0f; case 3 -> (float) r.nextInt(5); default -> r.nextFloat() * 100f; };
                sc.put(items[i], f);
            }
            if (run % 7 == 0) java.util.Arrays.sort(items, (x, y) -> Float.compare(sc.get(x), sc.get(y)));   // long ascending runs
            if (run % 11 == 0) java.util.Collections.reverse(java.util.Arrays.asList(items));
            int lo = n > 20 && run % 5 == 0 ? 5 : 0, hi = n > 20 && run % 5 == 0 ? n - 3 : n;
            Object[] a = items.clone(), b = items.clone();
            // with NaN scores (equal to everything) the game's TimSort may itself reject the comparator: then ours must reject it the same way
            // and leave the array in the same half-sorted state, since the comparison sequence is the same
            String stockEnd = null, fastEnd = null;
            try { stockSort(a, (x, y) -> CullSort.compareScores(sc.get(x), sc.get(y)), lo, hi); }
            catch (IllegalArgumentException e) { stockEnd = e.getMessage(); threw++; }
            int[] calls = {0};
            CullSort.Memo fast = new CullSort.Memo();
            fast.s = z -> { calls[0]++; return sc.get(z); };
            try { java.util.Arrays.sort(b, lo, hi, fast); }
            catch (IllegalArgumentException e) { fastEnd = e.getMessage(); }
            fast.clear();
            assert java.util.Objects.equals(stockEnd, fastEnd) : run;
            // one score per element that was compared at all: all of them once the sort ran to the end
            assert java.util.Arrays.equals(a, b) && calls[0] <= hi - lo && (fastEnd != null || hi - lo < 2 || calls[0] == hi - lo) : run;
        }
        assert threw > 0 && threw < 300 : threw;                                           // both the accepted and the rejected case ran
    }

    /** The game's own sort of the cull list: 42.21 and the early 42.22 build used zombie.entity.util.TimSort, later builds List.sort (the JDK's TimSort). */
    static void stockSort(Object[] a, java.util.Comparator<Object> c, int lo, int hi) {
        Class<?> ts;
        try {
            ts = Class.forName("zombie.entity.util.TimSort");
        } catch (ClassNotFoundException e) {
            java.util.Arrays.sort(a, lo, hi, c);
            return;
        }
        try {
            ts.getMethod("doSort", Object[].class, java.util.Comparator.class, int.class, int.class)
                .invoke(ts.getDeclaredConstructor().newInstance(), a, c, lo, hi);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            throw new AssertionError(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void cullSortCompareArithmetic() {
        assert CullSort.compareScores(1f, 2f) == 1 && CullSort.compareScores(2f, 1f) == -1 && CullSort.compareScores(1f, 1f) == 0;
        assert CullSort.compareScores(Float.NaN, 1f) == 0 && CullSort.compareScores(1f, Float.NaN) == 0 && CullSort.compareScores(0f, -0f) == 0;
    }

    static void cullSortLeavesOtherSortsAlone() {
        CullSort.resetForTest();
        Object x = new Object();
        // no cull open: the game's compare runs
        CullSort.guard.on = true;
        assert ZombiePatches.onCullCompare(x, x, x) == CullSort.NO_ANSWER;
        CullSort.guard.on = false;
        ZombiePatches.onCullEnter();
        assert !CullSort.active && ZombiePatches.onCullCompare(x, x, x) == CullSort.NO_ANSWER;
        ZombiePatches.onCullExit();
        CullSort.resetForTest();
    }

    // mine: inside a cull (game thread) the game's comparator gets stored scores, each worked out once; another comparator, another
    // thread, a call outside a cull and a throwing score leave the game's compare to run; the exit empties the table and counts the cull
    static void cullSortShimPicksStockOnly() throws Throwable {
        Thread saved = FrameClock.mainThread;
        CullSort.resetForTest();
        java.util.Comparator<Object> game = (x, y) -> 0;
        Object[] a = {new Object(), new Object(), new Object()};
        try {
            FrameClock.mainThread = Thread.currentThread();
            CullSort.guard.on = true; CullSort.scoreClass = game.getClass(); CullSort.stock = game;
            int[] calls = {0};
            CullSort.score = z -> { calls[0]++; return z == a[0] ? 1f : 2f; };
            assert ZombiePatches.onCullCompare(game, a[0], a[1]) == CullSort.NO_ANSWER && calls[0] == 0;   // no cull open
            ZombiePatches.onCullEnter();
            assert CullSort.active;
            assert ZombiePatches.onCullCompare(new Object(), a[0], a[1]) == CullSort.NO_ANSWER && calls[0] == 0;   // not the game's comparator
            assert ZombiePatches.onCullCompare(game, a[0], a[1]) == 1 && calls[0] == 2;                 // 1 < 2: stock answers 1
            assert ZombiePatches.onCullCompare(game, a[1], a[0]) == -1 && calls[0] == 2;                // both stored
            assert ZombiePatches.onCullCompare(game, a[1], a[2]) == 0 && calls[0] == 3;                 // only a[2] is new
            assert CullSort.misses == 3;
            // another thread
            int[] got = {0};
            Thread t = new Thread(() -> got[0] = ZombiePatches.onCullCompare(game, a[0], a[1]));
            t.start(); t.join(5000);
            assert !t.isAlive() && got[0] == CullSort.NO_ANSWER;
            ZombiePatches.onCullExit();
            assert !CullSort.active && CullSort.sorts == 1 && CullSort.memo.count == 0;
            assert ZombiePatches.onCullCompare(game, a[0], a[1]) == CullSort.NO_ANSWER;               // closed again
            // a throwing score: the game's compare runs (and throws what it would); the table is empty after the cull
            CullSort.score = z -> { throw new IllegalStateException("score"); };
            ZombiePatches.onCullEnter();
            assert ZombiePatches.onCullCompare(game, a[0], a[1]) == CullSort.NO_ANSWER && CullSort.guard.on;
            ZombiePatches.onCullExit();
            assert CullSort.memo.count == 0 && CullSort.sorts == 1;                                   // nothing stored, nothing counted twice
        } finally { FrameClock.mainThread = saved; CullSort.resetForTest(); }
    }

    // mine: with the key on, init finds the game's comparator class and getScore without starting IsoWorld; with it off nothing is looked up
    static void cullSortInitFindsGameClass() throws Throwable {
        Settings.load(SelfTest.write("enabled=true\nzombieCullSortFast=true\n"));
        CullSort.resetForTest();
        CullSort.init();
        try {
            assert CullSort.guard.on && CullSort.scoreClass != null && CullSort.getScore != null && CullSort.stock == null;
            assert CullSort.scoreClass.getName().equals("zombie.iso.IsoWorld$CompScoreToPlayer");
            java.lang.reflect.Constructor<?> k = CullSort.scoreClass.getDeclaredConstructor();
            k.setAccessible(true);
            @SuppressWarnings("rawtypes") java.util.Comparator game = (java.util.Comparator) k.newInstance();
            CullSort.bind(game);
            assert CullSort.stock == game && CullSort.score != null;
            Settings.load(SelfTest.write("enabled=true\nzombieCullSortFast=false\n"));
            CullSort.resetForTest();
            CullSort.init();
            assert !CullSort.guard.on && CullSort.scoreClass == null;
        } finally {
            Settings.load(SelfTest.write("enabled=true\n"));
            CullSort.resetForTest();
        }
    }

    static void cullSortHolderTargetsStock() throws Exception {
        me.zed_0xff.zombie_buddy.Patch p = ZombiePatches.CullSortCompare.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        assert p.className().equals("zombie.iso.IsoWorld$CompScoreToPlayer") && p.methodName().equals("compare");
        boolean skip = false;
        for (java.lang.reflect.Method m : ZombiePatches.CullSortCompare.class.getDeclaredMethods()) {
            me.zed_0xff.zombie_buddy.Patch.OnEnter x = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnEnter.class);
            if (x != null) skip = x.skipOn();
        }
        assert skip;
        // the game still has that class with that method (a game update that renames them leaves the patch a silent no-op)
        boolean found = false;
        for (java.lang.reflect.Method m : Class.forName("zombie.iso.IsoWorld$CompScoreToPlayer").getDeclaredMethods()) found |= m.getName().equals("compare");
        assert found : "IsoWorld$CompScoreToPlayer.compare is gone";
    }

    // ---- Task 8: stat reads and state flags ----

    static void statsGetMatchesStock() {
        Settings.load(SelfTest.write("enabled=true\nstatsNoBox=true\n"));
        ZombieMisc.init();
        try {
            assert ZombieMisc.statsGuard.on;
            zombie.characters.Stats s = new zombie.characters.Stats();
            java.util.Random r = new java.util.Random(4);
            zombie.characters.CharacterStat[] all = zombie.characters.CharacterStat.ORDERED_STATS;
            assert all.length > 0;
            for (int round = 0; round < 50; round++) {
                for (zombie.characters.CharacterStat c : all) {
                    if (r.nextInt(3) == 0) s.set(c, r.nextFloat() * 2f - 0.5f);
                    long v = ZombieMisc.statsGet(s, c);
                    assert v >= 0 && Float.intBitsToFloat((int) v) == s.get(c) : c;
                    long w = ZombiePatches.onStatsGet(s, c);                      // the shim, guard on
                    assert w == v : c;
                }
            }
            ZombieMisc.statsGuard.on = false;
            assert ZombiePatches.onStatsGet(null, null) == -1;
        } finally { ZombieMisc.resetForTest(); }
    }

    /** Mine: a stored null (stock throws), a null stat and a failing read leave the stock path to run. */
    static void statsGetFallsBackToStock() {
        Settings.load(SelfTest.write("enabled=true\nstatsNoBox=true\n"));
        ZombieMisc.init();
        try {
            zombie.characters.Stats s = new zombie.characters.Stats();
            zombie.characters.CharacterStat c = zombie.characters.CharacterStat.HUNGER;
            java.util.Map<Object, Object> m = ZombieMisc.statsMapOf(s);
            m.put(c, null);                                                           // a key mapped to null: stock's getOrDefault gives null, then NPE
            assert ZombieMisc.statsGet(s, c) == -1;
            boolean threw = false;
            try { s.get(c); } catch (NullPointerException e) { threw = true; }
            assert threw;
            assert ZombieMisc.statsGet(s, null) == -1;
            m.remove(c);
            long v = ZombieMisc.statsGet(s, c);
            assert v >= 0 && Float.intBitsToFloat((int) v) == c.getDefaultValue() && Float.intBitsToFloat((int) v) == s.get(c);
            // -0f and NaN survive the packing bit for bit
            m.put(c, -0f);
            assert Float.floatToRawIntBits(Float.intBitsToFloat((int) ZombieMisc.statsGet(s, c))) == Float.floatToRawIntBits(-0f);
            m.put(c, Float.NaN);
            assert Float.isNaN(Float.intBitsToFloat((int) ZombieMisc.statsGet(s, c)));
            // an object that is not a Stats: the shim catches, counts one failure and answers stock
            assert ZombiePatches.onStatsGet(new Object(), c) == -1 && ZombieMisc.statsGuard.on;
        } finally { ZombieMisc.resetForTest(); Settings.load(SelfTest.write("enabled=true\n")); }
    }

    static void statsShimOffTouchesNothing() {
        ZombieMisc.resetForTest();
        assert ZombiePatches.onStatsGet(null, null) == -1;
        Settings.load(SelfTest.write("enabled=false\nstatsNoBox=true\n"));
        ZombieMisc.init();
        assert !ZombieMisc.statsGuard.on;
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    // popmanFlagsFlyweight was dropped: a settings file that still names it keeps the line (as an unknown key) and loads
    static void removedFlyweightKeyIsKept() {
        java.util.Properties p = new java.util.Properties();
        p.setProperty("popmanFlagsFlyweight", "true");
        String t = Settings.render(p);
        assert !t.contains("popmanFlagsFlyweight") : t;   // Plan 38: unknown lines are dropped
        Settings.load(SelfTest.write("enabled=true\npopmanFlagsFlyweight=true\n"));
        ZombiePatches.init();
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    static void smallHoldersTargetStock() throws Exception {
        me.zed_0xff.zombie_buddy.Patch p = ZombiePatches.StatsGet.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        assert p.className().equals("zombie.characters.Stats") && p.methodName().equals("get");
        for (Class<?> h : new Class<?>[] {ZombiePatches.StatsGet.class}) {
            boolean enterSkips = false, exitReturns = false;
            for (java.lang.reflect.Method m : h.getDeclaredMethods()) {
                me.zed_0xff.zombie_buddy.Patch.OnEnter e = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnEnter.class);
                if (e != null) enterSkips = e.skipOn();
                if (m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class) != null) exitReturns = true;
            }
            assert enterSkips && exitReturns : h;
        }
    }

    // ---- Task 9: entity phase timing and the off-path check ----

    static void entityTimingSumsOutermost() {
        EntityTiming.resetForTest(); EntityTiming.guard.on = true;
        EntityTiming.begin(EntityTiming.SIGHT, 1_000); EntityTiming.end(EntityTiming.SIGHT, 3_000);    // player 1
        EntityTiming.begin(EntityTiming.SIGHT, 5_000); EntityTiming.begin(EntityTiming.SIGHT, 6_000);   // player 2, nested call inside
        EntityTiming.end(EntityTiming.SIGHT, 7_000); EntityTiming.end(EntityTiming.SIGHT, 9_000);
        assert EntityTiming.frameTotal(EntityTiming.SIGHT) == 6_000;
        EntityTiming.resetForTest();
    }

    static void entityTimingMinuteLine() {
        long[][] s = new long[EntityTiming.PHASES][];
        for (int p = 0; p < EntityTiming.PHASES; p++) { s[p] = new long[100]; for (int i = 0; i < 100; i++) s[p][i] = (i + 1) * 10_000L * (p + 1); }
        String l = EntityTiming.minuteLine(100, 1234.56, 2000, s, 100);
        assert l.equals("[PZButter] entityTiming: 100 frames, zombies 1234.6/2000; ms p50/p95/max: classify 0.500/0.950/1.000, "
            + "update 1.000/1.900/2.000, postupdate 1.500/2.850/3.000, cull 2.000/3.800/4.000, sight 2.500/4.750/5.000") : l;
        // nearest rank on an unsorted prefix; entries past count are not read
        long[][] u = new long[EntityTiming.PHASES][];
        for (int p = 0; p < EntityTiming.PHASES; p++) u[p] = new long[] {3_000_000, 1_000_000, 2_000_000, 999_000_000};
        String m = EntityTiming.minuteLine(3, 2.0, 5, u, 3);
        assert m.startsWith("[PZButter] entityTiming: 3 frames, zombies 2.0/5; ms p50/p95/max: classify 2.000/3.000/3.000, update 2.000/3.000/3.000") : m;
        assert EntityTiming.minuteLine(0, 0, 0, u, 0).contains("classify 0.000/0.000/0.000");
    }

    static void entityTimingIgnoresIdleFrames() {
        EntityTiming.resetForTest(); EntityTiming.guard.on = true;
        EntityTiming.frameEnd(1_000_000_000L, 1L, 1L);                  // a menu frame: no phase ran
        assert EntityTiming.samples() == 0;
        EntityTiming.begin(EntityTiming.UPDATE, 0); EntityTiming.end(EntityTiming.UPDATE, 500_000);
        EntityTiming.frameEnd(1_016_000_000L, 2L, 2L);
        assert EntityTiming.samples() == 1;
        assert EntityTiming.frameTotal(EntityTiming.UPDATE) == 0;       // the frame was cleared
        EntityTiming.frameEnd(1_033_000_000L, 3L, 3L);                  // idle again
        assert EntityTiming.samples() == 1;
        EntityTiming.resetForTest();
    }

    /** Mine: an end without its begin (the key went on inside the call) adds nothing and does not unbalance the next pair. */
    static void entityTimingUnbalancedEndsIgnored() {
        EntityTiming.resetForTest(); EntityTiming.guard.on = true;
        EntityTiming.end(EntityTiming.CULL, 9_000);
        assert EntityTiming.frameTotal(EntityTiming.CULL) == 0;
        EntityTiming.begin(EntityTiming.CULL, 10_000); EntityTiming.end(EntityTiming.CULL, 12_000);
        assert EntityTiming.frameTotal(EntityTiming.CULL) == 2_000;
        EntityTiming.resetForTest();
    }

    /** Mine: the minute line goes out once 60 s have passed since the first frame, from the sampled frames, then the samples restart. */
    static void entityTimingMinuteRolls() {
        EntityTiming.resetForTest(); EntityTiming.guard.on = true;
        java.io.PrintStream out = System.out;
        java.io.ByteArrayOutputStream cap = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(cap, true));
        try {
            long t = 5_000_000_000L;
            EntityTiming.frameEnd(t, 0, 1);                                              // the first frame starts the minute
            for (int i = 0; i < 3; i++) {
                EntityTiming.begin(EntityTiming.UPDATE, 0); EntityTiming.end(EntityTiming.UPDATE, (i + 1) * 1_000_000L);
                EntityTiming.zombies(100 * (i + 1));
                EntityTiming.frameEnd(t + 1_000_000_000L * (i + 1), 0, i + 2);
            }
            assert cap.size() == 0 && EntityTiming.samples() == 3;
            EntityTiming.frameEnd(t + EntityTiming.MINUTE_NS, 0, 9);                      // idle frame at 60 s: the line still comes
            System.out.flush();
            String l = cap.toString();
            assert l.startsWith("[PZButter] entityTiming: 3 frames, zombies 200.0/300; ms p50/p95/max: classify 0.000/0.000/0.000, update 2.000/3.000/3.000") : l;
            assert EntityTiming.samples() == 0;
            EntityTiming.frameEnd(t + EntityTiming.MINUTE_NS + 1, 0, 10);
            assert cap.toString().equals(l);                                             // nothing more until the next minute
        } finally { System.setOut(out); EntityTiming.resetForTest(); }
    }

    /** Mine: one entity.out line per sampled frame, epoch ms first, three decimals. */
    static void entityTimingWritesEntityOut() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("pzb-entity").toFile();
        EntityTiming.resetForTest(); EntityTiming.guard.on = true;
        try {
            EntityTiming.log = new LogSink(new java.io.File(dir, "entity.out"), 1 << 20);
            EntityTiming.begin(EntityTiming.CLASSIFY, 0); EntityTiming.end(EntityTiming.CLASSIFY, 1_500_000);
            EntityTiming.begin(EntityTiming.POSTUPDATE, 0); EntityTiming.end(EntityTiming.POSTUPDATE, 2_250_000);
            EntityTiming.zombies(42);
            EntityTiming.frameEnd(1_000_000_000L, 1700000000123L, 77);
            EntityTiming.frameEnd(1_016_000_000L, 1700000000140L, 78);                   // idle: no line
            EntityTiming.log.close();
            String got = java.nio.file.Files.readString(new java.io.File(dir, "entity.out").toPath());
            assert got.equals("1700000000123 77 42 1.500 0.000 2.250 0.000 0.000\n") : got;
        } finally {
            EntityTiming.resetForTest();
            for (java.io.File f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    /** Mine: the shims time only on the game thread, with the key on; the scheduler exit leaves the zombie count to the cell (none headless). */
    static void entityTimingShimsCountPhases() throws Exception {
        Thread saved = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        EntityTiming.resetForTest(); EntityTiming.guard.on = true;
        try {
            ZombiePatches.onSchedEnter(EntityTiming.UPDATE);
            ZombiePatches.onSchedExit(EntityTiming.UPDATE);
            ZombiePatches.onSchedEnter(EntityTiming.POSTUPDATE);
            ZombiePatches.onSchedExit(EntityTiming.POSTUPDATE);
            assert EntityTiming.frameTotal(EntityTiming.UPDATE) >= 0 && EntityTiming.frameTotal(EntityTiming.POSTUPDATE) >= 0;
            ZombiePatches.onFrameEnd();
            assert EntityTiming.samples() == 1;
            // another thread: nothing is recorded
            Thread t = new Thread(() -> { ZombiePatches.onSchedEnter(EntityTiming.UPDATE); ZombiePatches.onSchedExit(EntityTiming.UPDATE); ZombiePatches.onFrameEnd(); });
            t.start(); t.join(5000);
            assert !t.isAlive() && EntityTiming.samples() == 1;
            // cull and sight timing through their own shims, with every other cull key off
            ZombieLod.resetForTest();
            ZombiePatches.onCullEnter(); assert !ZombieLod.inCull();
            ZombiePatches.onCullExit();
            ZombiePatches.onLosEnter(null); ZombiePatches.onLosExit();                     // a null player with playerLosFast off is not read
            ZombiePatches.onFrameEnd();
            assert EntityTiming.samples() == 2;
            // key off in the middle: the exit of a call whose entry was timed leaves no stray depth
            ZombiePatches.onSchedEnter(EntityTiming.UPDATE);
            EntityTiming.guard.on = false;
            ZombiePatches.onSchedExit(EntityTiming.UPDATE);
            EntityTiming.guard.on = true;
            ZombiePatches.onFrameEnd();                                                     // clears the open phase
            ZombiePatches.onSchedEnter(EntityTiming.UPDATE); ZombiePatches.onSchedExit(EntityTiming.UPDATE);
            ZombiePatches.onFrameEnd();
            assert EntityTiming.samples() == 4;
        } finally { FrameClock.mainThread = saved; EntityTiming.resetForTest(); ZombieLod.resetForTest(); }
    }

    static void timingHoldersTargetStock() throws Exception {
        java.util.Map<String, String> want = java.util.Map.of("SchedStart", "zombie.MovingObjectUpdateScheduler.startFrame",
            "SchedUpdate", "zombie.MovingObjectUpdateScheduler.update", "SchedPost", "zombie.MovingObjectUpdateScheduler.postupdate");
        for (java.util.Map.Entry<String, String> e : want.entrySet()) {
            Class<?> c = null;
            for (Class<?> x : ZombiePatches.class.getDeclaredClasses()) if (x.getSimpleName().equals(e.getKey())) c = x;
            assert c != null : e.getKey();
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            assert (p.className() + "." + p.methodName()).equals(e.getValue());
            boolean exitOk = false, enter = false;
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                me.zed_0xff.zombie_buddy.Patch.OnExit x = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
                if (x != null) exitOk = x.onThrowable() == Throwable.class && x.suppress() == Throwable.class;
                if (m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnEnter.class) != null) enter = true;
            }
            assert exitOk && enter : e.getKey();
        }
        for (String k : new String[] {"ZombiePatches.SchedStart", "ZombiePatches.SchedUpdate", "ZombiePatches.SchedPost"})
            assert java.util.Arrays.asList(ModCompat.KEYS.get(k)).contains("entityTiming") : k;
        assert java.util.Arrays.asList(ModCompat.KEYS.get("Patches.Frame")).contains("entityTiming");
    }

    /** Mine: the frame holder's exit ends with the entityTiming call (the class file calls it; the order is the source's). */
    static void frameHolderEndsEntityTiming() throws Exception {
        String src = java.nio.file.Files.readString(new java.io.File(System.getProperty("user.dir"), "src/pzbutter/Patches.java").toPath());
        int exit = src.indexOf("public static void exit()");
        assert exit > 0 && src.indexOf("ZombiePatches.onFrameEnd();", exit) > 0;
        String line = src.substring(exit, src.indexOf('\n', exit)).replace("/*@dev*/ ", "").replace(" /*@end*/", "");   // lean-build markers
        assert line.trim().endsWith("if (Census.guard.on) Census.frameEnd(System.nanoTime()); }") : line;
    }

    // ---- the once-a-minute zombies line ----

    static void zombieStatsLine() {
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest();
        assert ZombieStats.line(new long[] {1800, 90000, 12, 3, 60, 0, 1, 2, 4}).equals(
            "[PZButter] zombies: culls 1800, grants 90000, capped 12, deferred 3, sorts 60/misses 0, los swaps 1/rebuilds 2, facing kept 4");
        // the snapshot reads each counter from where it is kept
        ZombieLod.capGuard.on = true; ZombieLod.cap = 50;
        ZombieLod.enterCull();                                    // counts the cull and opens it
        for (int i = 0; i < 52; i++) ZombieLod.decide(false, true);
        ZombieLod.endCull();
        CullSort.sorts = 7; CullSort.misses = 8; ZombiePatches.losSwaps = 9; FacingFix.kept = 10;
        long[] s = ZombieStats.snapshot();
        assert s[0] == 1 && s[1] == 52 && s[2] == 2 && s[3] == 0 && s[4] == 7 && s[5] == 8 && s[6] == 9 && s[7] == SpottedStack.rebuilds && s[8] == 10 : java.util.Arrays.toString(s);
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest();
    }

    // the caller's clock: the first call starts the minute, nothing before 60 s, a quiet minute prints nothing, a busy one prints its deltas
    static void zombieStatsCadence() {
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest();
        java.util.List<String> got = new java.util.ArrayList<>();
        ZombieStats.out = got::add;
        long s = 5_000_000_000L, min = ZombieStats.MINUTE_NS;
        ZombieLod.capped = 100;                                   // before the first tick: part of the baseline
        ZombieStats.tick(s);
        ZombieLod.capped = 130; ZombieLod.deferred = 2; CullSort.sorts = 5;
        ZombieStats.tick(s + min - 1);
        assert got.isEmpty();
        ZombieStats.tick(s + min);
        assert got.size() == 1 && got.get(0).equals("[PZButter] zombies: culls 0, grants 0, capped 30, deferred 2, sorts 5/misses 0, los swaps 0/rebuilds 0, facing kept 0") : got;
        ZombieStats.tick(s + 2 * min - 1);                        // the next minute runs from the line, not from the first call
        assert got.size() == 1;
        ZombieStats.tick(s + 2 * min);                            // a quiet minute: nothing
        assert got.size() == 1;
        ZombieLod.capped = 131;
        ZombieStats.tick(s + 3 * min - 1);
        assert got.size() == 1;
        ZombieStats.tick(s + 3 * min);
        assert got.size() == 2 && got.get(1).contains("capped 1,") : got;
        FacingFix.kept = 3;
        ZombieStats.tick(s + 4 * min);
        assert got.size() == 3 && got.get(2).endsWith("facing kept 3") && got.get(2).contains("capped 0,") : got;
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest();
    }

    // 2026-11-30 D8: with an anim skip key on, no line meant either "hook never ran" or "no zombie qualified". The line prints each
    // minute while a key is on, with how many updates the hook was asked about; counts are per minute.
    static void zombieStatsAnimLine() {
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest();
        boolean d = AnimSkip.distGuard.on;
        java.util.List<String> got = new java.util.ArrayList<>();
        ZombieStats.out = got::add;
        long s = 5_000_000_000L, min = ZombieStats.MINUTE_NS;
        try {
            AnimSkip.distGuard.on = true;
            AnimSkip.skipped = 0; AnimSkip.rebuilt = 0; AnimSkip.asked = 0;
            ZombieStats.tick(s);
            ZombieStats.tick(s + min);
            assert got.size() == 1 && got.get(0).equals("[PZButter] anim skip: 0 of 0 zombie matrix updates skipped, 0 updates asked") : got;
            AnimSkip.skipped = 3; AnimSkip.rebuilt = 1; AnimSkip.asked = 9;
            ZombieStats.tick(s + 2 * min);
            assert got.size() == 2 && got.get(1).equals("[PZButter] anim skip: 3 of 4 zombie matrix updates skipped, 9 updates asked") : got;
            assert AnimSkip.skipped == 3 && AnimSkip.rebuilt == 1 && AnimSkip.asked == 9;   // cumulative: not mutated by stats
            AnimSkip.skipped = 5; AnimSkip.rebuilt = 4; AnimSkip.asked = 14;
            ZombieStats.tick(s + 3 * min);
            assert got.size() == 3 && got.get(2).equals("[PZButter] anim skip: 2 of 5 zombie matrix updates skipped, 5 updates asked") : got;
        } finally {
            AnimSkip.distGuard.on = d;
            ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest();
        }
    }

    // the frame-end shim: off does nothing; a key on switches the line on through init; only the game thread ticks
    static void zombieStatsFrameEnd() {
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); FacingFix.resetForTest(); EntityTiming.resetForTest();
        Settings.load(SelfTest.write("enabled=true\nplayerLosFast=false\nzombieCullSortFast=false\n"));
        java.util.List<String> got = new java.util.ArrayList<>();
        ZombieStats.out = got::add;
        ZombiePatches.onFrameEnd();
        ZombiePatches.losGuard.on = false; CullSort.guard.on = false; AnimSkip.distGuard.on = false; AnimSkip.offGuard.on = false;   // these default on now
        ZombieStats.init();
        assert !ZombieStats.guard.on;
        ZombieLod.capGuard.on = true;
        ZombieStats.init();
        assert ZombieStats.guard.on;
        Thread saved = FrameClock.mainThread;
        try {
            FrameClock.mainThread = null;
            ZombiePatches.onFrameEnd();                           // not the game thread: no baseline
            ZombieLod.capped = 5;
            FrameClock.mainThread = Thread.currentThread();
            ZombiePatches.onFrameEnd();                           // the baseline (real nanoTime; the minute does not elapse here)
            ZombiePatches.onFrameEnd();
            assert got.isEmpty();
        } finally { FrameClock.mainThread = saved; }
        ZombieStats.resetForTest(); ZombieLod.resetForTest(); EntityTiming.resetForTest();
    }

    static void zombieShimsOffTouchNothing() {
        FacingFix.resetForTest(); ZombieLod.resetForTest(); CullSort.resetForTest(); EntityTiming.resetForTest(); ZombieMisc.resetForTest(); ZombieStats.resetForTest();
        ZombiePatches.losGuard.on = false;
        assert !ZombiePatches.onForward(0f, 0f);
        ZombiePatches.onCullEnter(); ZombiePatches.onCullExit();
        assert !ZombiePatches.onCulledEnter(null, false); ZombiePatches.onCulledExit(null);
        assert ZombiePatches.onSimLevel(null, null, zombie.UpdateSchedulerSimulationLevel.FULL) == zombie.UpdateSchedulerSimulationLevel.FULL;
        ZombiePatches.onLosEnter(null); ZombiePatches.onLosExit();
        assert ZombiePatches.onCullCompare(null, null, null) == CullSort.NO_ANSWER;
        assert ZombiePatches.onStatsGet(null, null) == -1;
        ZombiePatches.onSchedEnter(0); ZombiePatches.onSchedExit(0); ZombiePatches.onFrameEnd();
        assert EntityTiming.samples() == 0 && EntityTiming.frameTotal(0) == 0;
        assert zombie.core.PerformanceSettings.numberZombiesBlended == 20;
        // enabled=false answers the same through the inits
        Settings.load(SelfTest.write("enabled=false\nzeroFacingFix=true\nplayerLosFast=true\nzombieCullSortFast=true\nstatsNoBox=true\n"
            + "entityTiming=true\nnumberZombiesBlended=9\nzombieLodFixed3d=99\nzombieModelAddBudgetUs=9\nzombieSimLodTiles=9\n"));
        ZombiePatches.init();
        assert !FacingFix.guard.on && !ZombiePatches.losGuard.on && !CullSort.guard.on && !ZombieMisc.statsGuard.on 
            && !EntityTiming.guard.on && !ZombieLod.blendGuard.on && !ZombieLod.capGuard.on && !ZombieLod.budgetGuard.on && !ZombieLod.simGuard.on
            && !ZombieStats.guard.on;
        Settings.load(SelfTest.write("enabled=true\nplayerLosFast=false\nzombieCullSortFast=false\nzombieAnimDistantSkip=false\nzombieBoneSkipOffscreen=false\n"));
        ZombiePatches.init();
        assert !ZombieStats.guard.on;
        assert !EntityTiming.guard.on && EntityTiming.log == null;
    }

    // ---- Task 6: zombieFovAwareness ----

    /** The cone gate on IsoZombie.spotted: seam-driven (a bare zombie has no look vector), stock answers stay when the guard is off. */
    static void zombieFovCone() throws Throwable {
        java.lang.reflect.Field x = up(zombie.characters.IsoZombie.class, "x"), y = up(zombie.characters.IsoZombie.class, "y");
        zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) ChunkTest.bare(zombie.characters.IsoZombie.class);
        zombie.characters.IsoZombie t = (zombie.characters.IsoZombie) ChunkTest.bare(zombie.characters.IsoZombie.class);
        x.setFloat(t, 1f);
        Settings.load(SelfTest.write("enabled=true\n"));
        assert !Settings.flag("zombieFovAwareness");
        boolean oldGuard = ZombiePatches.fovGuard.on;
        var oldSeam = ZombiePatches.DOT_SEAM;
        try {
            // the default leaves the sight test like stock: nothing rejects
            assert !ZombiePatches.onSpotted(z, t);
            // the template key switches it on
            Settings.load(SelfTest.write("enabled=true\nzombieFovAwareness=true\n"));
            assert Settings.flag("zombieFovAwareness");
            ZombiePatches.fovGuard.on = true;
            // standing on the zombie is seen whatever the dot says (stock premise)
            ZombiePatches.DOT_SEAM = (zz, tt) -> { throw new RuntimeException("same-pos must short-circuit"); };
            assert !ZombiePatches.onSpotted(z, t);
            // outside the 90° cone: rejected
            x.setFloat(t, 100f);
            ZombiePatches.DOT_SEAM = (zz, tt) -> 0.6;
            assert ZombiePatches.onSpotted(z, t);
            // inside the cone: seen
            ZombiePatches.DOT_SEAM = (zz, tt) -> 0.9;
            assert !ZombiePatches.onSpotted(z, t);
            // the edge: a dot exactly at the half-angle cosine stays seen (strict <)
            ZombiePatches.DOT_SEAM = (zz, tt) -> (double) ZombiePatches.CONE_MIN;
            assert !ZombiePatches.onSpotted(z, t);
            ZombiePatches.DOT_SEAM = (zz, tt) -> 0.707;
            assert ZombiePatches.onSpotted(z, t);
            // a null target is never rejected
            ZombiePatches.DOT_SEAM = (zz, tt) -> 0.0;
            assert !ZombiePatches.onSpotted(z, null);
            // a throwing dot is charged to the guard and the target stays seen
            y.setFloat(t, 2f);
            ZombiePatches.DOT_SEAM = (zz, tt) -> { throw new RuntimeException("seam"); };
            assert !ZombiePatches.onSpotted(z, t);
        } finally {
            ZombiePatches.fovGuard.on = oldGuard;
            ZombiePatches.DOT_SEAM = oldSeam;
            Settings.load(SelfTest.write("enabled=true\n"));
        }
    }

    /** A field on self or any superclass (IsoMovingObject owns x/y, not IsoZombie). */
    static java.lang.reflect.Field up(Class<?> c, String name) throws Exception {
        for (; c != null; c = c.getSuperclass()) {
            try { java.lang.reflect.Field f = c.getDeclaredField(name); f.setAccessible(true); return f; }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name);
    }

    /** Unwraps a Field-holder static field (a Field holding a Field) and points it at an accessible slot. */
    static java.lang.reflect.Field hh(Class<?> c, String name) throws Exception {
        java.lang.reflect.Field holder = c.getDeclaredField(name);
        holder.setAccessible(true);
        java.lang.reflect.Field f = (java.lang.reflect.Field) holder.get(null);
        f.setAccessible(true);
        return f;
    }

    // ---- Task 7: zombieVocalSet ----

    /** The manager keeps a working set: addCharacter only registers membership (no per-frame pool churn), the 500 ms tick prefills its objects from the set and stock runs the tick. */
    static void zombieVocalSet() throws Throwable {
        zombie.characters.ZombieVocalsManager m = new zombie.characters.ZombieVocalsManager();
        ZombiePatches.vocalsFields();
        zombie.characters.IsoZombie z1 = (zombie.characters.IsoZombie) ChunkTest.bare(zombie.characters.IsoZombie.class);
        zombie.characters.IsoZombie z2 = (zombie.characters.IsoZombie) ChunkTest.bare(zombie.characters.IsoZombie.class);
        java.lang.reflect.Field added = hh(ZombiePatches.class, "fAdded");
        java.lang.reflect.Field objects = hh(ZombiePatches.class, "fObjects");
        java.lang.reflect.Field updateMs = hh(ZombiePatches.class, "fUpdateMs");
        java.lang.reflect.Field owCharc = hh(ZombiePatches.class, "fOwCharacter");
        Settings.load(SelfTest.write("enabled=true\n"));
        assert Settings.flag("zombieVocalSet");
        boolean oldGuard = ZombiePatches.vocalsGuard.on;
        var oldSeam = ZombiePatches.VOCALS_QUALIFY;
        try {
            // guard off: the core declines and stock behaviour is reachable
            ZombiePatches.vocalsGuard.on = false;
            assert !ZombiePatches.vocalsAdd(m, z1);
            m.addCharacter(z1);
            assert ((java.util.Set<?>) added.get(m)).contains(z1);
            assert ((java.util.List<?>) objects.get(m)).size() == 1;
            ((java.util.Set<?>) added.get(m)).clear();
            ((java.util.List<?>) objects.get(m)).clear();

            // the template key switches it on
            Settings.load(SelfTest.write("enabled=true\nzombieVocalSet=true\n"));
            assert Settings.flag("zombieVocalSet");
            ZombiePatches.vocalsGuard.on = true;

            // membership only: the same zombie re-registers without touching the objects list
            assert ZombiePatches.vocalsAdd(m, z1);
            assert ZombiePatches.vocalsAdd(m, z1);
            assert ((java.util.Set<?>) added.get(m)).size() == 1;
            assert ((java.util.List<?>) objects.get(m)).isEmpty(); // no per-frame churn
            assert ZombiePatches.vocalsAdd(m, z2);
            assert ((java.util.Set<?>) added.get(m)).size() == 2;
            assert ((java.util.List<?>) objects.get(m)).isEmpty();

            // the 500 ms gate: recent tick = not due, stale tick = due
            updateMs.setLong(m, System.currentTimeMillis());
            assert !ZombiePatches.vocalsTick(m);
            updateMs.setLong(m, 0L);
            assert ZombiePatches.vocalsTick(m);

            // tick refills the stock objects list from the working set; the seam says who qualifies
            ZombiePatches.VOCALS_QUALIFY = (mm, zz) -> true;
            ((java.util.List<?>) objects.get(m)).clear();
            assert ZombiePatches.vocalsTick(m);
            assert ((java.util.List<?>) objects.get(m)).size() == 2;
            assert owCharc.get(((java.util.List<?>) objects.get(m)).get(0)) == z1
                || owCharc.get(((java.util.List<?>) objects.get(m)).get(1)) == z1;
            // seam decline: nothing refills
            ZombiePatches.VOCALS_QUALIFY = (mm, zz) -> false;
            ((java.util.List<?>) objects.get(m)).clear();
            assert ZombiePatches.vocalsTick(m);
            assert ((java.util.List<?>) objects.get(m)).isEmpty();
            // real checks on a bare zombie: dead/fake/reanimated are all false, the range ask is unavailable headless, so the member is skipped without throwing
            ZombiePatches.VOCALS_QUALIFY = null;
            ((java.util.List<?>) objects.get(m)).clear();
            assert ZombiePatches.vocalsTick(m);
            assert ((java.util.List<?>) objects.get(m)).isEmpty();
        } finally {
            ZombiePatches.vocalsGuard.on = oldGuard;
            ZombiePatches.VOCALS_QUALIFY = oldSeam;
            Settings.load(SelfTest.write("enabled=true\n"));
        }
    }
}
