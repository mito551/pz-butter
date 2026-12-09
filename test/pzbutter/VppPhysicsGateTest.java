package pzbutter;


final class VppPhysicsGateTest {
    static void run() throws Exception {
        VppGateConfig.CFG.resetForTest();
        checkCounts();
        targetsResolve(jarArg());
        compatRemaps(jarArg());
        failurePaths();
        followFailsClosed();
        zombieGuardPredicts();
        stepMemoKeys(); kindMemoKeys(); isolationKnob();
        scanRateEvery4();
        bakeDecision();
        bakeKeepsHidden();
        bakeSkipsTake();
        System.out.println("VppPhysicsGateTest ok");
    }

    static void checkCounts() {
        AddonGate g = new AddonGate(VppGateConfig.CFG, "t"); AddonCheck c = new AddonCheck(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        AddonGate g2 = new AddonGate(VppGateConfig.CFG, "t2"); AddonCheck c2 = new AddonCheck(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    static void zombieGuardPredicts() {
        assert VppZombieGuard.predicts(false, false) : "zombie";
        assert VppZombieGuard.predicts(true, false) : "remote player";
        assert !VppZombieGuard.predicts(true, true) : "local player";
    }

    static void stepMemoKeys() {
        int[] frame = {1};
        VppStepMemo.frame = () -> frame[0];
        Object c = new Object();
        assert VppStepMemo.get(c, 1, 2, 0, .3f) == null;
        VppStepMemo.put(c, 1, 2, 0, .3f, .1f);
        assert VppStepMemo.get(c, 1, 2, 0, .3f) == .1f : "same key and frame";
        assert VppStepMemo.get(c, 1.5f, 2, 0, .3f) == null : "moved";
        assert VppStepMemo.get(c, 1, 2, 0, .4f) == null : "other vanilla";
        assert VppStepMemo.get(new Object(), 1, 2, 0, .3f) == null : "other character";
        frame[0]++;
        assert VppStepMemo.get(c, 1, 2, 0, .3f) == null : "frame advanced";
    }

    static void kindMemoKeys() {
        VppKindMemo.clear();
        Object sp = new Object(), other = new Object();
        String n = "props_01_5";
        assert VppKindMemo.kind(sp, n) == VppKindMemo.MISS : "first ask";
        VppKindMemo.putKind(sp, n, null);
        assert VppKindMemo.kind(sp, n) == null : "a null kind is an answer";
        Object k = new Object();
        VppKindMemo.putKind(sp, n, k);
        assert VppKindMemo.kind(sp, n) == k : "same sprite, same name";
        assert VppKindMemo.kind(sp, new String(n)) == VppKindMemo.MISS : "renamed (other String instance) asks again";
        assert VppKindMemo.kind(other, n) == VppKindMemo.MISS : "other sprite";
        assert VppKindMemo.ride(sp, n) == VppKindMemo.RIDE_MISS;
        VppKindMemo.putRide(sp, n, 0);
        assert VppKindMemo.ride(sp, n) == 0 : "kind 0 is an answer";
        VppKindMemo.putRide(sp, n, 7);
        assert VppKindMemo.ride(sp, n) == 7 && VppKindMemo.kind(sp, n) == k : "the two tables are apart";
        VppKindMemo.clear();
    }

    static void isolationKnob() {
        System.setProperty("pzbutter.vpp.isoT", "false");
        try {
            AddonGate g = new AddonGate(VppGateConfig.CFG, "isoT");
            assert !g.on : "=false turns a default-on item off";
            VppGateConfig.CFG.resetForTest();
            assert !g.on : "and it stays off after a reset";
        } finally { System.clearProperty("pzbutter.vpp.isoT"); }
        assert new AddonGate(VppGateConfig.CFG, "isoU").on : "no property: on";
    }

    static void scanRateEvery4() {
        VppScanRate.every = 4;
        VppScanRate.gate.on = false;
        for (int i = 0; i < 8; i++) assert !VppScanRate.skip() : "gate off: stock";
        VppScanRate.gate.on = true;
        int ran = 0;
        for (int i = 0; i < 8; i++) if (!VppScanRate.skip()) ran++;
        assert ran == 2 : ran;
        VppScanRate.gate.on = false;
    }

    static void bakeDecision() {
        assert VppBake.bake(true, false, false, false) : "untouched upright prop";
        assert !VppBake.bake(false, false, false, false) : "not a prop";
        assert !VppBake.bake(true, false, true, false) : "ride";
        assert !VppBake.bake(true, false, false, true) : "lying";
    }

    static void bakeKeepsHidden() { assert !VppBake.bake(true, true, false, false); }

    /** A square's sweep is skipped only when it holds a baked prop and nothing on it still has to be registered. */
    static void bakeSkipsTake() {
        var two = java.util.List.of(0, 1);
        assert !VppBake.skipTake(java.util.List.<Integer>of(), i -> false, i -> false) : "empty square";
        assert !VppBake.skipTake(two, i -> false, i -> false) : "no baked prop: rides and furniture are swept as stock";
        assert VppBake.skipTake(two, i -> i == 1, i -> false) : "only baked props: sweeping would register them again";
        assert !VppBake.skipTake(two, i -> i == 1, i -> i == 0) : "an unregistered lying prop is still found";
        assert !VppBake.skipTake(two, i -> i == 0, i -> i == 1) : "whatever the order";
    }

    static void followFailsClosed() {
        assert !VppFollow.call(new Object(), 0, null);
        assert !VppFollow.gate.on;
        VppFollow.gate.on = true;
    }

    /** Every hooked or borrowed method exists, with that signature, in the installed target jar (skipped without the jar). */
    static void targetsResolve(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("targetsResolve skipped: no " + jar); return; }
        try (var zip = new java.util.zip.ZipFile(jar)) {
            for (VppTargets.Target t : VppTargets.ALL) {
                var e = zip.getEntry(t.cls().replace('.', '/') + ".class");
                assert e != null && VppTargets.has(zip.getInputStream(e).readAllBytes(), t.method(), t.desc()) : t;
            }
        }
    }

    /** P0: every shipped class that names PZArrayList is rewritten, keeps no reference to it, and verifies against this game build. */
    static void compatRemaps(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("compatRemaps skipped: no " + jar); return; }
        boolean gameHasOld = ClassLoader.getSystemResource("zombie/util/list/PZArrayList.class") != null;
        int named = 0, done = 0;
        try (var zip = new java.util.zip.ZipFile(jar); var loader = new java.net.URLClassLoader(new java.net.URL[] {new java.io.File(jar).toURI().toURL()})) {
            var cf = java.lang.classfile.ClassFile.of(java.lang.classfile.ClassFile.ClassHierarchyResolverOption.of(
                java.lang.classfile.ClassHierarchyResolver.ofResourceParsing(loader)));
            for (var e : java.util.Collections.list(zip.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                byte[] in = zip.getInputStream(e).readAllBytes();
                boolean names = new String(in, java.nio.charset.StandardCharsets.ISO_8859_1).contains("zombie/util/list/PZArrayList");
                byte[] out = VppCompat.remap(in, loader);
                if (names) named++;
                assert (out != null) == names : e.getName() + " rewritten exactly when it names PZArrayList";
                if (out == null) continue;
                done++;
                assert !new String(out, java.nio.charset.StandardCharsets.ISO_8859_1).contains("PZArrayList") : e.getName() + " keeps no reference";
                if (!gameHasOld) { var errs = cf.verify(out); assert errs.isEmpty() : e.getName() + ": " + errs.get(0); }
            }
        }
        assert named > 0 && done == named : named + " named, " + done + " rewritten";
        assert VppCompat.remap(VppPhysicsGateTest.class.getResourceAsStream("VppPhysicsGateTest.class").readAllBytes(), null) == null : "an unrelated class is left alone";
    }

    /** A missing class and a renamed method each switch the item off. Held items are forced on first so their entry is exercised too. */
    static void failurePaths() throws Exception {
        byte[] unrelated = VppPhysicsGateTest.class.getResourceAsStream("VppPhysicsGateTest.class").readAllBytes();
        for (byte[] bytes : new byte[][] {null, unrelated}) {
            boolean[] was = new boolean[VppTargets.ALL.size()];
            for (int i = 0; i < was.length; i++) was[i] = VppTargets.ALL.get(i).gate().on;
            for (VppTargets.Target t : VppTargets.ALL) t.gate().on = true;
            VppTargets.check(name -> bytes);
            for (VppTargets.Target t : VppTargets.ALL) assert !t.gate().on : t;
            for (int i = 0; i < was.length; i++) VppTargets.ALL.get(i).gate().on = was[i];
        }
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPPJAR", System.getProperty("user.home")
        + "/.local/share/Steam/steamapps/workshop/content/108600/3817135911/mods/ViewpointPhysicsProps/42/media/java/client/ViewpointPhysicsProps.jar"); }
}
