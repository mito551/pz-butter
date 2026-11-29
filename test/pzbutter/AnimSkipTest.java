package pzbutter;

/** AnimSkip checks. */
final class AnimSkipTest {
    private AnimSkipTest() {}

    static void run() throws Exception {
        cadenceStaggered();
        cadenceSpreadsDistinctObjects();
        cadenceEveryOneNeverSkips();
        distantThreshold();
        busyInputs();
        newModelNeverSkips();
        cadenceFollowsOwnUpdates();
        skipSetCoversMatrixCallsOnly();
        multiTrackKeepsDeferredMovement();
        flagClearedOnThrow();
        offIsStock();
        exitClearsOnlyItsOwnPlayer();
        enterTakesDecisionFromDefer();
        statsLineWithOnlyAnimKeys();
        offscreenOnlyWhenNotOnScreen();
        offscreenAndDistantCompose();
    }

    static void cadenceStaggered() {
        int every = 4;
        // each id has exactly 4 non-skip frames out of 16
        for (int id = 0; id < 8; id++) {
            int rebuilds = 0;
            for (long f = 0; f < 16; f++) if (!AnimSkip.cadenceSkip(id, f, every)) rebuilds++;
            assert rebuilds == 4 : id + " " + rebuilds;
        }
        // ids 0..3 never share a rebuild frame
        for (long f = 0; f < 16; f++) {
            int sharing = 0;
            for (int id = 0; id < 4; id++) if (!AnimSkip.cadenceSkip(id, f, every)) sharing++;
            assert sharing <= 1 : "frame " + f + " rebuilds " + sharing;
        }
    }

    static void cadenceSpreadsDistinctObjects() {
        Object[] objs = new Object[64];   // 8 shared one frame by chance (1 in 16384, seen 2026-11-30)
        for (int i = 0; i < objs.length; i++) objs[i] = new Object();
        for (long f = 0; f < 16; f++) {
            int rebuilds = 0;
            for (int i = 0; i < objs.length; i++) {
                int id = System.identityHashCode(objs[i]) & 0x7fffffff;
                if (!AnimSkip.cadenceSkip(id, f, 4)) rebuilds++;
            }
            assert rebuilds < objs.length : "all rebuild frame " + f;
        }
    }

    static void cadenceEveryOneNeverSkips() {
        for (int id = 0; id < 5; id++)
            for (long f = 0; f < 10; f++)
                assert !AnimSkip.cadenceSkip(id, f, 1);
    }

    static void distantThreshold() {
        assert !AnimSkip.distant(30, 40, 50) : "exactly 50";
        assert AnimSkip.distant(30, 41, 50) : "over 50";
    }

    // the busy rule: each input alone forces a rebuild; attached items are a count (the game always gives a zombie
    // an AttachedItems list, so a null check made every zombie busy and the feature did nothing)
    static void busyInputs() {
        int far = Integer.MAX_VALUE;
        assert !AnimSkip.busy(false, 0, 0, false, false, far, 4);
        assert AnimSkip.busy(true, 0, 0, false, false, far, 4);
        assert AnimSkip.busy(false, 1, 0, false, false, far, 4);
        assert AnimSkip.busy(false, 0, 1, false, false, far, 4);
        assert AnimSkip.busy(false, 0, 0, true, false, far, 4);
        assert AnimSkip.busy(false, 0, 0, false, true, far, 4);
    }

    // a model that came back (zombie re-entering view) rebuilds until it has run for more than one cadence
    static void newModelNeverSkips() {
        assert AnimSkip.busy(false, 0, 0, false, false, 0, 8);
        assert AnimSkip.busy(false, 0, 0, false, false, 8, 8);
        assert !AnimSkip.busy(false, 0, 0, false, false, 9, 8);
    }

    // a zombie on a reduced tier updates only on frames f = bucket (mod m) with perObjectMultiplier m;
    // it must rebuild exactly once per `every` of its own updates, never freeze, never rebuild every time
    static void cadenceFollowsOwnUpdates() {
        for (int m : new int[] {1, 2, 4, 8, 16})
            for (int every : new int[] {2, 4, 8})
                for (int bucket = 0; bucket < m; bucket++)
                    for (int id = 0; id < 9; id++) {
                        int rebuilds = 0, calls = 0;
                        for (long f = 1000; calls < every * 6; f++) {
                            if (f % m != bucket) continue;
                            calls++;
                            if (!AnimSkip.cadenceSkip(id, AnimSkip.ownTick(f, m), every)) rebuilds++;
                        }
                        assert rebuilds == 6 : "m " + m + " every " + every + " bucket " + bucket + " id " + id + " rebuilds " + rebuilds;
                    }
        assert AnimSkip.ownTick(17, 0f) == 17 && AnimSkip.ownTick(17, 0.5f) == 17 : "multiplier below 1 counts as 1";
    }

