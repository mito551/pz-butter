package pzbutter;

import java.io.InputStream;

/** Plan 34 Z-SPAWN: queue order, near-player immediacy, max-age forcing, load window, MP inert, and the rewrite on the real class. */
final class ZombieSpawnTest {
    private ZombieSpawnTest() {}

    static void run() throws Exception {
        queueing();
        shellPool();
        budget();
        burst();
        lod();
        lodPriced();
        sight();
        sightPaced();
        if (!SelfTest.lean) compositeRepeats();
        bodyModel();
        skinPalette();
        rewrite();
    }

    static void queueing() {
        var was = new Object[] { ZombieSpawn.clock, ZombieSpawn.single, ZombieSpawn.nearPlayer, ZombieSpawn.creator };
        boolean on = ZombieSpawn.guard.on;
        long[] now = { 10_000_000_000L };
        java.util.ArrayList<Float> made = new java.util.ArrayList<>();
        try {
            ZombieSpawn.guard.on = true;
            ZombieSpawn.queue.clear();
            ZombieSpawn.firstNs = 0;
            ZombieSpawn.loadNs = 3_000_000_000L;
            ZombieSpawn.maxAgeNs = 3_000_000_000L;
            ZombieSpawn.budgetUs = 600; ZombieSpawn.maxUs = 1500; ZombieSpawn.drainFrames = 240;
            ZombieSpawn.avgCostNs = 200_000;
            ZombieSpawn.clock = () -> now[0];
            ZombieSpawn.single = () -> true;
            ZombieSpawn.nearPlayer = (x, y) -> x < 10;
            ZombieSpawn.creator = it -> { made.add(it.x()); now[0] += 200_000; };   // each creation costs 0.2 ms
            ZombieSpawn.standing(null, 100f, 0, 0, null, 0, null, 0);
            assert made.equals(java.util.List.of(100f)) : "inside the load window: created at once";
            now[0] += 4_000_000_000L;
            ZombieSpawn.standing(null, 5f, 0, 0, null, 0, null, 0);
            assert made.size() == 2 && made.get(1) == 5f : "near a player: at once";
            for (int i = 0; i < 10; i++) ZombieSpawn.standing(null, 100f + i, 0, 0, null, 0, null, 0);
            assert made.size() == 2 && ZombieSpawn.queue.size() == 10 : "far zombies wait";
            ZombieSpawn.drain(null);
            // budget 600 us at 0.2 ms each: three, oldest first
            assert made.size() == 5 && made.get(2) == 100f && made.get(3) == 101f && made.get(4) == 102f : "oldest first under the budget: " + made;
            now[0] += 3_100_000_000L;
            ZombieSpawn.drain(null);
            assert ZombieSpawn.queue.isEmpty() : "aged ones are created whatever the budget";
            ZombieSpawn.single = () -> false;
            ZombieSpawn.standing(null, 200f, 0, 0, null, 0, null, 0);
            assert ZombieSpawn.queue.isEmpty() : "multiplayer: inert";
        } finally {
            ZombieSpawn.clock = (java.util.function.LongSupplier) was[0]; ZombieSpawn.single = (java.util.function.BooleanSupplier) was[1];
            @SuppressWarnings("unchecked") var np = (java.util.function.BiPredicate<Float, Float>) was[2];
            ZombieSpawn.nearPlayer = np;
            @SuppressWarnings("unchecked") var cr = (java.util.function.Consumer<ZombieSpawn.Item>) was[3];
            ZombieSpawn.creator = cr;
            ZombieSpawn.guard.on = on;
            ZombieSpawn.queue.clear();
            ZombieSpawn.firstNs = 0;
        }
    }

