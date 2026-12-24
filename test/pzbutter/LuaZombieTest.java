package pzbutter;

/** C9 luaZombieLod: the pure decisions (a real zombie needs the game's world). */
final class LuaZombieTest {
    private LuaZombieTest() {}

    static void run() throws Exception {
        tierFunction();
        phasesSpreadEvenly();
        slowBucketsNeverStarve();
        compensationScalesGameTime();
        budgetStretchesRates();
        exemptFullRate();
        allOffSingleTrigger();
        nestedCallKeepsPending();
        nestedEventKeepsGameTime();
        nestedZombieEventRunsAtTheOuterRate();
        readSkipSkipsUnchanged();
        readSkipRunsOnFingerprintChange();
        outsideReadDisables();
        effectfulCallNeverSkipped();
        sampledRerunMismatchDisables();
        readSkipNewClosureRelearns();
        luaZombieReadSkipOffIsStock();
        tableWritesRewrite();
    }

    static void nestedCallKeepsPending() {
        LuaZombie.reset();
        LuaZombie.callEnter();      // the handler
        LuaZombie.markPending();
        LuaZombie.callEnter();      // Java called back into Lua inside it
        LuaZombie.callExit();
        assert LuaZombie.pending() : "the nested call's exit is not the handler's";
        LuaZombie.callExit();
        assert !LuaZombie.pending();
    }

    /** C-483: a throttled handler that triggers another event keeps its longer step until its own end, sampled or not. */
    static void nestedEventKeepsGameTime() {
        zombie.GameTime gt = zombie.GameTime.instance;
        float was = gt.perObjectMultiplier;
        boolean on = LuaZombie.on;
        var zombieUpdate = new zombie.Lua.Event("OnZombieUpdate", 0);
        var other = new zombie.Lua.Event("OnSomethingElse", 1);
        try {
            for (boolean sampled : new boolean[] {false, true}) for (boolean goesOff : new boolean[] {false, true}) {
                String c = "sampled " + sampled + ", switched off inside " + goesOff + ": ";
                LuaZombie.reset();
                LuaZombie.on = true;
                gt.perObjectMultiplier = 2f;
                LuaZombie.eventEnter(zombieUpdate);
                LuaPatches.onCall(null, null);          // the handler
                if (sampled) LuaZombie.markPending();
                LuaZombie.stretchCall(gt, 5);
                LuaZombie.eventEnter(other);            // it triggers another event with two handlers
                for (int i = 0; i < 2; i++) {
                    LuaPatches.onCall(null, null);
                    LuaPatches.onCallExit();
                    assert gt.perObjectMultiplier == 10f : c + "the inner handler's end gave the time step back: " + gt.perObjectMultiplier;
                }
                LuaZombie.eventExit();
                LuaPatches.onCall(null, null);          // and calls Lua directly
                LuaPatches.onCallExit();
                assert gt.perObjectMultiplier == 10f : c + gt.perObjectMultiplier;
                assert LuaZombie.pending() == sampled : c + "the inner handler's end is not the handler's";
                if (goesOff) LuaZombie.on = false;
                LuaPatches.onCallExit();
                assert gt.perObjectMultiplier == 2f && !LuaZombie.scaling() && !LuaZombie.pending() : c + "its own end gives it back: " + gt.perObjectMultiplier;
                LuaPatches.onCallExit();                // a call nobody counted
                assert gt.perObjectMultiplier == 2f;
            }
        } finally { gt.perObjectMultiplier = was; LuaZombie.reset(); LuaZombie.on = on; }
    }

