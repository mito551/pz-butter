package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * A copy of a Viewpoint program's uniform value cache (`GlProgram.values`, a `Uniforms` with `float[][] floats` and
 * `Integer[] ints`): every value the program holds. Used only while C1 proves itself.
 */
public final class VhUniformState {
    private record Shape(Class<?> program, VarHandle values, VarHandle floats, VarHandle ints) {}
    private record Copy(float[][] floats, Integer[] ints) {}

    private static volatile Shape shape;

    private VhUniformState() {}

    /** The program's values now, or null when it has no such cache. */
    public static Object capture(Object program) {
        try {
            Shape s = shape;
            if (s == null || s.program != program.getClass()) shape = s = shape(program.getClass());
            Object u = s.values.get(program);
            if (u == null) return null;
            float[][] f = (float[][]) s.floats.get(u);
            Integer[] i = (Integer[]) s.ints.get(u);
            float[][] fc = f == null ? null : new float[f.length][];
            if (f != null) for (int k = 0; k < f.length; k++) fc[k] = f[k] == null ? null : f[k].clone();
            return new Copy(fc, i == null ? null : i.clone());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Shape shape(Class<?> pc) throws ReflectiveOperationException {
        java.lang.reflect.Field vf = pc.getDeclaredField("values");
        Class<?> uc = vf.getType();
        VarHandle values = MethodHandles.privateLookupIn(pc, MethodHandles.lookup()).unreflectVarHandle(vf);
        MethodHandles.Lookup ul = MethodHandles.privateLookupIn(uc, MethodHandles.lookup());
        return new Shape(pc, values, ul.findVarHandle(uc, "floats", float[][].class), ul.findVarHandle(uc, "ints", Integer[].class));
    }

    /** Equal values; trailing never-set slots (a grown array) do not count as a change. */
    public static boolean same(Object a, Object b) {
        if (!(a instanceof Copy x) || !(b instanceof Copy y)) return false;
        return Arrays.deepEquals(trim(x.floats), trim(y.floats)) && Arrays.equals(trim(x.ints), trim(y.ints));
    }

    private static <T> T[] trim(T[] a) {
        if (a == null) return null;
        int n = a.length;
        while (n > 0 && a[n - 1] == null) n--;
        return Arrays.copyOf(a, n);
    }
}