    /** zombieSpawnShells: spare time fills the game's own reuse queue up to the target, never in the load window, in multiplayer or when off. */
    static void shellPool() {
        var was = new Object[] { ZombieSpawn.clock, ZombieSpawn.single, ZombieSpawn.pooled, ZombieSpawn.shellMaker };
        boolean on = ZombieSpawn.guard.on;
        int wasShells = ZombieSpawn.shells;
        long wasFirst = ZombieSpawn.firstNs, wasLoad = ZombieSpawn.loadNs;
        long[] now = { 10_000_000_000L };
        int[] queue = { 0 };
        boolean[] sp = { true };
        try {
            ZombieSpawn.guard.on = true;
            ZombieSpawn.clock = () -> now[0];
            ZombieSpawn.single = () -> sp[0];
            ZombieSpawn.pooled = () -> queue[0];
            ZombieSpawn.shellMaker = () -> queue[0]++;
            ZombieSpawn.shells = 3;
            ZombieSpawn.loadNs = 3_000_000_000L;
            ZombieSpawn.firstNs = 0;
            var p = ZombieSpawn.SHELLS;
            assert !p.pending() : "no population update yet";
            ZombieSpawn.firstNs = now[0] - 1_000_000_000L;
            assert !p.pending() : "load window";
            ZombieSpawn.firstNs = now[0] - 4_000_000_000L;
            int made = 0;
            while (p.pending() && made < 10) { p.runOne(); made++; }
            assert made == 3 && queue[0] == 3 : "up to the target: " + made;
            queue[0] = 1;
            assert p.pending() : "refills after the game takes some";
            assert p.maxWaitFrames() == Integer.MAX_VALUE : "never forced into a full frame";
            sp[0] = false;
            assert !p.pending() : "multiplayer";
            sp[0] = true;
            ZombieSpawn.guard.on = false;
            assert !p.pending() : "off";
            ZombieSpawn.guard.on = true;
            ZombieSpawn.shells = 0;
            assert !p.pending() : "no pool asked for";
        } finally {
            ZombieSpawn.clock = (java.util.function.LongSupplier) was[0];
            ZombieSpawn.single = (java.util.function.BooleanSupplier) was[1];
            ZombieSpawn.pooled = (java.util.function.IntSupplier) was[2];
            ZombieSpawn.shellMaker = (Runnable) was[3];
            ZombieSpawn.guard.on = on;
            ZombieSpawn.shells = wasShells;
            ZombieSpawn.firstNs = wasFirst;
            ZombieSpawn.loadNs = wasLoad;
        }
    }

    static void budget() {
        assert ZombieSpawn.budgetNs(0, 200_000, 240, 600_000, 1_500_000) == 600_000 : "base";
        assert ZombieSpawn.budgetNs(2400, 200_000, 240, 600_000, 1_500_000) == 1_500_000 : "capped by the maximum";
        assert ZombieSpawn.budgetNs(720, 200_000, 240, 600_000, 5_000_000) == 600_000 : "3 per step fit the base";
        assert ZombieSpawn.budgetNs(1920, 200_000, 240, 600_000, 5_000_000) == 1_600_000 : "8 per step need more";
    }

    static void burst() {
        long cap = 8_333_333;
        assert !ZombieSpawn.heavy(cap, cap) && !ZombieSpawn.heavy(cap + 900_000, cap) && ZombieSpawn.heavy(cap + 1_100_000, cap) : "heavy over 1 ms late";
        assert !ZombieSpawn.heavy(50_000_000, 0) : "no cap: never heavy";
        boolean on = ZombieSpawn.burstOn;
        try {
            ZombieSpawn.burstOn = true;
            ZombieSpawn.lastStepNs = 0; ZombieSpawn.heavyRun = 0; ZombieSpawn.heavyNow = false;
            long t = 1_000_000_000L;
            ZombieSpawn.step(t, cap);
            assert ZombieSpawn.modelAddsAllowed() : "first step is light";
            int allowed = 0;
            for (int i = 0; i < 8; i++) { t += cap + 5_000_000; ZombieSpawn.step(t, cap); if (ZombieSpawn.modelAddsAllowed()) allowed++; }
            assert allowed == 2 : "every 4th heavy step promotes: " + allowed;
            t += cap; ZombieSpawn.step(t, cap);
            assert !ZombieSpawn.heavyNow && ZombieSpawn.modelAddsAllowed() && ZombieSpawn.heavyRun == 0 : "a light step ends the run";
        } finally { ZombieSpawn.burstOn = on; ZombieSpawn.heavyNow = false; ZombieSpawn.heavyRun = 0; ZombieSpawn.lastStepNs = 0; }
    }