    /** A throttled handler that triggers OnZombieUpdate itself: the inner handlers run, on the outer one's step, which is given back whole. */
    static void nestedZombieEventRunsAtTheOuterRate() throws Exception {
        zombie.GameTime gt = zombie.GameTime.instance;
        float was = gt.perObjectMultiplier;
        boolean on = LuaZombie.on;
        var zombieUpdate = new zombie.Lua.Event("OnZombieUpdate", 0);
        Object z = ModScanTest.unsafe().allocateInstance(zombie.characters.IsoZombie.class);
        try {
            LuaZombie.reset();
            LuaZombie.on = true;
            LuaZombie.frameEnd(1L);   // this is the main thread
            gt.perObjectMultiplier = 1f;
            LuaZombie.eventEnter(zombieUpdate);
            LuaPatches.onCall(null, null);
            LuaZombie.stretchCall(gt, 5);
            for (int i = 0; i < 40; i++) {
                LuaZombie.eventEnter(zombieUpdate);
                assert !LuaPatches.onCall(new Object(), new Object[] {z}) : "the inner handler runs, call " + i;
                assert gt.perObjectMultiplier == 5f : "and is not stretched again: " + gt.perObjectMultiplier;
                LuaPatches.onCallExit();
                LuaZombie.eventExit();
            }
            LuaPatches.onCallExit();
            assert gt.perObjectMultiplier == 1f : "given back whole: " + gt.perObjectMultiplier;
            assert LuaZombie.on : "nothing failed on the way";
        } finally { gt.perObjectMultiplier = was; LuaZombie.reset(); LuaZombie.on = on; }
    }

    static void tierFunction() {
        assert LuaZombie.tier(5f, false, 12) == 0 && LuaZombie.tier(12f, true, 12) == 0 : "near wins over the screen";
        assert LuaZombie.tier(30f, true, 12) == 1 && LuaZombie.tier(30f, false, 12) == 2;
    }

    static void phasesSpreadEvenly() {
        int[] p = LuaZombie.periods(1, 60);
        assert p[0] == 1 && p[1] == 6 && p[2] == 15 : java.util.Arrays.toString(p);
        for (int tier = 1; tier <= 2; tier++) {
            int[] perFrame = new int[p[tier]];
            for (int z = 0; z < 600; z++) {
                int phase = ((z * 31 + 7) & 0x7fffffff) % p[tier];
                for (int f = 0; f < p[tier]; f++) if (LuaZombie.due(tier, phase, f, p, 1)) perFrame[f]++;
            }
            for (int c : perFrame) assert c == 600 / p[tier] : "tier " + tier + " " + java.util.Arrays.toString(perFrame);
        }
        assert LuaZombie.due(0, 5, 3, p, 1) : "tier 0 runs every frame";
    }

    /** A zombie its bucket updates on one frame in m runs its handler once in q of its own updates, for every phase: none starves. */
    static void slowBucketsNeverStarve() {
        int[] p = LuaZombie.periods(1, 60);   // 1, 6, 15 frames
        for (int m = 1; m <= 4; m++) for (int offset = 0; offset < m; offset++) for (int tier = 1; tier <= 2; tier++) {
            int q = LuaZombie.updatePeriod(p[tier], m);
            for (int phase = 0; phase < q; phase++) {
                int runs = 0, updates = 0;
                for (long f = offset; f < 600; f += m) { updates++; if (LuaZombie.due(tier, phase, f, p, m)) runs++; }
                assert runs >= updates / q - 1 && runs > 0 : "m=" + m + " tier=" + tier + " phase=" + phase + " ran " + runs + " of " + updates;
            }
        }
        assert LuaZombie.updatePeriod(6, 2) == 3 && LuaZombie.updatePeriod(15, 4) == 4 && LuaZombie.updatePeriod(1, 3) == 1;
        assert LuaZombie.updateEvery(0f) == 1 && LuaZombie.updateEvery(3f) == 3;
    }

    /** A handler that runs once in q updates sees q updates of game time, so a mod's timer += getMultiplier() keeps its rate. */
    static void compensationScalesGameTime() {
        assert LuaZombie.scaled(2f, 3) == 6f && LuaZombie.scaled(1f, 1) == 1f;
        float stock = 0, throttled = 0;
        int q = 5;
        for (int u = 0; u < 100; u++) { stock += 2f; if (u % q == 0) throttled += LuaZombie.scaled(2f, q); }
        assert stock == throttled : stock + " vs " + throttled;
    }

