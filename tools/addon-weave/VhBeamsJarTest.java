package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Map;

/** C-568 on the installed mod: its own car body, dropped, thrown against the ground and driven over it, moves exactly as with the mod's own loop. With an argument it also prints the time of both. */
final class VhBeamsJarTest {
    static final String P = "wt.immersive.structure.", N = P + "NodeBeamBody";

    static Field f(Class<?> c, String n) throws Exception { var f = c.getDeclaredField(n); f.setAccessible(true); return f; }

    /** One kind of the solver with one car. */
    static final class Side {
        final Class<?> body;
        final Object car, ground;
        final java.lang.invoke.MethodHandle step;
        final double[] position, velocity, lambda, rest;
        final boolean[] broken;

        Side(ClassLoader l, double height, double vx, double vy, double vz) throws Exception {
            body = l.loadClass(N);
            Class<?> world = l.loadClass(N + "$Environment");
            car = l.loadClass(P + "SuvStructure").getMethod("create", double.class).invoke(null, 1500.0);
            ground = Proxy.newProxyInstance(l, new Class<?>[] {world}, (p, m, a) -> {
                if (!m.getName().equals("project")) return m.getReturnType() == double.class ? (Object) 0.0 : m.getReturnType() == boolean.class ? (Object) false : null;
                return project((double[]) a[0], (int) a[1], (double) a[2], (double[]) a[3], (int) a[4]);
            });
            position = (double[]) f(body, "position").get(car); velocity = (double[]) f(body, "velocity").get(car); lambda = (double[]) f(body, "lambda").get(car);
            rest = (double[]) f(body, "rest").get(car); broken = (boolean[]) f(body, "broken").get(car);
            for (int i = 1; i < position.length; i += 3) position[i] += height;
            for (int i = 0; i < velocity.length; i += 3) { velocity[i] = vx; velocity[i + 1] = vy; velocity[i + 2] = vz; }
            step = MethodHandles.lookup().unreflect(body.getMethod("step", double.class, world)).bindTo(car).asType(MethodType.methodType(void.class, double.class, Object.class));
        }

        /** Flat ground with a wall ahead. */
        static boolean project(double[] p, int i, double r, double[] n, int j) {
            if (p[i + 1] < r) { p[i + 1] = r; n[j] = 0; n[j + 1] = 1; n[j + 2] = 0; return true; }
            if (p[i + 2] > 12 - r) { p[i + 2] = 12 - r; n[j] = 0; n[j + 1] = 0; n[j + 2] = -1; return true; }
            return false;
        }

        void step() throws Throwable { step.invokeExact(1 / 600.0, ground); }
    }

    static ClassLoader with(byte[] solve) { return new VhContactsJarTest.Own(solve == null ? Map.of() : Map.of(N, solve)); }

    public static void main(String[] a) throws Throwable {
        ClassLoader l = VhBeamsJarTest.class.getClassLoader();
        byte[] c = VhBeams.solve(VhContactsJarTest.read(N), l);
        assert c != null : Miss.take("left stock");
        assert ClassFile.of().verify(c).isEmpty();
        double[][] throwing = {{0.5, 0, 0, 0}, {1, 3, -6, 14}, {2, 0, -12, 25}, {0.3, 1, 0, 8}};   // height, speed x y z
        for (double[] t : throwing) {
            Side stock = new Side(with(null), t[0], t[1], t[2], t[3]), ours = new Side(with(c), t[0], t[1], t[2], t[3]);
            double[] at = stock.position.clone();
            for (int i = 0; i < 3000; i++) {
                if (i % 500 == 499) stock.broken[i / 7] = ours.broken[i / 7] = true;   // as a crash would
                stock.step(); ours.step();
                assert Arrays.equals(stock.position, ours.position) && Arrays.equals(stock.velocity, ours.velocity) && Arrays.equals(stock.lambda, ours.lambda)
                    && Arrays.equals(stock.rest, ours.rest) && Arrays.equals(stock.broken, ours.broken) : "another motion in step " + i;
            }
            assert !Arrays.equals(at, stock.position) : "nothing moved";
            for (double v : stock.position) assert Double.isFinite(v) : "the test car flew apart";
        }
        System.out.println("VhBeamsJarTest ok, beams " + new Side(with(null), 0, 0, 0, 0).broken.length);
        if (a.length == 0) return;
        Side stock = new Side(with(null), 0.5, 0, 0, 0), ours = new Side(with(c), 0.5, 0, 0, 0);
        for (int round = 0; round < 5; round++) for (Side x : new Side[] {stock, ours}) {
            long t = System.nanoTime();
            for (int i = 0; i < 4000; i++) x.step();
            System.out.printf("%s %.2f us a step%n", x == stock ? "mod " : "ours", (System.nanoTime() - t) / 4000e3);
        }
    }
}
