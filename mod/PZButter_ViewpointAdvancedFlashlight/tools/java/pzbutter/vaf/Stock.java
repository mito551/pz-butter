package pzbutter.vaf;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * Reads the stock Viewpoint Advanced Flashlight (com.viewpointadvancedflashlight.AdvancedFlashlight) by reflection:
 * its mode, battery and the effective per-mode settings. Nothing here throws; on a failure it turns itself off and the
 * beam stays Viewpoint's own.
 */
final class Stock {
    private Stock() {}

    static final String CLASS = "com.viewpointadvancedflashlight.AdvancedFlashlight";

    private static boolean tried, ok;
    private static Field mode, battery, gunHeld, shaderHasDrag;
    private static Method effFor, bcfg, modeCount, frameProbe, applyConfig, ensureLua;

    private static Method method(Class<?> c, String name, Class<?>... args) throws Exception {
        Method m = c.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return m;
    }

    static synchronized boolean ready() {
        if (tried) return ok;
        tried = true;
        try {
            Class<?> c = Class.forName(CLASS, true, ClassLoader.getSystemClassLoader());
            mode = c.getField("mode");
            battery = c.getField("battery");
            gunHeld = c.getField("gunHeld");
            effFor = method(c, "effFor", int.class);
            bcfg = method(c, "bcfg", String.class, float.class);
            modeCount = method(c, "modeCount");
            frameProbe = method(c, "frameProbe", Object.class);
            applyConfig = method(c, "applyConfig", Object.class);
            ensureLua = method(c, "ensureLua");
            ok = true;
        } catch (Throwable t) {
            Log.once("stock", "stock Advanced Flashlight not readable, beams stay Viewpoint's own: " + t);
        }
        return ok;
    }

    static int mode() throws Exception { return mode.getInt(null); }
    static float battery() throws Exception { return battery.getFloat(null); }
    static boolean gunHeld() throws Exception { return gunHeld.getBoolean(null); }
    /** Whether the stock shader edit is in, the only thing that makes the stock mod read the look direction. */
    static boolean shaderHasDrag() throws Exception {
        if (shaderHasDrag == null) {
            Field f = mode.getDeclaringClass().getDeclaredField("shaderHasDrag");
            f.setAccessible(true);
            shaderHasDrag = f;
        }
        return shaderHasDrag.getBoolean(null);
    }
    static int modeCount() throws Exception { return (Integer) modeCount.invoke(null); }
    static float bcfg(String key, float def) throws Exception { return (Float) bcfg.invoke(null, key, def); }

    @SuppressWarnings("unchecked")
    static Map<String, Float> eff(int mode) throws Exception { return (Map<String, Float>) effFor.invoke(null, mode); }

    /** What the stock lights() does before its scene-field work: the camera probe, config load, Lua hookup. */
    static void prelude(Object frame) throws Exception {
        frameProbe.invoke(null, frame);
        applyConfig.invoke(null, frame);
        ensureLua.invoke(null);
    }
}