    static void budgetStretchesRates() {
        assert LuaZombie.scale(1, 1_000_000, 2_000_000, 10) == 1.0 : "under budget: no stretch";
        assert LuaZombie.scale(1, 8_000_000, 2_000_000, 10) == 4.0;
        assert LuaZombie.scale(1, 80_000_000, 2_000_000, 10) == 10.0 : "bounded";
        int[] p = LuaZombie.periods(4, 60);
        assert p[0] == 1 && p[1] == 24 && p[2] == 60 : "tier 2 is held at the 1 s max gap: " + java.util.Arrays.toString(p);
        assert LuaZombie.periods(1, 120)[1] == 12 : "periods follow the frame rate";
    }

    static void exemptFullRate() {
        var saved = LuaBudget.pathOf;
        try {
            LuaZombie.init();
            LuaBudget.pathOf = f -> "C:\\mods\\FullBookcases\\media\\lua\\x.lua|x.lua";
            assert LuaZombie.isExempt(new Object()) : "known mod folder";
            LuaBudget.pathOf = f -> "/mods/HopOverIt_ZombieTopple/media/lua/a.lua|a.lua";
            assert LuaZombie.isExempt(new Object());
            LuaBudget.pathOf = f -> "/mods/Other/media/lua/a.lua|a.lua";
            assert !LuaZombie.isExempt(new Object());
        } finally { LuaBudget.pathOf = saved; }
    }

    static void allOffSingleTrigger() {
        LuaZombie.on = false;
        assert !LuaZombie.skip(new Object(), new Object[] {"z"}) : "off: never skips";
    }

    // ---- luaZombieReadSkip ----

    /** One watched handler run on z: reads (method names called on z), then whether it wrote a table. */
    private static void run(LuaZombie.H h, Object z, long fp, String[] reads, boolean writes) {
        LuaZombie.callEnter();
        LuaZombie.runBegin(h, z, fp, 1L);
        for (String r : reads) LuaZombie.javaCall(z, r);
        if (writes) LuaZombie.wrote();
        LuaZombie.callExit();
    }

    private static LuaZombie.H learned(Object z) {
        LuaZombie.reset();
        LuaZombie.H h = new LuaZombie.H();
        for (int i = 0; i < LuaZombie.LEARN_RUNS; i++) run(h, z, 5L, new String[] {"getX", "getHealth", "getModData"}, false);
        return h;
    }

    static void readSkipSkipsUnchanged() {
        Object z = new Object();
        LuaZombie.H h = learned(z);
        assert h.readOnly && !h.disabled && LuaZombie.readQualified == 1 : "32 runs of allow-listed reads qualify";
        assert LuaZombie.readSkip(h, z, 5L) : "same fingerprint, last run had no effect: skipped";
        assert LuaZombie.readSkips == 1;
        assert !LuaZombie.readSkip(h, new Object(), 5L) : "a zombie never seen runs";
    }

    static void readSkipRunsOnFingerprintChange() {
        Object z = new Object();
        LuaZombie.H h = learned(z);
        assert !LuaZombie.readSkip(h, z, 6L) : "the target (or anything in the fingerprint) changed: runs";
        run(h, z, 6L, new String[] {"getX"}, false);
        assert LuaZombie.readSkip(h, z, 6L) : "and skips again once that run left nothing";
    }

    static void outsideReadDisables() {
        Object z = new Object();
        LuaZombie.reset();
        LuaZombie.H h = new LuaZombie.H();
        run(h, z, 5L, new String[] {"getX", "setHealth"}, false);
        assert h.disabled : "a call off the list during learning: never qualifies";
        for (int i = 0; i < LuaZombie.LEARN_RUNS * 2; i++) run(h, z, 5L, new String[] {"getX"}, false);
        assert !h.readOnly && !LuaZombie.readSkip(h, z, 5L);
        LuaZombie.H g = new LuaZombie.H();
        LuaZombie.callEnter();
        LuaZombie.runBegin(g, z, 5L, 1L);
        LuaZombie.javaCall(new Object(), "getX");   // a read, but of another object
        LuaZombie.callExit();
        assert g.disabled : "the allow-list holds for the handler's own zombie only";
    }

