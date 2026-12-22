package pzbutter;

/** deadBodyFast: one stock pass per game minute, and every frame while a fake-dead corpse exists. */
public final class DeadBodyFastTest {
    public static void run() {
        DeadBodyFast.resetForTest();
        int passes = 0;
        for (int frame = 0; frame < 600; frame++) if (!DeadBodyFast.skip(100 + frame / 300, () -> false)) passes++;
        check(passes == 2, "one pass per game minute: " + passes);
        for (int frame = 0; frame < 10; frame++) check(!DeadBodyFast.skip(101, () -> true), "a fake-dead corpse keeps every frame");
        DeadBodyFast.resetForTest();
        System.out.println("DeadBodyFastTest ok");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
