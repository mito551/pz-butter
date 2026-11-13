package pzbutter;

import java.util.Arrays;

/** Plan 24 Task 6 gate: the game's getECSClass walk against EcsFast.root. 10 warm-up rounds, 9 measured, median ns per call. */
public final class EcsBench {
    static final int CALLS = 50_000_000, WARM = 10, RUNS = 9;
    static Class<?> sink;

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] a) {
        Class<?> c = zombie.characters.component.FrameKeeperComponent.class;
        double[] stock = new double[RUNS], fast = new double[RUNS];
        for (int r = -WARM; r < RUNS; r++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < CALLS; i++) sink = zombie.characters.ecs.ECSComponent.getECSClass((Class) c);
            long t1 = System.nanoTime();
            for (int i = 0; i < CALLS; i++) sink = EcsFast.root(c);
            long t2 = System.nanoTime();
            if (r >= 0) { stock[r] = (t1 - t0) / (double) CALLS; fast[r] = (t2 - t1) / (double) CALLS; }
        }
        Arrays.sort(stock); Arrays.sort(fast);
        System.out.printf("getECSClass stock %.2f ns, EcsFast.root %.2f ns (median of %d)%n", stock[RUNS / 2], fast[RUNS / 2], RUNS);
    }
}
