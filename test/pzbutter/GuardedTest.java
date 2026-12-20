package pzbutter;

/** Plan 38b D2: @Guarded methods behave like the hand-written guard check + catch-all after tools/GuardWeave.java. */
final class GuardedTest {
    private GuardedTest() {}

    static final Guard g = new Guard("cutawayFast");
    static final Object FALLBACK = new Object();
    static int ran;

    @Guarded(value = "g", orElse = "false", check = true)
    static boolean checked(boolean boom) {
        ran++;
        if (boom) throw new IllegalStateException("boom");
        return true;
    }

    @Guarded("g")
    static void plain(boolean boom) {
        ran++;
        if (boom) throw new IllegalStateException("boom");
    }

    @Guarded(value = "g", orElse = "FALLBACK")
    static Object ref(boolean boom) {
        if (boom) throw new IllegalStateException("boom");
        return "ok";
    }

    @Guarded(value = "GuardedTest.g", orElse = "-1")
    static int other(boolean boom) {
        if (boom) throw new IllegalStateException("boom");
        return 7;
    }

    static void run() {
        g.on = false; ran = 0;
        assert !checked(false) && ran == 0;                 // check: off returns orElse without running the body
        plain(false); assert ran == 1;                       // no check: runs while off
        g.on = true; g.rearm();
        assert checked(false) && ran == 2;
        assert !checked(true) && ran == 3;                   // a throw: guard.fail, orElse
        plain(true);                                         // void: swallowed
        assert ref(false).equals("ok") && ref(true) == FALLBACK;
        assert other(false) == 7 && other(true) == -1;
        assert g.on;                                         // 4 failures so far
        plain(true);
        assert !g.on : "the 5th failure switches the guard off";
        pzbutter.horde.PkgGuardTest.run();
        System.out.println("[GuardedTest] ok");
    }
}
