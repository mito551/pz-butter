package pzbutter;

/** luaZombieCostShare: the multipliers keep the budget and no grid of other multipliers does it with a smaller sum. */
final class CostShareTest {
    static void run() {
        check(java.util.Arrays.equals(CostShare.solve(new double[] {100, 300}, 1000, 10), new double[] {1, 1}), "under budget: no stretch");
        double[] two = CostShare.solve(new double[] {400, 1600}, 1000, 10);
        check(Math.abs(two[0] - 1.2) < 1e-9 && Math.abs(two[1] - 2.4) < 1e-9, "intervals grow with the square root of cost: " + two[0] + " " + two[1]);
        double[] full = CostShare.solve(new double[] {50_000, 90_000}, 100, 10);
        check(full[0] == 10 && full[1] == 10, "a budget nothing can meet: every handler at the longest interval");
        double[] none = CostShare.solve(new double[] {0, 5000}, 1000, 10);
        check(none[0] == 1 && Math.abs(none[1] - 5) < 1e-9 && CostShare.solve(new double[0], 1, 10).length == 0, "a free handler keeps its rate");
        optimalAgainstBruteForce();
        handlersGetTheirOwnPeriods();
    }

    private static void handlersGetTheirOwnPeriods() {
        var cheap = new LuaZombie.H();
        var dear = new LuaZombie.H();
        var idle = new LuaZombie.H();
        cheap.windowNs = 10 * 400_000L;
        dear.windowNs = 10 * 1_600_000L;
        LuaZombie.share(java.util.List.of(cheap, dear, idle), 10, 1_000_000L, 60);
        check(Math.abs(cheap.stretch - 1.2) < 1e-6 && Math.abs(dear.stretch - 2.4) < 1e-6, "stretches: " + cheap.stretch + " " + dear.stretch);
        check(idle.periods == null && dear.periods[2] > cheap.periods[2] && cheap.periods[0] == 1, "own periods; tier 0 never stretched");
        // the next window measures them stretched; the estimate of the unstretched cost stays
        cheap.windowNs = Math.round(10 * 400_000 / 1.2);
        dear.windowNs = Math.round(10 * 1_600_000 / 2.4);
        LuaZombie.share(java.util.List.of(cheap, dear, idle), 10, 1_000_000L, 60);
        check(Math.abs(dear.stretch - 2.4) < 1e-3, "steady: " + dear.stretch);
    }

    private static void optimalAgainstBruteForce() {
        java.util.Random r = new java.util.Random(9);
        double max = 6, step = 0.05;
        for (int round = 0; round < 60; round++) {
            double[] c = new double[3];
            for (int i = 0; i < 3; i++) c[i] = 10 + r.nextInt(2000);
            double budget = 100 + r.nextInt(3000);
            double[] m = CostShare.solve(c, budget, max);
            double cost = 0, sum = 0;
            for (int i = 0; i < 3; i++) { cost += c[i] / m[i]; sum += m[i]; check(m[i] >= 1 && m[i] <= max, "bounds"); }
            boolean feasible = c[0] / max + c[1] / max + c[2] / max <= budget;
            if (!feasible) continue;
            check(cost <= budget * (1 + 1e-9), "within budget: " + cost + " " + budget);
            for (double a = 1; a <= max + 1e-9; a += step)
                for (double b = 1; b <= max + 1e-9; b += step) {
                    double left = budget - c[0] / a - c[1] / b;
                    if (left <= 0) continue;
                    double third = Math.max(1, c[2] / left);
                    if (third <= max) check(sum <= a + b + third + 1e-6, "round " + round + ": " + sum + " beaten by " + (a + b + third));
                }
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("CostShareTest: " + what); }
}
