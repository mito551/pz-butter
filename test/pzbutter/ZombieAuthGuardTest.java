package pzbutter;

/** zombieAuthGuard: one error costs one zombie. */
public final class ZombieAuthGuardTest {
    private ZombieAuthGuardTest() {}

    public static void run() throws Exception {
        boolean was = ZombieAuthGuard.guard.on;
        try {
            ZombieAuthGuard.guard.on = true;
            int[] ran = {0};
            assert ZombieAuthGuard.guarded(() -> ran[0]++) && ran[0] == 1 : "a good one runs";
            assert !ZombieAuthGuard.guarded(() -> { throw new IllegalStateException("bad zombie"); }) : "a bad one is caught";
            ZombieAuthGuard.guard.on = false;
            boolean out = false;
            try { ZombieAuthGuard.guarded(() -> { throw new IllegalStateException("bad zombie"); }); } catch (IllegalStateException e) { out = true; }
            assert out : "off: the error comes out as in stock";
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            byte[] a = ZombieAuthGuard.rewritePacker(FastTest.bytes(ZombieAuthGuard.PACKER + ".class"), cl);
            assert a != null && FastTransform.verifyError(a, cl) == null : "rewritePacker fits the game class";
            byte[] b = ZombieAuthGuard.rewriteManager(FastTest.bytes(ZombieAuthGuard.MANAGER + ".class"), cl);
            assert b != null && FastTransform.verifyError(b, cl) == null : "rewriteManager fits the game class";
        } finally { ZombieAuthGuard.guard.on = was; }
    }
}
