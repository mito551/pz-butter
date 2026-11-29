package pzbutter;

import java.io.InputStream;

/** Plan 34 Z-SPAWN: queue order, near-player immediacy, max-age forcing, load window, MP inert, and the rewrite on the real class. */
final class ZombieSpawnTest {
    private ZombieSpawnTest() {}

    static void run() throws Exception {
        queueing();
        budget();
        burst();
        lod();
        sight();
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
    }

    public static final class FakeSet { public int pzb$ver; }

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
