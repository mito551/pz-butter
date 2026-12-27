package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.lwjgl.opengl.GL20;

/**
 * Viewpoint Trauma asks the driver, for every model pass, which eye, view matrix and texture units Viewpoint has just given the shader, to give its own
 * uniforms the same. A threaded driver finishes all queued work first: 0.3 ms a frame once {@link VpGlShadow} answers the questions before it (2026-12-24).
 * Viewpoint keeps the last value it sent for each uniform, so the answer is there. A value it does not keep is asked for as before, and every
 * 256th answer is compared with the driver's: one difference (somebody else wrote the uniform) switches this off for the session.
 * Texture units are only kept with {@link VpGlProgramFast}. Render thread. Off: {@code overrides=-vp.uniformsKept}.
 */
public final class VpUniformsKept {
    private VpUniformsKept() {}

    static final String CLS = "zombiechunking/ChunkFrame", GL = "org/lwjgl/opengl/GL20";
    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "uniformsKept");

    /** Viewpoint's fields, read through its own class loader; null until the first question, or when this is another version. */
    record Viewpoint(MethodHandle all, MethodHandle passes, MethodHandle id, MethodHandle values, MethodHandle floats, MethodHandle ints) {
        static Viewpoint of(Class<?> program) throws ReflectiveOperationException {
            var l = MethodHandles.lookup();
            Class<?> uniforms = Class.forName("viewpoint.platform.Uniforms", false, program.getClassLoader());
            var f = new java.lang.reflect.Field[] {program.getDeclaredField("all"), program.getDeclaredField("passes"), program.getDeclaredField("id"), program.getDeclaredField("values"),
                uniforms.getDeclaredField("floats"), uniforms.getDeclaredField("ints")};
            for (var x : f) x.setAccessible(true);
            return new Viewpoint(l.unreflectGetter(f[0]).asType(MethodType.methodType(List.class)), l.unreflectGetter(f[1]).asType(MethodType.methodType(Map.class)),
                l.unreflectGetter(f[2]).asType(MethodType.methodType(int.class, Object.class)), l.unreflectGetter(f[3]).asType(MethodType.methodType(Object.class, Object.class)),
                l.unreflectGetter(f[4]).asType(MethodType.methodType(float[][].class, Object.class)), l.unreflectGetter(f[5]).asType(MethodType.methodType(Integer[].class, Object.class)));
        }
    }

    private static Viewpoint viewpoint;
    private static int asked;
    // Direct-mapped 64-slot cache + 1-slot last-program cache (shareUnits queries 3 uniforms per program back-to-back)
    private static int lastProg = -1;
    private static Object lastProgObj, lastVals;
    private static final int CACHE_MASK = 63;
    private static final int[] cacheId = new int[64];
    private static final Object[] cacheProg = new Object[64], cacheVals = new Object[64];
    static { WorldExit.join("modViewpoint", VpUniformsKept::clearCache); }

    /** What Viewpoint keeps for this shader program, or null. */
    private static Object values(int program) throws Throwable {
        Viewpoint vp = viewpoint;
        if (vp == null) vp = viewpoint = Viewpoint.of(Class.forName("viewpoint.platform.GlProgram", false, VpUniformsKept.class.getClassLoader()));
        if (program == lastProg && lastProgObj != null && (int) vp.id.invokeExact(lastProgObj) == program) return lastVals;
        int slot = program & CACHE_MASK;
        Object cp = cacheProg[slot];
        if (cacheId[slot] == program && cp != null && (int) vp.id.invokeExact(cp) == program) {
            Object v = cacheVals[slot];
            lastProg = program; lastProgObj = cp; lastVals = v;
            return v;
        }
        List<?> all = (List<?>) vp.all.invokeExact();
        for (int i = 0, n = all.size(); i < n; i++) {
            Object p = all.get(i);
            if ((int) vp.id.invokeExact(p) == program) {
                Object v = (Object) vp.values.invokeExact(p);
                cacheId[slot] = program; cacheProg[slot] = p; cacheVals[slot] = v;
                lastProg = program; lastProgObj = p; lastVals = v;
                return v;
            }
        }
        Map<?, ?> passes = (Map<?, ?>) vp.passes.invokeExact();
        for (Object p : (Collection<?>) passes.values()) {
            if ((int) vp.id.invokeExact(p) == program) {
                Object v = (Object) vp.values.invokeExact(p);
                cacheId[slot] = program; cacheProg[slot] = p; cacheVals[slot] = v;
                lastProg = program; lastProgObj = p; lastVals = v;
                return v;
            }
        }
        return null;
    }

    /** For glGetUniformfv. */
    public static void floats(int program, int location, float[] out) {
        float[] kept = null;
        try {
            Object v = gate.on && program > 0 && location >= 0 ? values(program) : null;
            if (v != null) {
                float[][] f = (float[][]) viewpoint.floats.invokeExact(v);
                kept = location < f.length ? f[location] : null;
            }
            if (kept != null && kept.length <= out.length && (++asked & 255) != 0) { System.arraycopy(kept, 0, out, 0, kept.length); return; }
        } catch (Throwable t) { gate.fail(t); kept = null; }
        driver.floats(program, location, out);
        if (kept != null) for (int i = 0; i < kept.length && i < out.length; i++) if (Float.compare(kept[i] + 0f, out[i] + 0f) != 0) { wrong("uniform " + location + " of program " + program); return; }
    }

    /** For glGetUniformi. */
    public static int integer(int program, int location) {
        Integer kept = null;
        try {
            Object v = gate.on && program > 0 && location >= 0 ? values(program) : null;
            if (v != null) {
                Integer[] n = (Integer[]) viewpoint.ints.invokeExact(v);
                kept = location < n.length ? n[location] : null;
            }
            if (kept != null && (++asked & 255) != 0) return kept;
        } catch (Throwable t) { gate.fail(t); kept = null; }
        int is = driver.integer(program, location);
        if (kept != null && kept != is) wrong("uniform " + location + " of program " + program);
        return is;
    }

    private static void wrong(String what) {
        gate.on = false;
        Log.say("PZ Butter Viewpoint: vp.uniformsKept off for this session: " + what + " is not what Viewpoint sent last");
    }

    /** The driver; tests swap it. */
    interface Driver {
        void floats(int program, int location, float[] out);
        int integer(int program, int location);
    }

    private static final Driver LWJGL = new Driver() {
        @Override public void floats(int program, int location, float[] out) { GL20.glGetUniformfv(program, location, out); }
        @Override public int integer(int program, int location) { return GL20.glGetUniformi(program, location); }
    };
    static Driver driver = LWJGL;

    static void viewpointForTest(Class<?> program) throws ReflectiveOperationException {
        viewpoint = Viewpoint.of(program);
        clearCache();
    }

    static void resetForTest() { driver = LWJGL; viewpoint = null; asked = 0; clearCache(); }

    private static void clearCache() {
        lastProg = -1; lastProgObj = null; lastVals = null;
        java.util.Arrays.fill(cacheId, 0);
        java.util.Arrays.fill(cacheProg, null);
        java.util.Arrays.fill(cacheVals, null);
    }

    /** shareUnits: its two glGetUniformfv and its glGetUniformi ask here. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var self = java.lang.constant.ClassDesc.of(VpUniformsKept.class.getName());
        Edit.Put floats = (cb, e, n) -> cb.invokestatic(self, "floats", ((java.lang.classfile.instruction.InvokeInstruction) e).typeSymbol());
        Edit.Put integer = (cb, e, n) -> cb.invokestatic(self, "integer", ((java.lang.classfile.instruction.InvokeInstruction) e).typeSymbol());
        return Edit.in(bytes, loader, CLS, "shareUnits", Edit.at(2, Edit.call(GL, "glGetUniformfv", "(II[F)V"), floats), Edit.at(1, Edit.call(GL, "glGetUniformi", "(II)I"), integer));
    }
}