    static void lod() {
        var g = new ZombieLod.Gov();
        long t = 10_000_000_000L;
        for (int i = 0; i < 30; i++) g.add(4.0);
        g.decide(t, 8.0);
        assert g.level == 1 : "under budget: stays at stock detail";
        for (int i = 0; i < 30; i++) g.add(12.0);
        g.decide(t += 500_000_000L, 8.0);
        assert g.level < 1 : "median over the budget lowers the level: " + g.level;
        double low = g.level;
        for (int i = 0; i < 30; i++) g.add(3.0);
        g.decide(t += 500_000_000L, 8.0);
        assert g.level == low : "held for 3 s";
        for (int i = 0; i < 30; i++) g.add(3.0);
        g.decide(t += 3_000_000_000L, 8.0);
        assert g.level > low : "then it climbs one small step";
        assert g.models(100) <= 510 && g.models(100) >= 100 && g.blended(4) <= 20 && g.blended(4) >= 4 : "ranges";
        var lo = new ZombieLod.Gov();
        lo.level = 0;
        assert lo.models(100) == 100 && lo.blended(4) == 4 : "level 0 is the minimum";
    }

    /** One decision window of a machine where every modelled zombie really costs trueMs on top of otherMs; the price seen is seenMs. */
    private static int priced(ZombieLod.Pricer p, int cap, double otherMs, double trueMs, double seenMs, int demand) {
        int n = Math.min(cap, demand);
        for (int f = 0; f < 60; f++) {
            p.frame(otherMs + trueMs * n);
            for (int i = 0; i < n; i++) p.cost((long) (seenMs * 1e6), true);
        }
        int next = p.decide(16.7, cap, 50);
        return next < 0 ? cap : next;
    }

    static void lodPriced() {
        var p = new ZombieLod.Pricer();
        assert p.decide(16.7, 510, 50) == -1 : "nothing measured: no price";
        // 10 ms of other work, 0.05 ms a model, budget 16.7 x 0.9 = 15.03 ms: room for 100 models
        int cap = 510;
        for (int s = 0; s < 12; s++) cap = priced(p, cap, 10, 0.05, 0.05, 400);
        assert Math.abs(cap - 100) <= 3 : "converges on what the frame can pay: " + cap;
        // the render thread makes each model cost 2.5 times the price seen: still settles, at the true room (40, held at the minimum 50)
        cap = 510;
        int prev = 0;
        for (int s = 0; s < 30; s++) { prev = cap; cap = priced(p, cap, 10, 0.125, 0.05, 400); }
        assert Math.abs(cap - prev) <= 2 && cap <= 55 : "no oscillation with an under-seen price: " + prev + " then " + cap;
        for (int s = 0; s < 12; s++) cap = priced(p, cap, 2, 0.01, 0.01, 400);
        assert cap == 510 : "plenty of room: the game's own limit: " + cap;

        // Z-LOD Beat (C-109): keep() and the zombieLodBand key
        assert ZombieLod.keep(true, 99, 100, 8) && !ZombieLod.keep(true, 100, 100, 8) : "never more models than the cap";
        assert ZombieLod.keep(false, 91, 100, 8) && !ZombieLod.keep(false, 92, 100, 8) && ZombieLod.keep(false, 99, 100, 0) : "an unmodelled zombie gets a model below the band only";
        assert ZombieLod.bandFor(0, false, 100) == 0 : "no key, not priced: stock";
        ZombieLod.resetForTest();   // F-025: ten ended culls of 60 grants, 8 of them capped and 2 deferred, then the cull that logs
        ZombieLod.culls = 11; ZombieLod.grantsTotal = 600; ZombieLod.capped = 80; ZombieLod.deferred = 20;
        assert ZombieLod.block(true).equals("zombieLod: priced on for 10 frames, 50 zombie models a frame, cap 0") : ZombieLod.block(true);
        ZombieLod.resetForTest();
        assert ZombieLod.bandFor(0, true, 100) == 10 && ZombieLod.bandFor(0, true, 20) == 5 : "priced rule kept: a tenth of the cap, at least 5";
        assert ZombieLod.bandFor(8, true, 100) == 8 && ZombieLod.bandFor(8, false, 100) == 8 : "the key wins";
        assert Keys.BY_NAME.get("zombieLodBand").dflt().equals("0");
        // per-zombie hysteresis: a zombie that has its model keeps it up to the cap, a new one needs a better rank
        ZombieLod.resetForTest();
        try {
            ZombieLod.capGuard.on = true;
            ZombieLod.cap = 40;
            ZombieLod.band = 5;
            ZombieLod.beginCull(0);
            for (int i = 0; i < 35; i++) assert !ZombieLod.decide(false, false);
            assert !ZombieLod.decide(false, true) : "rank 35, has its model: keeps it";
            assert ZombieLod.decide(false, false) : "rank 36, new: culled";
            for (int i = 37; i < 40; i++) assert !ZombieLod.decide(false, true) : "up to the cap";
            assert ZombieLod.decide(false, true) : "at the cap: culled";
        } finally { ZombieLod.resetForTest(); }
    }

