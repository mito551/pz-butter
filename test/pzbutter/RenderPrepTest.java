package pzbutter;

/** Phase H: render preparation off the game thread. */
final class RenderPrepTest {
    private RenderPrepTest() {}

    static void run() {
        visJoinWaits();
        visFailureStickyInline();
        visSplitScreenOff();
        visWorkerOnly();
        visRewrites();
        workerCountEqualsStock();
        keepSkipsOnlyCounted();
        batchFailureRecountsInline();
        countRewrites();
        preparedTakenOnce();
        lightsDoneOnce();
        leftoversAreFinished();
        charRewrites();
        failureGlobalStock();
        flatPathSameCalls();
        subclassStock();
        firedOrFakeDeadStock();
    }

    static void visJoinWaits() {
        var h = new RenderPrep.Handoff("t-join");
        try {
            Object drawer = new Object(), other = new Object();
            int[] done = {0};
            boolean[] onWorker = {false};
            assert h.start(drawer, () -> {
                try { Thread.sleep(60); } catch (InterruptedException ignored) { }
                onWorker[0] = h.onWorker();
                done[0] = 1;
            });
            assert !h.onWorker() : "the game thread is not the worker";
            assert !h.join(other) && done[0] == 1 : "another drawer: the worker is waited for, then inline";
            assert !h.join(drawer) : "nothing pending any more";
            assert h.start(drawer, () -> { try { Thread.sleep(60); } catch (InterruptedException ignored) { } done[0] = 2; });
            assert h.join(drawer) && done[0] == 2 : "join waits for the worker";
            assert h.waits == 1 && h.joins == 1 : h.waits + " " + h.joins;
            assert onWorker[0] : "ran on the worker";
            assert !h.join(drawer) : "taken: the second join is inline";
        } finally { h.stop(); }
    }

    static void visFailureStickyInline() {
        var h = new RenderPrep.Handoff("t-fail");
        try {
            Object d = new Object();
            assert h.start(d, () -> { throw new IllegalStateException("boom"); });
            assert !h.join(d) && h.failed() : "a failed worker joins as inline";
            assert !h.start(d, () -> { }) : "sticky: nothing starts after a failure";
            assert !h.join(d);
        } finally { h.stop(); }
    }

    static void visSplitScreenOff() {
        assert RenderPrep.visAllowed(1, true, true);
        assert !RenderPrep.visAllowed(2, true, true) : "split screen";
        assert !RenderPrep.visAllowed(1, false, true) : "vision polygon option off";
        assert !RenderPrep.visAllowed(1, true, false) : "new visibility option off";
    }

    static void visWorkerOnly() {
        var h = new RenderPrep.Handoff("t-unjoined");
        try {
            Object a = new Object(), b = new Object();
            int[] ran = {0};
            assert h.start(a, () -> ran[0]++);
            assert h.start(b, () -> ran[0]++) : "a task never joined is waited for, then replaced";
            assert ran[0] == 1 : "the first one ended before the second started";
            assert h.join(b) && ran[0] == 2;
        } finally { h.stop(); }
    }

