import java.util.Arrays;

/**
 * Arch Task 8 gate: call-site guard (A) vs callee-entry guard, the GuardWeave shape (B), 4 static callees, guard on and off.
 * Run: java bench/pzbutter/GuardedBench.java   Prints median ns per round of 4 calls, per arm and state.
 */
public final class GuardedBench {
    static final class G { volatile boolean on; int fails; void fail(Throwable t) { fails++; } }
    static final G g1 = new G(), g2 = new G(), g3 = new G(), g4 = new G();
    static long sink;

    static void a1() { sink += 1; } static void a2() { sink += 2; } static void a3() { sink += 3; } static void a4() { sink += 4; }
    static void b1() { if (!g1.on) return; try { sink += 1; } catch (Throwable t) { g1.fail(t); } }
    static void b2() { if (!g2.on) return; try { sink += 2; } catch (Throwable t) { g2.fail(t); } }
    static void b3() { if (!g3.on) return; try { sink += 3; } catch (Throwable t) { g3.fail(t); } }
    static void b4() { if (!g4.on) return; try { sink += 4; } catch (Throwable t) { g4.fail(t); } }

    static void armA() {
        if (g1.on) try { a1(); } catch (Throwable t) { g1.fail(t); }
        if (g2.on) try { a2(); } catch (Throwable t) { g2.fail(t); }
        if (g3.on) try { a3(); } catch (Throwable t) { g3.fail(t); }
        if (g4.on) try { a4(); } catch (Throwable t) { g4.fail(t); }
    }
    static void armB() { b1(); b2(); b3(); b4(); }

    static double run(boolean b, int n) {
        long t0 = System.nanoTime();
        if (b) for (int i = 0; i < n; i++) armB(); else for (int i = 0; i < n; i++) armA();
        return (System.nanoTime() - t0) / (double) n;
    }

    public static void main(String[] a) {
        int n = 20_000_000;
        for (boolean on : new boolean[] {true, false}) {
            g1.on = g2.on = g3.on = g4.on = on;
            double[] ra = new double[7], rb = new double[7];
            for (int i = 0; i < 5; i++) { run(false, n); run(true, n); }
            for (int i = 0; i < 7; i++) { ra[i] = run(false, n); rb[i] = run(true, n); }
            Arrays.sort(ra); Arrays.sort(rb);
            System.out.printf("guard %-3s  A call-site %.3f ns   B callee-entry %.3f ns   B/A %.3f%n", on ? "on" : "off", ra[3], rb[3], rb[3] / ra[3]);
        }
        if (sink == 42) System.out.println();
    }
}
