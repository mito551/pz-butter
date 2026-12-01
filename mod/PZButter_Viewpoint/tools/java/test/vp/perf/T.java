package vp.perf;

/** Test helpers: every add-on unit test asserts through these. */
public final class T {
    private T() {}

    public static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void near(double a, double b, double eps, String what) {
        if (Double.isNaN(a) || Double.isNaN(b) || Math.abs(a - b) > eps) throw new AssertionError(what + ": " + a + " not near " + b);
    }
}
