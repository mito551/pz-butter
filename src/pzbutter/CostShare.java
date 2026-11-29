package pzbutter;

/**
 * luaZombieCostShare (Plan 34 L-COST): how much to stretch each throttled handler's interval so that together they fit the budget
 * with the smallest sum of stretches. For costs c_i at no stretch, minimise sum m_i with sum c_i / m_i <= budget and
 * 1 <= m_i <= max. The optimum is m_i = clamp(k * sqrt(c_i), 1, max) for the one k that spends the budget.
 */
final class CostShare {
    private CostShare() {}

    static double[] solve(double[] cost, double budget, double max) {
        double[] m = new double[cost.length];
        java.util.Arrays.fill(m, 1);
        if (spent(cost, 0, max) <= budget) return m;
        // what is spent falls as k grows, so k is found by halving the range it lies in; at hi every costly handler is at the maximum
        double lo = 0, hi = 0;
        for (double c : cost) if (c > 0) hi = Math.max(hi, max / Math.sqrt(c));
        if (spent(cost, hi, max) <= budget)
            for (int i = 0; i < 200; i++) {
                double mid = (lo + hi) / 2;
                if (spent(cost, mid, max) > budget) lo = mid;
                else hi = mid;
            }
        for (int i = 0; i < cost.length; i++) m[i] = at(cost[i], hi, max);
        return m;
    }

    private static double at(double cost, double k, double max) { return Math.max(1, Math.min(max, k * Math.sqrt(Math.max(0, cost)))); }

    private static double spent(double[] cost, double k, double max) {
        double s = 0;
        for (double c : cost) s += c / at(c, k, max);
        return s;
    }
}