    static void effectfulCallNeverSkipped() {
        Object z = new Object();
        LuaZombie.H h = learned(z);
        run(h, z, 5L, new String[] {"getX"}, true);   // moved tableWrites
        assert !LuaZombie.readSkip(h, z, 5L) : "a run that wrote a table is followed by a run";
        run(h, z, 5L, new String[] {"getX", "setX"}, false);   // off-list call after qualifying
        assert !LuaZombie.readSkip(h, z, 5L) : "an off-list call counts as an effect";
        run(h, z, 5L, new String[] {"getX"}, false);
        assert LuaZombie.readSkip(h, z, 5L);
    }

    static void sampledRerunMismatchDisables() {
        Object z = new Object();
        LuaZombie.H h = learned(z);
        for (int i = 1; i < LuaZombie.CHECK_EVERY; i++) assert LuaZombie.readSkip(h, z, 5L) : "skip " + i;
        assert !LuaZombie.readSkip(h, z, 5L) : "the 64th call runs as a check";
        LuaZombie.callEnter();
        LuaZombie.runBegin(h, z, 5L, 1L);
        LuaZombie.wrote();   // the check run had an effect
        LuaZombie.callExit();
        assert h.disabled && !h.readOnly && LuaZombie.readDisabled == 1 : "the handler stops qualifying";
        assert !LuaZombie.readSkip(h, z, 5L);
    }

    static void readSkipNewClosureRelearns() {
        Object z = new Object();
        LuaZombie.H old = learned(z);
        LuaZombie.H fresh = new LuaZombie.H();   // a new closure (a new function object) has its own handler record
        assert old.readOnly && !fresh.readOnly && !LuaZombie.readSkip(fresh, z, 5L) : "a new closure starts unlearned";
    }

    static void luaZombieReadSkipOffIsStock() {
        LuaZombie.reset();
        boolean on = LuaZombie.on, rs = LuaZombie.rsOn;
        LuaZombie.on = false;
        LuaZombie.rsOn = false;
        try {
            assert !LuaZombie.skip(new Object(), new Object[] {new Object()}) && !LuaZombie.watching();
            LuaZombie.javaCall(new Object(), "setHealth");   // nothing watched: nothing happens
        } finally { LuaZombie.on = on; LuaZombie.rsOn = rs; }
    }

    static void tableWritesRewrite() throws Exception {
        byte[] stock;
        try (java.io.InputStream in = ClassLoader.getSystemResourceAsStream("se/krka/kahlua/j2se/KahluaTableImpl.class")) {
            if (in == null) { System.out.println("[test] LuaZombie: KahluaTableImpl not on the class path, skipped"); return; }
            stock = in.readAllBytes();
        }
        ClassLoader cl = LuaZombieTest.class.getClassLoader();
        byte[] out = LuaRewrites.tableWrites(stock, cl);
        assert out != null && ZombieMemoTest.verified(out) : "the rewrite applies and verifies";
        assert LuaRewrites.tableWrites(out, cl) == null : "a class already rewritten is left alone";
        Class<?> c = new UiWritesTest.Loader(out).loadClass("se.krka.kahlua.j2se.KahluaTableImpl");
        Object t = c.getConstructor(java.util.Map.class).newInstance(new java.util.HashMap<>());
        long w = LuaZombie.tableWrites;
        c.getMethod("rawset", Object.class, Object.class).invoke(t, "a", 1.0);
        assert LuaZombie.tableWrites == w + 1 : "rawset counts";
        c.getMethod("wipe").invoke(t);
        assert LuaZombie.tableWrites == w + 2 : "wipe counts";
    }
}
