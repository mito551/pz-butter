package pzbutter;

import java.util.Random;

/** C-372: the filter leaves out only triangles that the mod's own box test refuses for every node of the panel (tools/addon-weave tests the real classes). */
public final class VhContactsTest {
    public static void run() {
        var r = new Random(372);
        int cars = 60, near = 0, all = 0;
        int[] tri = new int[3 * 90];
        for (int i = 0; i < tri.length; i++) tri[i] = r.nextInt(cars);
        for (int turn = 0; turn < 400; turn++) {
            int nodes = 1 + r.nextInt(16);
            double[] pos = cloud(r, nodes, 0.4, turn % 7 * 0.3), old = near(r, pos), radius = new double[nodes], cp = cloud(r, cars, 2, 0), co = near(r, cp);
            for (int i = 0; i < nodes; i++) radius[i] = r.nextDouble() * 0.08;
            VhContacts.begin(pos, old, radius, nodes, cp, co, tri);
            var kept = new java.util.BitSet();
            for (int i = VhContacts.next(0); i < tri.length; i = VhContacts.next(i + 3)) kept.set(i);
            for (int t = 0; t < tri.length; t += 3) {
                boolean hit = false;
                for (int n = 0; n < nodes; n++) hit |= touches(pos, old, n * 3, radius[n] + 0.025, cp, co, tri, t);
                assert !hit || kept.get(t) : "a triangle the mod would test was left out";
            }
            near += kept.cardinality(); all += tri.length / 3;
            assert VhContacts.next(3, null) == 3 : "without a panel every triangle";
            VhContacts.end();
            assert VhContacts.next(3) == 3 && VhContacts.next(3, "panel") == 3 : "over: every triangle";
        }
        assert near < all * 0.8 : "nothing left out: " + near + " of " + all;
        VhContacts.begin(new double[0], null, null, 5, new double[3], new double[3], tri);
        assert VhContacts.next(6) == 6 : "broken input: every triangle";
        for (int i = 0; i < 1_000_000; i++) {   // the same answer to "below r", and the same distance where it is
            double q = r.nextDouble() * 0.2, x = (r.nextDouble() - 0.5) * 0.6, z = i % 5 == 0 ? 0 : (r.nextDouble() - 0.5) * 0.6;
            if (i % 11 == 0) x = i % 2 == 0 ? q : Math.nextDown(q);
            double was = Math.hypot(x, z), is = VhContacts.hypot(x, z, q);
            assert was >= q == is >= q && (was >= q || was == is) : x + " " + z + " " + q;
        }
        System.out.println("VhContactsTest ok");
    }

    /** The mod's test, VehicleContacts.nodes: the node's box and the triangle's box, both over this step's movement. */
    private static boolean touches(double[] p, double[] o, int k, double r, double[] cp, double[] co, int[] tri, int t) {
        for (int a = 0; a < 3; a++) {
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (int c = 0; c < 3; c++) { int j = tri[t + c] * 3 + a; lo = Math.min(lo, Math.min(cp[j], co[j])); hi = Math.max(hi, Math.max(cp[j], co[j])); }
            if (Math.min(p[k + a], o[k + a]) > hi + r || Math.max(p[k + a], o[k + a]) < lo - r) return false;
        }
        return true;
    }

    private static double[] cloud(Random r, int n, double size, double off) {
        var v = new double[n * 3];
        for (int i = 0; i < v.length; i++) v[i] = off + (r.nextDouble() - 0.5) * size;
        return v;
    }

    private static double[] near(Random r, double[] p) {
        var v = p.clone();
        for (int i = 0; i < v.length; i++) v[i] += (r.nextDouble() - 0.5) * 0.05;
        return v;
    }
}
