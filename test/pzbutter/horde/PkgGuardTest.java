package pzbutter.horde;

import pzbutter.Guard;
import pzbutter.Guarded;

/** Arch Task 6: a "Class.field" guard resolves in the annotated class's own package first (GuardWeave), then in pzbutter. */
public final class PkgGuardTest {
    private PkgGuardTest() {}

    static final Guard g = new Guard("cutawayFast");

    @Guarded(value = "PkgGuardTest.g", orElse = "-1")
    static int viaPackage(boolean boom) {
        if (boom) throw new IllegalStateException("boom");
        return 7;
    }

    public static void run() {
        g.on = true; g.rearm();
        assert viaPackage(false) == 7 && viaPackage(true) == -1 : "woven against the guard of its own package";
        for (int i = 0; i < 4; i++) viaPackage(true);
        assert !g.on : "five failures reached this package's guard and switched it off";
        g.on = true; g.rearm();
    }
}
