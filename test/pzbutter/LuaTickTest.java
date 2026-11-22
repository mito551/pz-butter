package pzbutter;

import java.util.Set;

final class LuaTickTest {
    static void run() {
        tickSpacesAtCap();
        tickNeverStale();
        tickCheapRunsEveryFrame();
        tickPinnedRunsEveryFrame();
        tickOffIsStock();
        tickResetsOnLuaReset();
        tickEventSlots();
        LuaTick.configure(0, Set.of(), 8, 0);   // leave it off for the later tests
    }

    static void tickSpacesAtCap() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);   // measured expensive
        int n = 0;
        for (long f = 1; f <= 240; f++) if (LuaTick.due(0, 0, f)) { n++; LuaTick.ran(0, 0, 1_000_000); }
        assert n == 60 : "every 4th frame at 240 fps / 60 Hz: " + n;
    }

    static void tickNeverStale() {
        LuaTick.configure(1, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);   // n would be 240; the cap is 8
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);
        long last = 0, worst = 0;
        for (long f = 1; f <= 200; f++) if (LuaTick.due(0, 0, f)) { worst = Math.max(worst, f - last); last = f; }
        assert worst <= 8 : "gap " + worst;
    }

    static void tickCheapRunsEveryFrame() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 5_000);   // 5 us < 20 us
        int n = 0;
        for (long f = 1; f <= 100; f++) if (LuaTick.due(0, 0, f)) { n++; LuaTick.ran(0, 0, 5_000); }
        assert n == 100 : "cheap every frame: " + n;
        for (long f = 0; f < 5; f++) assert LuaTick.due(0, 1, f) : "unmeasured handler runs every frame";
    }

    static void tickPinnedRunsEveryFrame() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.pin(0, 0, "reads input");
        LuaTick.ran(0, 0, 5_000_000);
        int n = 0;
        for (long f = 1; f <= 50; f++) if (LuaTick.due(0, 0, f)) n++;
        assert n == 50 : "pinned every frame: " + n;
    }

    static void tickOffIsStock() {
        LuaTick.configure(0, Set.of("OnTick"), 8, 20_000);
        assert !LuaTick.guard.on : "off";
        for (long f = 0; f < 20; f++) assert LuaTick.due(0, 0, f) : "hz 0 always due";
    }

    static void tickResetsOnLuaReset() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.pin(0, 0, "x");
        LuaTick.frameEnd(1_000_000_000L);
        LuaTick.reset();
        assert LuaTick.frame() == 0 : "frame back to 0";
        LuaTick.setFpsForTest(240);
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);
        int n = 0;
        for (long f = 1; f <= 8; f++) if (LuaTick.due(0, 0, f)) n++;
        assert n == 2 : "pin forgotten, spaced again: " + n;
    }

    static void tickEventSlots() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        class Ev { public final String name; Ev(String n) { name = n; } }
        Ev tick = new Ev("OnTick"), other = new Ev("OnKeyPressed");
        Object fn = new Object();
        LuaTick.eventEnter(other);
        assert !LuaTick.callEnter(fn) : "unlisted event runs";
        LuaTick.callExit(); LuaTick.eventExit();
        LuaTick.eventEnter(tick);
        assert !LuaTick.callEnter(fn) : "first call runs (unmeasured)";
        LuaTick.callExit(); LuaTick.eventExit();
    }
}