    static void skipSetCoversMatrixCallsOnly() throws Exception {
        java.util.Set<String> got = new java.util.HashSet<>();
        for (Class<?> c : ZombiePatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null) continue;
            if (!p.className().equals("zombie.core.skinnedmodel.animation.AnimationPlayer")) continue;
            if (p.methodName().equals("updateAnimation_StandardAnimation")) continue;
            got.add(p.methodName());
        }
        java.util.Set<String> want = java.util.Set.of(
            "updateMultiTrackBoneTransforms", "updateTwistBone",
            "applyBoneReParenting", "updateModelTransforms", "UpdateSkinTransforms");
        assert got.equals(want) : got;
        assert !got.contains("DoAngles") && !got.contains("calculateDeferredMovement");
    }

    static void flagClearedOnThrow() throws Exception {
        Class<?> c = null;
        for (Class<?> x : ZombiePatches.class.getDeclaredClasses())
            if (x.getSimpleName().equals("AnimStandard")) c = x;
        assert c != null;
        boolean ok = false;
        for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
            me.zed_0xff.zombie_buddy.Patch.OnExit x = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
            if (x != null) ok = x.onThrowable() == Throwable.class;
        }
        assert ok;
    }

    // skipping the multi-track fill must still refresh the live track entries deferred movement reads
    static void multiTrackKeepsDeferredMovement() throws Exception {
        byte[] b;
        try (java.io.InputStream in = ZombiePatches.class.getResourceAsStream("ZombiePatches.class")) { b = in.readAllBytes(); }
        String pool = new String(b, java.nio.charset.StandardCharsets.ISO_8859_1);
        assert pool.contains("updateMultiTrackBoneTransforms_DeferredMovementOnly");
        AnimSkip.skipFor = null;
        assert !ZombiePatches.onMultiTrackBones(new Object()) : "not the skipped player: full fill";
    }

    // both keys off: the enter decides nothing and writes nothing
    static void offIsStock() {
        boolean d = AnimSkip.distGuard.on, o = AnimSkip.offGuard.on;
        try {
            AnimSkip.distGuard.on = false; AnimSkip.offGuard.on = false;
            AnimSkip.skipFor = null;
            ZombiePatches.onAnimEnter(new Object(), 3);
            assert AnimSkip.skipFor == null;
        } finally { AnimSkip.distGuard.on = d; AnimSkip.offGuard.on = o; }
    }

    // animBonesParallel decided this update in AnimBatch.defer: the enter takes that decision once and makes none of its own
    static void enterTakesDecisionFromDefer() {
        boolean d = AnimSkip.distGuard.on;
        Thread m = FrameClock.mainThread;
        long skipped = AnimSkip.skipped, rebuilt = AnimSkip.rebuilt;
        try {
            AnimSkip.distGuard.on = true;
            FrameClock.mainThread = Thread.currentThread();
            Object a = new Object();   // not an AnimationPlayer: a fresh decision would fail, so a pass proves none was made
            AnimSkip.decidedFor = a; AnimSkip.decidedSkip = true;
            ZombiePatches.onAnimEnter(a, 3);
            assert AnimSkip.skipFor == a && AnimSkip.decidedFor == null;
            AnimSkip.decidedFor = a; AnimSkip.decidedSkip = false;
            ZombiePatches.onAnimEnter(a, 3);
            assert AnimSkip.skipFor == null && AnimSkip.decidedFor == null;
            assert AnimSkip.skipped == skipped && AnimSkip.rebuilt == rebuilt : "counted once, in defer";
        } finally { AnimSkip.distGuard.on = d; FrameClock.mainThread = m; AnimSkip.skipFor = null; AnimSkip.decidedFor = null; }
    }

    // the exit ends only its own player's decision; inner holders answer only for that player
    static void exitClearsOnlyItsOwnPlayer() throws Exception {
        Object a = new Object(), other = new Object();
        AnimSkip.skipFor = a;
        ZombiePatches.onAnimExit(other);
        assert AnimSkip.skipFor == a;
        assert ZombiePatches.AnimTwist.enter(a) && !ZombiePatches.AnimTwist.enter(other);
        ZombiePatches.onAnimExit(a);
        assert AnimSkip.skipFor == null;
        assert !ZombiePatches.AnimTwist.enter(a);
    }

    // AnimSkip's guards must be armed before ZombieStats reads them, or its minute line never prints with only these keys
    static void statsLineWithOnlyAnimKeys() {
        boolean d = AnimSkip.distGuard.on, o = AnimSkip.offGuard.on;
        try {
            Settings.load(SelfTest.write("enabled=true\ndefaultsRev=2\nplayerLosFast=false\nzombieCullSortFast=false\nzombieAnimDistantSkip=true\nzombieBoneSkipOffscreen=false\n"));
            ZombiePatches.init();
            assert ZombieStats.guard.on : "anim keys alone switch the minute line on";
        } finally {
            Settings.load(SelfTest.write("enabled=true\n"));
            ZombieStats.resetForTest();
            AnimSkip.distGuard.on = d; AnimSkip.offGuard.on = o;
        }
    }

    static void offscreenOnlyWhenNotOnScreen() {
        // off-screen contributes only with one local player
        assert AnimSkip.every(false, true, false, false, 1, 4, 8) == 8;
        assert AnimSkip.every(false, true, false, false, 2, 4, 8) == 0;
        assert AnimSkip.every(false, true, false, true, 1, 4, 8) == 0;
    }

    static void offscreenAndDistantCompose() {
        // on screen -> only the distant cadence
        assert AnimSkip.every(true, false, true, true, 1, 4, 8) == 4;
        // both -> the larger
        assert AnimSkip.every(true, true, true, false, 1, 4, 8) == 8;
        // both guards off -> 0
        assert AnimSkip.every(false, false, false, false, 1, 4, 8) == 0;
    }
}
