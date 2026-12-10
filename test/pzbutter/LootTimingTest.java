package pzbutter;

final class LootTimingTest {
    static void run() throws Exception {
        LootTiming.resetForTest();
        Settings.load(SelfTest.write("enabled=true\n"));
        LootTiming.done(LootTiming.ROLL, System.nanoTime() - 5_000_000);
        check(LootTiming.line().equals("devLootTiming: join 0x 0 ms; square 0x 0 ms; roll 0x 0 ms; story 0x 0 ms;"), "off: nothing counted: " + LootTiming.line());
        LootTiming.resetForTest();
        Settings.load(SelfTest.write("enabled=true\ndevLootTiming=true\n"));
        LootTiming.done(LootTiming.ROLL, System.nanoTime() - 5_000_000);
        LootTiming.done(LootTiming.SQUARE, System.nanoTime() - 7_000_000);
        String l = LootTiming.line();
        check(l.contains("roll 1x ") && l.contains("square 1x ") && l.contains("join 0x "), "on: counted: " + l);
        LootTiming.resetForTest();
        Settings.load(SelfTest.write("enabled=true\n"));
        System.out.println("[test] LootTimingTest ok");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("devLootTiming: " + what); }
}
