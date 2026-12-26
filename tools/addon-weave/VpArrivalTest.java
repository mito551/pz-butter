package pzbutter;

final class VpArrivalTest {
    private static float get(Object n) { return (float) VpPacing.numberValue.get(n); }

    public static void main(String[] args) throws Throwable {
        VpT.check(!VpArrival.jumped(0, 0, 40, 40) && VpArrival.jumped(0, 0, 60, 41) && VpArrival.jumped(500, 500, 0, 0), "a jump is more than 100 tiles (manhattan)");
        VpT.check(VpArrival.boosted(1_000_000, 5, 10) == VpArrival.BOOST_NS, "during the boost: at least 4 ms");
        VpT.check(VpArrival.boosted(9_000_000, 5, 10) == 9_000_000, "raise only: Viewpoint's larger value stays");
        VpT.check(VpArrival.boosted(1_000_000, 10, 10) == 1_000_000 && VpArrival.boosted(1_000_000, 11, 10) == 1_000_000, "after the boost: Viewpoint's own value");
        VpT.check(VpArrival.workers(16) == 4 && VpArrival.workers(12) == 4 && VpArrival.workers(8) == 3 && VpArrival.workers(6) == 2, "far threads by CPU threads");
        // the far numbers, on Viewpoint's own settings: raised inside FarWorld.update only, never lowered, a player's edit kept
        VpPacing.bind();
        for (VpArrival.Far f : VpArrival.FAR) f.gate.on = true;
        Object budget = VpPacing.number("viewpoint.far.FarWorld", "BUDGET"), shell = VpPacing.number("viewpoint.far.FarShell", "JOBS"), cell = VpPacing.number("viewpoint.far.FarWorld", "JOBS");
        float b0 = get(budget), s0 = get(shell), c0 = get(cell);
        VpArrival.farUntilNs = System.nanoTime() + 60_000_000_000L;
        VpArrival.onFarEnter();
        VpT.check(get(budget) == 3f && get(shell) == 8f && get(cell) == 8f, "raised: " + get(budget) + " " + get(shell) + " " + get(cell));
        VpArrival.onFarExit();
        VpT.check(get(budget) == b0 && get(shell) == s0 && get(cell) == c0, "put back");
        VpPacing.numberValue.set(budget, 5f);   // the player's own, larger value
        VpPacing.numberValue.set(cell, 3f);
        VpArrival.onFarEnter();
        VpT.check(get(budget) == 5f && get(cell) == 8f, "raise only");
        VpArrival.onFarExit();
        VpT.check(get(budget) == 5f && get(cell) == 3f, "the edit made in between is what comes back");
        VpArrival.farUntilNs = System.nanoTime() - 1;
        VpArrival.onFarEnter();
        VpT.check(get(shell) == s0 && get(cell) == 3f, "after 15 s: Viewpoint's own values");
        VpArrival.onFarExit();
        System.out.println("ArrivalTest ok");
    }
}
