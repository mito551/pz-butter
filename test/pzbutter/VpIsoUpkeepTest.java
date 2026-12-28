package pzbutter;

/** isoUpkeepRate: at 100 fps every fourth frame runs, a frame after a pause runs at once, and off means every frame. */
final class VpIsoUpkeepTest {
    private VpIsoUpkeepTest() {}

    static void run() {
        long t = System.nanoTime() + 1_000_000_000L;
        int ran = 0;
        for (int f = 0; f < 100; f++) if (!VpIsoUpkeep.skip(t + f * 10_000_000L)) ran++;
        assert ran == 25 : ran + " of 100 frames at 100 fps";
        assert !VpIsoUpkeep.skip(t + 5_000_000_000L) : "after a pause it runs at once";
        VpIsoUpkeep.gate.on = false;
        try { for (int f = 0; f < 3; f++) assert !VpIsoUpkeep.skip(t + 5_000_000_001L + f) : "off: every frame"; }
        finally { VpIsoUpkeep.gate.on = true; }
    }
}