    static void sight() {
        boolean on = ZombieSight.guard.on;
        long[] now = { 1_000_000_000L }, frame = { 1 };
        var c = ZombieSight.clock; var f = ZombieSight.frameNo;
        try {
            ZombieSight.guard.on = true;
            ZombieSight.clock = () -> now[0];
            ZombieSight.frameNo = () -> frame[0];
            ZombieSight.budgetNs = 600_000; ZombieSight.maxWaitNs = 250_000_000L;
            ZombieSight.waiting.clear();
            Object[] z = new Object[6];
            for (int i = 0; i < z.length; i++) z[i] = new Object();
            assert !ZombieSight.hold(z[0]) : "the first composite of a frame is always granted";
            ZombieSight.spent(700_000);
            assert ZombieSight.hold(z[1]) && ZombieSight.hold(z[2]) : "over budget: held";
            frame[0] = 2;
            assert !ZombieSight.hold(z[1]) : "a new frame grants again";
            ZombieSight.spent(100_000);
            assert !ZombieSight.hold(z[3]) : "still inside the budget";
            ZombieSight.spent(600_000);
            assert ZombieSight.hold(z[4]) && ZombieSight.waiting.containsKey(z[4]) : "waiting";
            now[0] += 300_000_000L;
            assert !ZombieSight.hold(z[4]) && !ZombieSight.waiting.containsKey(z[4]) : "overdue: granted whatever the budget says";
            ZombieSight.guard.on = false;
            assert !ZombieSight.hold(z[5]) : "off is stock";
        } finally { ZombieSight.clock = c; ZombieSight.frameNo = f; ZombieSight.guard.on = on; ZombieSight.waiting.clear(); }
    }

    /** A horde met in one frame is granted at an even rate before its deadline; a model already clothed once never waits. */
    static void sightPaced() {
        boolean on = ZombieSight.guard.on;
        long[] now = { 1_000_000_000L }, frame = { 100 };
        var c = ZombieSight.clock; var f = ZombieSight.frameNo; var m = ZombieSight.modelOf;
        var models = new java.util.IdentityHashMap<Object, Object>();
        try {
            ZombieSight.guard.on = true;
            ZombieSight.clock = () -> now[0];
            ZombieSight.frameNo = () -> frame[0];
            ZombieSight.modelOf = models::get;
            ZombieSight.reset();
            ZombieSight.budgetNs = 600_000; ZombieSight.maxWaitNs = 100_000_000L;
            var pending = new java.util.ArrayList<Object>();
            for (int i = 0; i < 40; i++) pending.add(new Object());
            long start = now[0];
            int worst = 0, frames = 0;
            while (!pending.isEmpty() && frames < 40) {
                frames++; frame[0]++; now[0] += 10_000_000L;
                int granted = 0;
                for (var it = pending.iterator(); it.hasNext(); ) {
                    Object z = it.next();
                    if (!ZombieSight.hold(z)) { granted++; ZombieSight.spent(1_000_000); it.remove(); }
                }
                worst = Math.max(worst, granted);
            }
            assert pending.isEmpty() && now[0] - start <= 120_000_000L : "all within the wait and a frame: " + (now[0] - start) / 1_000_000 + " ms";
            assert worst <= 6 : "even rate, no deadline burst: " + worst;

            Object model = new Object(), first = new Object(), rebuilt = new Object(), other = new Object();
            models.put(first, model); models.put(rebuilt, model);
            frame[0]++; now[0] += 10_000_000L;
            assert !ZombieSight.hold(first);
            ZombieSight.done(first, 700_000);
            assert !ZombieSight.hold(rebuilt) : "this model was drawn clothed: no wait";
            assert ZombieSight.hold(other) : "an unseen model still waits";
            ZombieSight.forget(model);
            assert ZombieSight.hold(rebuilt) : "a reset model is new again";
        } finally { ZombieSight.clock = c; ZombieSight.frameNo = f; ZombieSight.modelOf = m; ZombieSight.guard.on = on; ZombieSight.reset(); }
    }

