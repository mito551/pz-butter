import vpp.perf.*;

public class PhysicsGateTest {
    public static void main(String[] args) throws Exception {
        checkCounts();
        targetsResolve(args[0]);
        failurePaths();
        followFailsClosed();
        zombieGuardPredicts();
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

    static void zombieGuardPredicts() {
        assert ZombieGuard.predicts(false, false) : "zombie";
        assert ZombieGuard.predicts(true, false) : "remote player";
        assert !ZombieGuard.predicts(true, true) : "local player";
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