    static void visRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] e = BakeRewrites.visEntry(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] j = BakeRewrites.visJoin(FastTest.bytes("zombie/vispoly/VisibilityPolygon2.class"), cl);
        assert j != null && ZombieMemoTest.verified(j);
        byte[] w = BakeRewrites.visWalk(FastTest.bytes("zombie/vispoly/VisibilityPolygon2$Drawer.class"), cl);
        assert w != null && ZombieMemoTest.verified(w);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.visEntry(z, cl) == null && BakeRewrites.visJoin(z, cl) == null && BakeRewrites.visWalk(z, cl) == null;
    }

    // ---- H2 ----

    private static void set(Object o, String f, Object v) throws Exception {
        var fld = o.getClass().getDeclaredField(f);
        fld.setAccessible(true);
        fld.set(o, v);
    }

    static void workerCountEqualsStock() {
        try {
            var occ = zombie.iso.fboRenderChunk.FBORenderOcclusion.getInstance();
            var rnd = new java.util.Random(7);
            for (int round = 0; round < 200; round++) {
                int x1 = rnd.nextInt(20) - 10, y1 = rnd.nextInt(20) - 10, w = 1 + rnd.nextInt(40), h = 1 + rnd.nextInt(40);
                int[] cells = new int[w * h];
                for (int i = 0; i < cells.length; i++) cells[i] = rnd.nextInt(4) == 0 ? rnd.nextInt(5) - 3 : -32 + (rnd.nextInt(3) == 0 ? rnd.nextInt(40) : 0);
                set(occ, "enabled", true); set(occ, "occludedGridX1", x1); set(occ, "occludedGridY1", y1);
                set(occ, "occludedGridX2", x1 + w - 1); set(occ, "occludedGridY2", y1 + h - 1); set(occ, "occludedGrid", cells);
                var g = new RenderPrep.Grid(cells, x1, y1, x1 + w - 1, y1 + h - 1);
                for (int q = 0; q < 300; q++) {
                    int x = x1 - 4 + rnd.nextInt(w + 12), y = y1 - 4 + rnd.nextInt(h + 12), z = rnd.nextInt(6) - 1;
                    assert occ.isOccluded(x, y, z) == RenderPrep.occluded(g, x, y, z) : "occluded " + x + "," + y + "," + z;
                }
                int[][] sx = new int[3][], sy = new int[3][];
                for (int z = 0; z < 3; z++) {
                    int n = rnd.nextInt(65);
                    sx[z] = new int[64]; sy[z] = new int[64];
                    for (int i = 0; i < n; i++) { sx[z][i] = x1 + rnd.nextInt(w + 6); sy[z][i] = y1 + rnd.nextInt(h + 6); }
                    sx[z][63] = n;     // the count is kept in the last slot (n <= 63 below)
                    if (n == 64) sx[z][63] = 0;
                }
                RenderPrep.Source src = (z, xs, ys) -> {
                    int n = sx[z][63];
                    System.arraycopy(sx[z], 0, xs, 0, n); System.arraycopy(sy[z], 0, ys, 0, n);
                    return n;
                };
                for (boolean cheap : new boolean[] {false, true}) {
                    int want = 0;
                    outer:
                    for (int z = 0; z < 3; z++) {
                        int[] xs = new int[64], ys = new int[64];
                        int n = src.squares(z, xs, ys);
                        for (int i = 0; i < n; i++) {
                            if (occ.isOccluded(xs[i], ys[i], z)) continue;
                            if (cheap) { want = 1; break outer; }
                            want++;
                        }
                    }
                    assert RenderPrep.count(g, cheap, 0, 2, src) == want : "count cheap=" + cheap;
                }
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    static void keepSkipsOnlyCounted() {
        WorldExit.only(() -> {
        RenderPrep.init();
        var lv = new zombie.iso.fboRenderChunk.FBORenderLevels(0, null);
        WorldExit.left();
        assert !RenderPrep.keep(false, lv, 0, 0) : "no occlusion change: no count at all";
        assert RenderPrep.keep(true, lv, 0, 0) : "not counted: stock counts";
        try { var f = RenderPrep.class.getDeclaredField("DONE"); f.setAccessible(true); ((java.util.IdentityHashMap<Object, Long>[]) f.get(null))[0].put(lv, 1L << (2 + 32)); }
        catch (Exception e) { throw new AssertionError(e); }
        assert !RenderPrep.keep(true, lv, 2, 0) : "counted level is skipped";
        assert RenderPrep.keep(true, lv, 0, 0) && RenderPrep.keep(true, lv, -2, 0) : "another level of the same chunk is not";
        assert RenderPrep.keep(true, lv, 2, 1) : "another player is not";
        WorldExit.left();
        assert RenderPrep.keep(true, lv, 2, 0) : "reset forgets";
        });
    }

    static void batchFailureRecountsInline() {
        boolean on = RenderPrep.countOn;
        RenderPrep.countOn = true;
        FastTransform.applied.add("occlusionCountParallel|zombie/iso/fboRenderChunk/FBORenderCell");
        try {
            var lv = new zombie.iso.fboRenderChunk.FBORenderLevels(0, null);
            var bad = new java.util.ArrayList<Object>();
            bad.add("not a chunk");
            for (int i = 0; i < 2; i++) RenderPrep.countStart(bad, true, 0);
            assert RenderPrep.keep(true, lv, 0, 0) : "a failed frame leaves the stock count";
            assert !RenderPrep.countBrokenForTest() : "two failures do not stop it";
            RenderPrep.countStart(bad, true, 0);
            assert RenderPrep.countBrokenForTest() : "three in a row stop it for the session";
        } finally {
            RenderPrep.countOn = on;
            RenderPrep.countResetForTest();
            FastTransform.applied.remove("occlusionCountParallel|zombie/iso/fboRenderChunk/FBORenderCell");
        }
    }

    static void countRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] cell = FastTest.bytes(BakeRewrites.CELL + ".class");
        byte[] e = BakeRewrites.countEntry(cell, cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] k = BakeRewrites.countKeep(cell, cl);
        assert k != null && ZombieMemoTest.verified(k);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.countEntry(z, cl) == null && BakeRewrites.countKeep(z, cl) == null;
    }

    // ---- H3 ----

    static void preparedTakenOnce() {
        var b = new RenderPrep.Book();
        Object slot = new Object(), other = new Object(), data = new Object();
        var e = new RenderPrep.Entry(slot, 5, new Object());
        e.data = data;
        b.add(e);
        assert b.take(other, 5) == null : "another slot object with the same id is not served";
        assert b.take(slot, 6) == null && b.take(slot, -1) == null && b.take(slot, 100000) == null;
        assert b.take(slot, 5) == data : "the build is handed over";
        assert b.take(slot, 5) == null : "once";
        var u = new RenderPrep.Entry(slot, 9, new Object());
        b.add(u);
        assert b.take(slot, 9) == null : "an entry without data (failed build) is not served";
        var bad = new RenderPrep.Entry(slot, 10, new Object());
        bad.data = data; bad.bad = true;
        b.add(bad);
        assert b.take(slot, 10) == null && b.finish().contains(bad) : "a half-built entry is never served but is released";
        assert !b.add(new RenderPrep.Entry(slot, -1, null)) : "no id: not kept";
    }

    static void lightsDoneOnce() {
        var b = new RenderPrep.Book();
        Object m = new Object(), m2 = new Object();
        assert !b.lightsDone(m) : "nothing updated by a worker: the game updates";
        b.lights(m);
        assert !b.lightsDone(m2) && b.lightsDone(m) : "the model a worker updated skips once";
        assert !b.lightsDone(m) : "the next call of the frame (another player's pass) updates again";
    }

    static void leftoversAreFinished() {
        var b = new RenderPrep.Book();
        Object s1 = new Object(), s2 = new Object(), s3 = new Object();
        var a = new RenderPrep.Entry(s1, 1, s1); a.data = "a";
        var c = new RenderPrep.Entry(s2, 2, s2); c.data = "c";
        var d = new RenderPrep.Entry(s3, 3, s3);
        b.add(a); b.add(c); b.add(d);
        assert b.take(s1, 1) != null;
        var left = b.finish();
        assert left.size() == 1 && left.get(0).data.equals("c") : "built and never taken: given back; failed builds are not";
        assert b.empty() && b.take(s2, 2) == null : "a stale frame's entries are forgotten";
        assert b.leftovers == 1 && b.takes == 1;
    }

    static void failureGlobalStock() {
        var cl = ClassLoader.getSystemClassLoader();
        boolean on = RenderPrep.charOn;
        RenderPrep.charOn = true;
        assert !RenderPrep.charBrokenForTest();
        // the bindings are off in the test run (no frame pool): charStart returns before it can fail, and the hooks answer stock
        RenderPrep.charStart();
        assert RenderPrep.prepared(null) == null && !RenderPrep.lightsDone(null) : "no pass built: stock answers";
        RenderPrep.charOn = on;
    }

    static void charRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.charEntry(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BakeRewrites.charTake(FastTest.bytes("zombie/core/textures/TextureDraw.class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BakeRewrites.charLights(FastTest.bytes("zombie/core/skinnedmodel/model/ModelInstance.class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] d = BakeRewrites.charPlayerData(FastTest.bytes("zombie/core/skinnedmodel/model/ModelInstance$PlayerData.class"), cl);
        assert d != null && ZombieMemoTest.verified(d);
        byte[] e = BakeRewrites.charGrid(FastTest.bytes("zombie/iso/IsoGridSquare.class"), cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.charEntry(z, cl) == null && BakeRewrites.charTake(z, cl) == null && BakeRewrites.charLights(z, cl) == null
            && BakeRewrites.charPlayerData(z, cl) == null && BakeRewrites.charGrid(z, cl) == null;
    }

    // ---- H4 ----

    /** The calls and field accesses of a method body, in order, one string each. */
    private static java.util.List<String> accesses(byte[] cls, String owner, String method, String desc) {
        var out = new java.util.ArrayList<String>();
        var m = java.lang.classfile.ClassFile.of().parse(cls).methods().stream().filter(x -> x.methodName().equalsString(method) && x.methodType().equalsString(desc)).findFirst().orElseThrow();
        for (var e : m.code().orElseThrow()) {
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) out.add(i.opcode() + " " + i.owner().asInternalName() + "." + i.name().stringValue() + i.type().stringValue());
            else if (e instanceof java.lang.classfile.instruction.FieldInstruction f) out.add(f.opcode() + " " + f.owner().asInternalName() + "." + f.name().stringValue());
        }
        return out;
    }

    private static final String RD = "(FFFLzombie/core/textures/ColorInfo;ZZLzombie/core/opengl/Shader;)V";

    static void flatPathSameCalls() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] zomb = FastTest.bytes("zombie/characters/IsoZombie.class"), igc = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        BakeRewrites.gateOff = true;
        byte[] out = BakeRewrites.atlasInline(zomb, cl);
        assert out != null && ZombieMemoTest.verified(out) : "the flat render builds and verifies";
        var chain = accesses(zomb, "zombie/characters/IsoZombie", "render", RD);
        int at = chain.indexOf("INVOKESPECIAL zombie/characters/IsoGameCharacter.render" + RD);
        assert at > 0;
        var want = new java.util.ArrayList<>(chain.subList(0, at));
        want.addAll(accesses(igc, "zombie/characters/IsoGameCharacter", "render", RD));
        want.addAll(chain.subList(at + 1, chain.size()));
        assert accesses(out, "zombie/characters/IsoZombie", "render", RD).equals(want) : "the flat path makes the calls of the virtual chain in the same order";
        byte[] f = BakeRewrites.atlasFields(igc, cl);
        assert f != null && ZombieMemoTest.verified(f);
        for (var fld : java.lang.classfile.ClassFile.of().parse(f).fields())
            if (java.util.Set.of("ballisticsController", "ballisticsTarget", "doDefer", "tempVectorBonePos").contains(fld.fieldName().stringValue()))
                assert (fld.flags().flagsMask() & 2) == 0 : fld.fieldName().stringValue() + " is package-private now";
    }

    static void subclassStock() {
        var cl = ClassLoader.getSystemClassLoader();
        assert BakeRewrites.atlasInline(FastTest.bytes("zombie/characters/IsoPlayer.class"), cl) == null : "only the zombie class is rewritten";
        assert BakeRewrites.atlasFields(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void firedOrFakeDeadStock() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] zomb = FastTest.bytes("zombie/characters/IsoZombie.class");
        BakeRewrites.gateOff = true;
        byte[] out = BakeRewrites.atlasInline(zomb, cl);
        var before = accesses(zomb, "zombie/characters/IsoZombie", "render", RD);
        int at = before.indexOf("INVOKESPECIAL zombie/characters/IsoGameCharacter.render" + RD);
        assert accesses(out, "zombie/characters/IsoZombie", "render", RD).subList(0, at).equals(before.subList(0, at)) : "the fake-dead and atlas-body branch before the character render is untouched";
    }
}
