package pzbutter;

/** C9 luaZombieLod: the pure decisions (a real zombie needs the game's world). */
final class LuaZombieTest {
    private LuaZombieTest() {}

    static void run() {
        tierFunction();
        phasesSpreadEvenly();
        budgetStretchesRates();
        exemptFullRate();
        allOffSingleTrigger();
        nestedCallKeepsPending();
    }

    static void nestedCallKeepsPending() {
        LuaZombie.reset();
        LuaZombie.callEnter();      // the handler
        LuaZombie.markPending();
        LuaZombie.callEnter();      // Java called back into Lua inside it
        LuaZombie.callExit();
        assert LuaZombie.pending() : "the nested call's exit is not the handler's";
        LuaZombie.callExit();
        assert !LuaZombie.pending();
    }

    static void tierFunction() {
        assert LuaZombie.tier(5f, false, 12) == 0 && LuaZombie.tier(12f, true, 12) == 0 : "near wins over the screen";
        assert LuaZombie.tier(30f, true, 12) == 1 && LuaZombie.tier(30f, false, 12) == 2;
    }

    static void phasesSpreadEvenly() {
        int[] p = LuaZombie.periods(1, 60);
        assert p[0] == 1 && p[1] == 6 && p[2] == 15 : java.util.Arrays.toString(p);
        for (int tier = 1; tier <= 2; tier++) {
            int[] perFrame = new int[p[tier]];
            for (int z = 0; z < 600; z++) {
                int phase = ((z * 31 + 7) & 0x7fffffff) % p[tier];
                for (int f = 0; f < p[tier]; f++) if (LuaZombie.due(tier, phase, f, p)) perFrame[f]++;
            }
            for (int c : perFrame) assert c == 600 / p[tier] : "tier " + tier + " " + java.util.Arrays.toString(perFrame);
        }
        assert LuaZombie.due(0, 5, 3, p) : "tier 0 runs every frame";
    }

    static void budgetStretchesRates() {
        assert LuaZombie.scale(1, 1_000_000, 2_000_000, 10) == 1.0 : "under budget: no stretch";
        assert LuaZombie.scale(1, 8_000_000, 2_000_000, 10) == 4.0;
        assert LuaZombie.scale(1, 80_000_000, 2_000_000, 10) == 10.0 : "bounded";
        int[] p = LuaZombie.periods(4, 60);
        assert p[0] == 1 && p[1] == 24 && p[2] == 60 : "tier 2 is held at the 1 s max gap: " + java.util.Arrays.toString(p);
        assert LuaZombie.periods(1, 120)[1] == 12 : "periods follow the frame rate";
    }

    static void exemptFullRate() {
        var saved = LuaBudget.pathOf;
        try {
            LuaZombie.init();
            LuaBudget.pathOf = f -> "C:\\mods\\FullBookcases\\media\\lua\\x.lua|x.lua";
            assert LuaZombie.isExempt(new Object()) : "known mod folder";
            LuaBudget.pathOf = f -> "/mods/HopOverIt_ZombieTopple/media/lua/a.lua|a.lua";
            assert LuaZombie.isExempt(new Object());
            LuaBudget.pathOf = f -> "/mods/Other/media/lua/a.lua|a.lua";
            assert !LuaZombie.isExempt(new Object());
        } finally { LuaBudget.pathOf = saved; }
    }

    static void allOffSingleTrigger() {
        LuaZombie.on = false;
        assert !LuaZombie.skip(new Object(), new Object[] {"z"}) : "off: never skips";
    }
}
