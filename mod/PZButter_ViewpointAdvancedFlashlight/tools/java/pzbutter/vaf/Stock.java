package pzbutter.vaf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * Reads the stock Viewpoint Advanced Flashlight (com.viewpointadvancedflashlight.AdvancedFlashlight) via VarHandle / MethodHandle
 * (zero monitor lock, zero reflective Method.invoke / varargs boxing per frame). Nothing here throws; on failure it turns itself off.
 */
final class Stock {
    private Stock() {}

    static final String CLASS = "com.viewpointadvancedflashlight.AdvancedFlashlight";

    private static volatile boolean tried;
    private static boolean ok;
    private static Class<?> stockClass;
    private static VarHandle mode, battery, gunHeld, shaderHasDrag;
    private static MethodHandle effFor, bcfg, modeCount, frameProbe, applyConfig, ensureLua;

    private static MethodHandle unreflect(MethodHandles.Lookup lk, Class<?> c, String name, Class<?>... args) throws Exception {
        Method m = c.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return lk.unreflect(m);
    }

    private static VarHandle unreflectField(MethodHandles.Lookup lk, Class<?> c, String name, boolean declared) throws Exception {
        Field f = declared ? c.getDeclaredField(name) : c.getField(name);
        return MethodHandles.privateLookupIn(f.getDeclaringClass(), lk).unreflectVarHandle(f);   // a VarHandle ignores setAccessible
    }

    static boolean ready() {
        if (tried) return ok;
        return initReady();
    }

    private static synchronized boolean initReady() {
        if (tried) return ok;
        try {
            Class<?> c = Class.forName(CLASS, true, ClassLoader.getSystemClassLoader());
            stockClass = c;
            MethodHandles.Lookup lk = MethodHandles.lookup();
            mode = unreflectField(lk, c, "mode", false);
            battery = unreflectField(lk, c, "battery", false);
            gunHeld = unreflectField(lk, c, "gunHeld", false);
            effFor = unreflect(lk, c, "effFor", int.class).asType(MethodType.methodType(Map.class, int.class));
            bcfg = unreflect(lk, c, "bcfg", String.class, float.class).asType(MethodType.methodType(float.class, String.class, float.class));
            modeCount = unreflect(lk, c, "modeCount").asType(MethodType.methodType(int.class));
            frameProbe = unreflect(lk, c, "frameProbe", Object.class).asType(MethodType.methodType(void.class, Object.class));
            applyConfig = unreflect(lk, c, "applyConfig", Object.class).asType(MethodType.methodType(void.class, Object.class));
            ensureLua = unreflect(lk, c, "ensureLua").asType(MethodType.methodType(void.class));
            ok = true;
        } catch (Throwable t) {
            Log.once("stock", "stock Advanced Flashlight not readable, beams stay Viewpoint's own: " + t);
        }
        tried = true;
        return ok;
    }

    static int mode() { return (int) mode.get(); }
    static float battery() { return (float) battery.get(); }
    static boolean gunHeld() { return (boolean) gunHeld.get(); }

    /** Whether the stock shader edit is in, the only thing that makes the stock mod read the look direction. */
    static boolean shaderHasDrag() throws Exception {
        VarHandle h = shaderHasDrag;
        if (h == null) {
            h = unreflectField(MethodHandles.lookup(), stockClass, "shaderHasDrag", true);
            shaderHasDrag = h;
        }
        return (boolean) h.get();
    }

    static int modeCount() throws Throwable { return (int) modeCount.invokeExact(); }
    static float bcfg(String key, float def) throws Throwable { return (float) bcfg.invokeExact(key, def); }

    @SuppressWarnings("unchecked")
    static Map<String, Float> eff(int m) throws Throwable { return (Map<String, Float>) effFor.invokeExact(m); }

    /** What the stock lights() does before its scene-field work: the camera probe, config load, Lua hookup. */
    static void prelude(Object frame) throws Throwable {
        frameProbe.invokeExact(frame);
        applyConfig.invokeExact(frame);
        ensureLua.invokeExact();
    }
}
