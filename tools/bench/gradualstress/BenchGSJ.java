package pzbutter;

/** Micro-bench of the pure arithmetic the wrapper's single crossing runs. Inputs vary with i: constant args would be constant-folded. */
public class BenchGSJ {
    public static void main(String[] a) {
        int n = a.length > 0 ? Integer.parseInt(a[0]) : 200_000;
        String[] beds = { "floor", "badBed", "floorPillow", "averageBed" };
        double sink = 0;
        double[] bedNs = new double[7], noneNs = new double[7], chainNs = new double[7];
        for (int round = -15; round < 7; round++) {
            long t0 = System.nanoTime(), t1, t2;
            double acc = 0;
            for (int i = 0; i < n; i++) acc += GsStress.modifier(0.4 + (i & 7), 0.2, true, true, beds[i & 3], 1, 0, 2, 42);
            t1 = System.nanoTime();
            for (int i = 0; i < n; i++) acc += GsStress.modifier(0.4 + (i & 7), 0.2, true, false, null, 0, 0, 0, 0);
            t2 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                double d = GsStress.soundPart(0.5, 0.002 + (i & 7) * 1e-9, 1.5) + GsStress.bloodPart(2, 0.001, 1.6, 0.25, 1.5)
                    + GsStress.discomfortPart(3, 0.5, 1.2, 1.6, 0.25, 1.5)
                    - GsStress.decreasePart(1, 1.6, 0.25);
                acc += GsStress.clamp01(0.3 + d);
            }
            long t3 = System.nanoTime();
            sink += acc;
            if (round >= 0) { bedNs[round] = (t1 - t0) / (double) n; noneNs[round] = (t2 - t1) / (double) n; chainNs[round] = (t3 - t2) / (double) n; }
        }
        java.util.Arrays.sort(bedNs); java.util.Arrays.sort(noneNs); java.util.Arrays.sort(chainNs);
        System.out.printf("modifier asleep bed: median %.2f ns/call (min %.2f, max %.2f)%n", bedNs[3], bedNs[0], bedNs[6]);
        System.out.printf("modifier awake: median %.2f ns/call (min %.2f, max %.2f)%n", noneNs[3], noneNs[0], noneNs[6]);
        System.out.printf("full pure chain: median %.2f ns/call (min %.2f, max %.2f), sink=%s%n", chainNs[3], chainNs[0], chainNs[6], sink);
    }
}
