package pzbutter;

import java.util.Arrays;
import java.util.Random;

/** C-568: the beams in another order give the same numbers, bit for bit, as one after the other. */
public final class VhBeamsTest {
    public static void run() {
        var r = new Random(5);
        for (int net = 0; net < 60; net++) {
            int nodes = 2 + r.nextInt(60), beams = 1 + r.nextInt(400);
            int[] a = new int[beams], b = new int[beams];
            double[] pos = new double[nodes * 3], im = new double[nodes], rest = new double[beams], stiff = new double[beams], lambda = new double[beams];
            boolean[] broken = new boolean[beams];
            for (int i = 0; i < pos.length; i++) pos[i] = r.nextDouble() * 4;
            for (int i = 0; i < nodes; i++) im[i] = r.nextInt(6) == 0 ? 0 : r.nextDouble();   // 0: held fast
            for (int i = 0; i < beams; i++) {
                a[i] = r.nextInt(nodes); b[i] = i % 17 == 0 ? a[i] : r.nextInt(nodes);   // now and then from a node to itself
                rest[i] = r.nextDouble() * 3; stiff[i] = 1e3 + r.nextDouble() * 1e6; broken[i] = r.nextInt(9) == 0;
            }
            double[] pos2 = pos.clone(), lambda2 = lambda.clone();
            double h2 = 1 / 600.0 / 600;
            for (int step = 0; step < 12; step++) {
                if (step == 4) stiff[r.nextInt(beams)] *= 0.5;
                if (step == 6) h2 *= 1.5;
                if (step == 8) a[r.nextInt(beams)] = r.nextInt(nodes);
                for (int sweep = 0; sweep < 7; sweep++) {
                    if (sweep == 3) broken[r.nextInt(beams)] = true;
                    int left = VhBeams.sweep(pos, a, b, im, rest, stiff, lambda, broken, beams, h2, sweep);
                    assert left == beams : "the mod's own loop would run as well";
                    plain(pos2, a, b, im, rest, stiff, lambda2, broken, beams, h2, sweep);
                    assert Arrays.equals(pos, pos2) && Arrays.equals(lambda, lambda2) : "another result, net " + net + " step " + step + " sweep " + sweep;
                }
            }
        }
        assert VhBeams.sweep(new double[3], new int[] {-1}, new int[] {0}, new double[1], new double[1], new double[1], new double[1], new boolean[1], 1, 1, 0) == 0 : "broken input: the mod's loop";
        VhBeams.clear();
        System.out.println("VhBeamsTest ok");
    }

    /** The mod's loop, NodeBeamBody.solveStep. */
    private static void plain(double[] p, int[] ea, int[] eb, double[] im, double[] rest, double[] stiff, double[] lambda, boolean[] broken, int beams, double h2, int sweep) {
        for (int n = 0; n < beams; n++) {
            int i = (sweep & 1) == 0 ? n : beams - 1 - n;
            if (broken[i]) continue;
            int na = ea[i], nb = eb[i], a = na * 3, b = nb * 3;
            double x = p[b] - p[a], y = p[b + 1] - p[a + 1], z = p[b + 2] - p[a + 2], len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1.0E-9) continue;
            double give = 1.0 / (stiff[i] * h2), w = im[na] + im[nb];
            if (w <= 0) continue;
            double push = (-(len - rest[i]) - give * lambda[i]) / (w + give);
            lambda[i] += push;
            double k = push / len, ka = im[na] * k, kb = im[nb] * k;
            p[a] -= x * ka; p[a + 1] -= y * ka; p[a + 2] -= z * ka;
            p[b] += x * kb; p[b + 1] += y * kb; p[b + 2] += z * kb;
        }
    }
}