    /** devCompositeCensus counts exact repeats only: a blend with a random value never counts as one. */
    static void compositeRepeats() {
        CompositeCensus.reset();
        CompositeCensus.note("shirt|0,0;", false);
        CompositeCensus.note("shirt|0,0;", false);
        CompositeCensus.note("coat|0,0;", false);
        CompositeCensus.note("dirty|r=0.0:1.0;", true);
        CompositeCensus.note("dirty|r=0.0:1.0;", true);
        assert CompositeCensus.blends == 5 && CompositeCensus.repeats == 1 && CompositeCensus.random == 2 : CompositeCensus.line();
        CompositeCensus.reset();
    }

    static byte[] res(String cls) throws Exception {
        try (InputStream in = ClassLoader.getSystemResourceAsStream(cls + ".class")) { return in == null ? null : in.readAllBytes(); }
    }

    /** bodyModelCache: the four rewrites apply to the real classes, once; the call in getAnimationPlayer is the swapped one. */
    static void bodyModel() throws Exception {
        var cl = ZombieSpawnTest.class.getClassLoader();
        byte[] chr = res("zombie/characters/IsoGameCharacter");
        if (chr == null) { System.out.println("[test] BodyModel: game classes not on the class path, skipped"); return; }
        byte[] out = BodyModel.character(chr, cl);
        assert out != null : "IsoGameCharacter: one getBodyModel call in getAnimationPlayer";
        var m = java.lang.classfile.ClassFile.of().parse(out);
        assert m.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$bm")) : "the cache field";
        assert BodyModel.character(out, cl) == null : "once";
        for (String[] w : new String[][] { {"zombie/characters/SurvivorDesc", "d"}, {"zombie/characters/IsoZombie", "s"}, {"zombie/core/skinnedmodel/ModelManager", "m"} }) {
            byte[] b = res(w[0]);
            byte[] r = w[1].equals("d") ? BodyModel.desc(b, cl) : w[1].equals("s") ? BodyModel.skeleton(b, cl) : BodyModel.models(b, cl);
            assert r != null : w[0] + ": every writer found";
            assert (w[1].equals("d") ? BodyModel.desc(r, cl) : w[1].equals("s") ? BodyModel.skeleton(r, cl) : BodyModel.models(r, cl)) == null : w[0] + " once";
        }
        int e0 = 0;
        BodyModel.bump(); BodyModel.bump();   // the counter moves (no exception)
        // a mod that chooses body models (Hotsco New Body EX, Dynamic Body Shape) keeps the cache off
        String mm = "zombie.core.skinnedmodel.ModelManager";
        assert BodyModel.theirBody(java.util.List.of(new ModCompat.Target(mm, "getBodyModel", false, "x")));
        assert !BodyModel.theirBody(null) && !BodyModel.theirBody(java.util.List.of(new ModCompat.Target(mm, "create", false, "x")));
    }

    public static final class FakeSet { public int pzb$ver; }
    /** Like the game's AnimationPlayer$SkinTransformData: package-private class, public field (a public lookup cannot bind it: C-195). */
    static final class HiddenSet { public int pzb$ver; }

