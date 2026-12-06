package pzbutter;

/** Test helpers: every add-on unit test asserts through these. */
final class VpT {
    private VpT() {}

    public static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void near(double a, double b, double eps, String what) {
        if (Double.isNaN(a) || Double.isNaN(b) || Math.abs(a - b) > eps) throw new AssertionError(what + ": " + a + " not near " + b);
    }
}
