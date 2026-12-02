import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;

/**
 * C-071: wt.atmospherics.world.Access.type(String) is Class.forName; atm.perf P8 caches it. Stock against woven (the real
 * ZombieBuddy weave, as WeaveTest does), ns per call over several rounds. Run: tools/bench/run.sh stock|woven
 */
public class TypeBench {
    static final String[] NAMES = { "java.lang.String", "java.util.ArrayList", "wt.atmospherics.world.Access", "java.util.HashMap" };

    public static void main(String[] a) throws Throwable {
        boolean woven = a[0].equals("woven");
        MethodHandle type = MethodHandles.lookup().findStatic(Class.forName("wt.atmospherics.world.Access"), "type",
                MethodType.methodType(Class.class, String.class));
        if (woven) {
            WeaveTest.weave();
            for (int i = 0; i < 5100; i++) { var c = (Class<?>) type.invokeExact(NAMES[i & 3]); }
            if (!atm.perf.TypeCache.WORLD.check.proven()) throw new AssertionError("cache not proven");
        }
        long sink = 0;
        for (int i = 0; i < 3_000_000; i++) sink += ((Class<?>) type.invokeExact(NAMES[i & 3])).hashCode();
        long[] raw = new long[7];
        for (int r = 0; r < raw.length; r++) {
            long t = System.nanoTime();
            for (int i = 0; i < 5_000_000; i++) sink += ((Class<?>) type.invokeExact(NAMES[i & 3])).hashCode();
            raw[r] = System.nanoTime() - t;
        }
        Arrays.sort(raw);
        System.out.printf("%s: median %.2f ns/call (min %.2f, max %.2f) sink=%d%n", a[0], raw[raw.length / 2] / 5e6, raw[0] / 5e6, raw[raw.length - 1] / 5e6, sink);
    }
}
