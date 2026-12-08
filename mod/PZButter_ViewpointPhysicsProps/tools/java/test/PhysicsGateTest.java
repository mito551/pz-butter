import vpp.perf.*;

public class PhysicsGateTest {
    public static void main(String[] args) throws Exception {
        checkCounts();
        gateSwitches();
        targetsResolve(args[0]);
        compatRemaps(args[0]);
        failurePaths();
        followFailsClosed();
        zombieGuardPredicts();
        stepMemoKeys();
        scanRateEvery4();
        bakeDecision();
        bakeKeepsHidden();
        bakeSkipsTake();
        System.out.println("PhysicsGateTest ok");
    }

    static void checkCounts() {
        Gate g = new Gate("t"); Check c = new Check(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        Gate g2 = new Gate("t2"); Check c2 = new Check(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    /** C-205a: plain gates are on by default and an explicit =false property turns any item off; held items stay held. */
    static void gateSwitches() {
        assert new Gate("gatePlainOn").on : "plain gate on by default";
        System.setProperty("pzbutter.vpp.gatePlainOff", "false");
        assert !new Gate("gatePlainOff").on : "explicit false turns a plain gate off";
        System.setProperty("pzbutter.vpp.gateHeldTrue", "true");
        assert Gate.held("gateHeldTrue").on : "held on with =true";
        System.setProperty("pzbutter.vpp.gateHeldFalse", "false");
        assert !Gate.held("gateHeldFalse").on : "held stays off with =false";
        assert !Gate.held("gateHeldAbsent").on : "held off without property";
    }

    static void zombieGuardPredicts() {
        assert ZombieGuard.predicts(false, false) : "zombie";
        assert ZombieGuard.predicts(true, false) : "remote player";
        assert !ZombieGuard.predicts(true, true) : "local player";
    }

    static void stepMemoKeys() {
        int[] frame = {1};
        StepMemo.frame = () -> frame[0];
        Object c = new Object();
        assert StepMemo.get(c, 1, 2, 0, .3f) == null;
        StepMemo.put(c, 1, 2, 0, .3f, .1f);
        assert StepMemo.get(c, 1, 2, 0, .3f) == .1f : "same key and frame";
        assert StepMemo.get(c, 1.5f, 2, 0, .3f) == null : "moved";
        assert StepMemo.get(c, 1, 2, 0, .4f) == null : "other vanilla";
        assert StepMemo.get(new Object(), 1, 2, 0, .3f) == null : "other character";
        frame[0]++;
        assert StepMemo.get(c, 1, 2, 0, .3f) == null : "frame advanced";
    }

    static void scanRateEvery4() {
        ScanRate.every = 4;
        ScanRate.gate.on = false;
        for (int i = 0; i < 8; i++) assert !ScanRate.skip() : "gate off: stock";
        ScanRate.gate.on = true;
        int ran = 0;
        for (int i = 0; i < 8; i++) if (!ScanRate.skip()) ran++;
        assert ran == 2 : ran;
        ScanRate.gate.on = false;
    }

    static void bakeDecision() {
        assert Bake.bake(true, false, false, false) : "untouched upright prop";
        assert !Bake.bake(false, false, false, false) : "not a prop";
        assert !Bake.bake(true, false, true, false) : "ride";
        assert !Bake.bake(true, false, false, true) : "lying";
    }

    static void bakeKeepsHidden() { assert !Bake.bake(true, true, false, false); }

    /** A square's sweep is skipped only when it holds a baked prop and nothing on it still has to be registered. */
    static void bakeSkipsTake() {
        var two = java.util.List.of(0, 1);
        assert !Bake.skipTake(java.util.List.<Integer>of(), i -> false, i -> false) : "empty square";
        assert !Bake.skipTake(two, i -> false, i -> false) : "no baked prop: rides and furniture are swept as stock";
        assert Bake.skipTake(two, i -> i == 1, i -> false) : "only baked props: sweeping would register them again";
        assert !Bake.skipTake(two, i -> i == 1, i -> i == 0) : "an unregistered lying prop is still found";
        assert !Bake.skipTake(two, i -> i == 0, i -> i == 1) : "whatever the order";
    }

    static void followFailsClosed() {
        assert !Follow.call(new Object(), 0, null);
        assert !Follow.gate.on;
        Follow.gate.on = true;
    }

    /** Every hooked or borrowed method exists, with that signature, in the installed target jar (skipped without the jar). */
    static void targetsResolve(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("targetsResolve skipped: no " + jar); return; }
        try (var zip = new java.util.zip.ZipFile(jar)) {
            for (Targets.Target t : Targets.ALL) {
                var e = zip.getEntry(t.cls().replace('.', '/') + ".class");
                assert e != null && Targets.has(zip.getInputStream(e).readAllBytes(), t.method(), t.desc()) : t;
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
                byte[] out = Compat.remap(in, loader);
                if (names) named++;
                assert (out != null) == names : e.getName() + " rewritten exactly when it names PZArrayList";
                if (out == null) continue;
                done++;
                assert !new String(out, java.nio.charset.StandardCharsets.ISO_8859_1).contains("PZArrayList") : e.getName() + " keeps no reference";
                if (!gameHasOld) { var errs = cf.verify(out); assert errs.isEmpty() : e.getName() + ": " + errs.get(0); }
            }
        }
        assert named > 0 && done == named : named + " named, " + done + " rewritten";
        assert Compat.remap(PhysicsGateTest.class.getResourceAsStream("PhysicsGateTest.class").readAllBytes(), null) == null : "an unrelated class is left alone";
    }

    /** A missing class and a renamed method each switch the item off. Held items are forced on first so their entry is exercised too. */
    static void failurePaths() throws Exception {
        byte[] unrelated = PhysicsGateTest.class.getResourceAsStream("PhysicsGateTest.class").readAllBytes();
        for (byte[] bytes : new byte[][] {null, unrelated}) {
            boolean[] was = new boolean[Targets.ALL.size()];
            for (int i = 0; i < was.length; i++) was[i] = Targets.ALL.get(i).gate().on;
            for (Targets.Target t : Targets.ALL) t.gate().on = true;
            Targets.check(name -> bytes);
            for (Targets.Target t : Targets.ALL) assert !t.gate().on : t;
            for (int i = 0; i < was.length; i++) Targets.ALL.get(i).gate().on = was[i];
        }
    }
}
