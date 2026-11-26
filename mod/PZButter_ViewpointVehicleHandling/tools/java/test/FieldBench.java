import java.lang.reflect.Method;
import java.util.Arrays;
import vh.perf.FieldCache;

/** Microbenchmark for FieldCache.read: warm-up, then 9 runs per scenario, median ns per call. `build_jar.sh bench`. */
public class FieldBench {
    static class Batches { private Object draws = new Object(); }
    static class Base { private int count = 3; protected String id = "b"; }
    static class Body extends Base { private double mass = 2.5; private volatile long step = 9; private Object[] nodes = new Object[4]; private boolean live = true; }
    static class Frame { private static Object frame = new Object(); private static Object targets = new Object(); private static Boolean irisDrawn = false; private static float[] matrix = new float[16]; }

    static final int N = 2_000_000, RUNS = 9;
    static long sink;

    interface Reader { Object read(Object o, String n) throws Throwable; }

    public static void main(String[] args) throws Throwable {
        Method orig = Class.forName("wt.immersive.Access").getMethod("field", Object.class, String.class);
        Reader ours = FieldCache::read, theirs = (o, n) -> orig.invoke(null, o, n);
        Batches b = new Batches(); Body body = new Body();
        Object[][] alike = {{b, "draws"}};
        Object[][] mixed = {{body, "count"}, {body, "id"}, {body, "mass"}, {body, "step"}, {body, "nodes"}, {body, "live"}, {b, "draws"}, {body, "count"}};
        Object[][] statics = {{Frame.class, "irisDrawn"}, {Frame.class, "frame"}, {Frame.class, "targets"}, {Frame.class, "matrix"}};
        Object[][][] scen = {alike, mixed, statics};
        String[] names = {"alike", "mixed", "class-static"};
        for (int s = 0; s < scen.length; s++) {
            for (Object[] in : scen[s]) assert java.util.Objects.equals(ours.read(in[0], (String) in[1]), theirs.read(in[0], (String) in[1]));
            run(ours, scen[s], 3); // warm-up
            double[] t = new double[RUNS];
            for (int r = 0; r < RUNS; r++) t[r] = run(ours, scen[s], 1);
            Arrays.sort(t);
            run(theirs, scen[s], 1);
            double[] o = new double[3];
            for (int r = 0; r < 3; r++) o[r] = run(theirs, scen[s], 1);
            Arrays.sort(o);
            System.out.printf("%-13s ours median %.2f ns/call (min %.2f max %.2f)   original median %.2f ns/call%n", names[s], t[RUNS / 2], t[0], t[RUNS - 1], o[1]);
        }
        if (sink == 42) System.out.println();
    }

    static double run(Reader r, Object[][] in, int reps) throws Throwable {
        long t0 = System.nanoTime();
        int m = in.length;
        for (int k = 0; k < reps; k++)
            for (int i = 0; i < N; i++) { Object[] x = in[i % m]; sink += System.identityHashCode(r.read(x[0], (String) x[1])); }
        return (System.nanoTime() - t0) / (double) (reps * N);
    }
}
