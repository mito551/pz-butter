package pzbutter;

import java.util.List;

/** Plan 38 T17 (Ladder) and T23 (PressureLadder's order gate). */
final class LadderTest {
    private LadderTest() {}

    private static void rungs() {
        StringBuilder log = new StringBuilder();
        PressureLadder.clearRungsForTest();
        PressureLadder.rung("c", 30, () -> log.append("+c"), () -> log.append("-c"));
        PressureLadder.rung("a", 10, () -> log.append("+a"), () -> log.append("-a"));
        PressureLadder.rung("b", 20, () -> log.append("+b"), () -> log.append("-b"));
        Settings.load(SelfTest.write("enabled=true\n"));
        while (PressureLadder.lower()) { }
        assert log.toString().equals("+a+b+c") : "cheapest visible loss first: " + log;
        while (PressureLadder.raise()) { }
        assert log.toString().equals("+a+b+c-c-b-a") : "undone in reverse: " + log;
        log.setLength(0);
        Settings.load(SelfTest.write("enabled=true\nqualityMayLower=false\n"));
        assert !PressureLadder.lower() && log.length() == 0 : "qualityMayLower=false: no rung applies";
        PressureLadder.clearRungsForTest();
    }

    static void run() {
        Ladder l = new Ladder(new Ladder.Rules(3, 1.2, 0.8, 2, 2, 8), 0);
        assert l.step(1.5) == 1 && l.step(1.5) == 2 && l.step(1.5) == 2 : "down at once, stops at the last rung";
        assert l.step(1.0) == 2 && l.step(0.5) == 2 && l.step(0.5) == 1 : "up after two calm calls";
        assert l.step(0.5) == 1 && l.step(0.5) == 0;
        l.stepFailed();
        assert l.step(1.5) == 0 && l.step(1.5) == 1 : "a failed step makes the next one wait";

        var saved = PressureLadder.ORDER;
        int[] a = {0}, b = {0};
        try {
            PressureLadder.ORDER = List.of(new PressureLadder.Member("a", () -> true, () -> a[0], () -> 2),
                                           new PressureLadder.Member("b", () -> true, () -> b[0], () -> 1));
            Settings.load(SelfTest.write("enabled=true\noverrides=+pressureLadder\n"));
            PressureLadder.guard.arm();
            assert PressureLadder.mayDown("a") && !PressureLadder.mayDown("b") : "b waits until a is at its last rung";
            a[0] = 2;
            assert PressureLadder.mayDown("b");
            b[0] = 1;
            assert !PressureLadder.mayUp("a") && PressureLadder.mayUp("b") : "back up in reverse: b first";
            b[0] = 0;
            assert PressureLadder.mayUp("a");
            PressureLadder.ORDER = List.of(new PressureLadder.Member("a", () -> false, () -> 0, () -> 2),
                                           new PressureLadder.Member("b", () -> true, () -> 0, () -> 1));
            assert PressureLadder.mayDown("b") : "a governor that is not running does not block";
            PressureLadder.guard.on = false;
            a[0] = 0;
            PressureLadder.ORDER = List.of(new PressureLadder.Member("a", () -> true, () -> a[0], () -> 2),
                                           new PressureLadder.Member("b", () -> true, () -> 0, () -> 1));
            assert PressureLadder.mayDown("b") && PressureLadder.mayUp("a") : "off: every step allowed";
            rungs();
        } finally {
            PressureLadder.ORDER = saved;
            PressureLadder.clearRungsForTest();
            PressureLadder.guard.arm();
        }
        System.out.println("[LadderTest] ok");
    }
}