    /** skinPalettePrecompute: the palette equals the stock stores, the version stamp gates the bulk put, and both rewrites apply to the real classes. */
    static void skinPalette() throws Exception {
        var ts = new org.lwjgl.util.vector.Matrix4f[3];
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < ts.length; i++) {
            ts[i] = new org.lwjgl.util.vector.Matrix4f();
            ts[i].m00 = r.nextFloat(); ts[i].m13 = r.nextFloat(); ts[i].m22 = r.nextFloat(); ts[i].m31 = r.nextFloat(); ts[i].m03 = r.nextFloat();
        }
        java.nio.FloatBuffer stock = java.nio.FloatBuffer.allocate(48);
        for (var m : ts) m.store(stock);
        assert java.util.Arrays.equals(SkinPalette.palette(ts), stock.array()) : "palette floats = stock stores";
        boolean on = SkinPalette.on;
        try {
            SkinPalette.bind(HiddenSet.class);
            SkinPalette.bind(FakeSet.class);
            SkinPalette.on = true;
            var set = new FakeSet();
            SkinPalette.store(set, ts);
            long b0 = SkinPalette.bulk, l0 = SkinPalette.loops;
            java.nio.FloatBuffer got = java.nio.FloatBuffer.allocate(48);
            SkinPalette.fill(ts, got);
            assert SkinPalette.bulk == b0 + 1 && java.util.Arrays.equals(got.array(), stock.array()) && got.position() == 48 : "bulk put of the stored palette";
            set.pzb$ver++;                                      // the set was recomputed
            ts[1].m00 = 42f;
            java.nio.FloatBuffer again = java.nio.FloatBuffer.allocate(48);
            SkinPalette.fill(ts, again);
            assert SkinPalette.loops == l0 + 1 && again.get(16) == 42f : "a stale stamp takes the stock stores";
        } finally { SkinPalette.on = on; }
        var cl = ZombieSpawnTest.class.getClassLoader();
        byte[] set = res(SkinPalette.SET), data = res(SkinPalette.DATA);
        if (set == null || data == null) { System.out.println("[test] SkinPalette: game classes not on the class path, skipped"); return; }
        byte[] so = SkinPalette.set(set, cl);
        assert so != null && SkinPalette.set(so, cl) == null : "the version field and the checkBoneMap bump, once";
        byte[] d = SkinPalette.data(data, cl);
        assert d != null : "initMatrixPalette's store loop found";
        int stores = 0, fills = 0;
        for (var mm : java.lang.classfile.ClassFile.of().parse(d).methods()) if (mm.methodName().equalsString("initMatrixPalette") && mm.code().isPresent())
            for (var e : mm.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction ii) {
                if (ii.name().equalsString("store")) stores++;
                if (ii.owner().asInternalName().equals("pzbutter/SkinPalette")) fills++;
            }
        assert stores == 0 && fills == 1 : "the loop is gone, one fill call: " + stores + " " + fills;
    }

    static void rewrite() throws Exception {
        byte[] stock;
        try (InputStream in = ClassLoader.getSystemResourceAsStream("zombie/popman/ZombiePopulationManager.class")) {
            if (in == null) { System.out.println("[test] ZombieSpawn: class not on the class path, skipped"); return; }
            stock = in.readAllBytes();
        }
        byte[] out = ZombieSpawn.rewrite(stock, ZombieSpawnTest.class.getClassLoader());
        assert out != null : "the rewrite finds both add calls and updateMain once";
        var m = java.lang.classfile.ClassFile.of().parse(out);
        int calls = 0;
        for (var mm : m.methods()) if (mm.methodName().equalsString("updateMain") && mm.code().isPresent())
            for (var e : mm.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction ii && ii.owner().asInternalName().equals("pzbutter/ZombieSpawn")) calls++;
        assert calls == 3 : "standing, moving, drain: " + calls;
        assert ZombieSpawn.rewrite(out, ZombieSpawnTest.class.getClassLoader()) == null : "a rewritten class has no add calls left";
    }
}
