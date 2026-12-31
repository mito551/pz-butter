package pzbutter;

/** Unit tests for G2: learned heavy-tick hold while driving. */
final class LuaHeavyTicksTest {
    private LuaHeavyTicksTest() {}

    static void run() {
        cadenceAndBudgetDecision();
        learningAndDowngrade();
        eligibilityAndSkipList();
        hysteresisAndOffWhenFastOrNotDriving();
        offIsNoOp();
        System.out.println("ok luaHeavyTicks");
    }

    static void cadenceAndBudgetDecision() {
        // Waited < cadence -> hold
        check(LuaHeavyTicks.decideHold(true, true, false, 40L, 80L, 0.0, 2.0), "waited < cadence holds");
        // Waited >= cadence and under budget -> run
        check(!LuaHeavyTicks.decideHold(true, true, false, 80L, 80L, 1.0, 2.0), "waited >= cadence within budget runs");
        // Budget exceeded and waited < 1.6*cadence (128 ms) -> hold
        check(LuaHeavyTicks.decideHold(true, true, false, 100L, 80L, 2.5, 2.0), "budget exceeded holds under hard cap");
        // Hard max wait (1.6 * cadence = 128 ms) -> run even over budget
        check(!LuaHeavyTicks.decideHold(true, true, false, 128L, 80L, 5.0, 2.0), "hard max wait prevents starvation");
        // LuaBudget rule wins -> heavy-tick does not double-hold
        check(!LuaHeavyTicks.decideHold(true, true, true, 10L, 80L, 5.0, 2.0), "LuaBudget rule takes precedence");
        // Server file cadence is 100 ms, client 80 ms
        check(LuaHeavyTicks.cadenceMs(false) == 80L && LuaHeavyTicks.cadenceMs(true) == 100L, "cadence 80/100 ms");
    }

    static void learningAndDowngrade() {
        LuaHeavyTicks.resetForTest();
        try {
            var e = new LuaHeavyTicks.Entry("/mods/heavy/media/lua/client/foo.lua", true, false);
            for (int i = 0; i < 14; i++) LuaHeavyTicks.learn(e, 800_000L);
            check(!e.heavy && LuaHeavyTicks.heavyCount == 0, "not heavy before 15 runs");
            LuaHeavyTicks.learn(e, 800_000L);
            check(e.heavy && LuaHeavyTicks.heavyCount == 1, "heavy after 15 runs >= 0.5 ms");
            // Drop below 60% of 0.5 ms (0.3 ms) -> stop being heavy
            for (int i = 0; i < 40; i++) LuaHeavyTicks.learn(e, 50_000L);
            check(!e.heavy && LuaHeavyTicks.heavyCount == 0, "downgrades below 60% threshold");
        } finally {
            LuaHeavyTicks.resetForTest();
        }
    }

    static void eligibilityAndSkipList() {
        String[] user = LuaHeavyTicks.parseSkipMods("MyCarMod,  CoolHud ");
        check(user.length == 2 && "mycarmod".equals(user[0]) && "coolhud".equals(user[1]), "parseSkipMods trims and lowercases");
        // Vanilla path untouched
        check(!LuaHeavyTicks.eligible("OnTick", "media/lua/client/ISUI/ISPanel.lua", user), "vanilla path excluded");
        // Non-tick event untouched
        check(!LuaHeavyTicks.eligible("OnPlayerUpdate", "/mods/SomeMod/42/media/lua/client/a.lua", user), "non-tick excluded");
        // Fixed exemptions untouched
        check(!LuaHeavyTicks.eligible("OnTick", "/mods/damnlib/42/media/lua/client/x.lua", user), "damnlib pinned");
        check(!LuaHeavyTicks.eligible("OnTick", "/mods/DriveFlow/42/media/lua/shared/00_DriveFlow.lua", user), "driveflow pinned");
        // User skip list untouched
        check(!LuaHeavyTicks.eligible("OnTick", "/mods/MyCarMod/42/media/lua/client/x.lua", user), "user skip excluded");
        // Ordinary mod OnTick/OnTickEvenPaused eligible
        check(LuaHeavyTicks.eligible("OnTick", "/mods/SomeMod/42/media/lua/client/x.lua", user), "mod OnTick eligible");
        check(LuaHeavyTicks.eligible("OnTickEvenPaused", "/mods/SomeMod/42/media/lua/server/x.lua", user), "mod OnTickEvenPaused eligible");
    }

    static void hysteresisAndOffWhenFastOrNotDriving() {
        LuaHeavyTicks.resetForTest();
        try {
            // Fast frames while driving -> off
            for (int i = 0; i < 20; i++) LuaHeavyTicks.updateGate(10.0, true, 15.0);
            check(!LuaHeavyTicks.active, "off on fast frames");
            // Slow frames while NOT driving -> off
            for (int i = 0; i < 30; i++) LuaHeavyTicks.updateGate(25.0, false, 15.0);
            check(!LuaHeavyTicks.active, "off when not driving");
            // Slow frames while driving -> engages > 15 ms
            for (int i = 0; i < 30; i++) LuaHeavyTicks.updateGate(20.0, true, 15.0);
            check(LuaHeavyTicks.active, "engages > 15 ms while driving");
            // 14 ms stays active (between 13 ms release and 15 ms engage)
            for (int i = 0; i < 25; i++) LuaHeavyTicks.updateGate(14.0, true, 15.0);
            check(LuaHeavyTicks.active, "hysteresis holds above 13 ms");
            // 10 ms releases below 13 ms
            for (int i = 0; i < 30; i++) LuaHeavyTicks.updateGate(10.0, true, 15.0);
            check(!LuaHeavyTicks.active, "releases below 13 ms");
        } finally {
            LuaHeavyTicks.resetForTest();
        }
    }

    static void offIsNoOp() {
        LuaHeavyTicks.resetForTest();
        check(!LuaHeavyTicks.shouldSkip(new Object()), "feature off is a no-op");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
