package pzbutter.vaf;

import me.zed_0xff.zombie_buddy.Patch;
import viewpoint.render.TorchBeam;

/**
 * Viewpoint 0.1.7 has its own flashlight beam (viewpoint.render.TorchBeams.of builds it for the held light) and removed
 * the scene fields and shader anchors the stock Advanced Flashlight wrote to. So: the stock mod's scene work and shader
 * edits are switched off, and its mode and battery drive Viewpoint's beam instead.
 */
public final class Patches {
    private Patches() {}

    private static boolean enabled = true;
    private static int lastKey = -1;
    // Steady-state memo: avoids 4 HashMap lookups + acos + 2 sqrt + TorchBeam allocation when mode/config/battery/input beam are unchanged.
    private static java.util.Map<String, Float> cachedEff;
    private static float cCos, cRange, cStrength, cHot;
    private static Tune.Mode cachedMode;
    private static TorchBeam cachedIn, cachedOut;
    private static Tune.Mode cachedOutMode;
    private static float cachedBright = Float.NaN;

    /** The held flashlight's beam, as Viewpoint built it; this returns the beam of the current Advanced Flashlight mode. */
    public static TorchBeam beam(String type, TorchBeam b) {
        if (!enabled || b == null || !Stock.ready()) return b;
        try {
            if (Stock.gunHeld() || Stock.modeCount() <= 1) return b;
            int mode = Stock.mode();
            java.util.Map<String, Float> eff = Stock.eff(mode == 3 ? 1 : mode);
            Tune.Mode m;
            float cos = Tune.get(eff, "spot.flashCos", 0.9f);
            float range = Tune.get(eff, "spot.flashRange", 80f);
            float strength = Tune.get(eff, "spot.flashStrength", 3.5f);
            float hot = Tune.get(eff, "flashHot", 0.1f);
            if (eff == cachedEff && cachedMode != null && cos == cCos && range == cRange && strength == cStrength && hot == cHot) {
                m = cachedMode;
            } else {
                m = Tune.mode(eff);
                cachedEff = eff; cCos = cos; cRange = range; cStrength = strength; cHot = hot; cachedMode = m;
            }
            float bright = Stock.bcfg("batteryEnabled", 1f) < 0.5f ? 1f
                : Tune.battery(Stock.battery(), Stock.bcfg("batteryDimAt20", 0.65f), Stock.bcfg("batteryEmptyBrightness", 0.5f));
            if (mode == 3) bright *= Tune.strobe(System.nanoTime());
            TorchBeam out;
            if (b == cachedIn && m == cachedOutMode && bright == cachedBright && cachedOut != null) {
                out = cachedOut;
            } else {
                out = Tune.apply(b, m, bright);
                cachedIn = b; cachedOutMode = m; cachedBright = bright; cachedOut = out;
            }
            // one line per change of mode or battery step (strobe flickers every frame: logged by mode only)
            int key = mode * 1000 + (mode == 3 ? 0 : Math.round(bright * 20f));
            if (key != lastKey) {
                lastKey = key;
                Log.info(String.format("beam %s mode %d: edge %.1f deg reach %.1f -> %.1f intensity %.2f -> %.2f brightness %.2f",
                    type, mode, m.edgeDeg(), b.reach(), out.reach(), b.intensity(), out.intensity(), bright));
            }
            return out;
        } catch (Throwable t) {
            enabled = false;
            Log.info("mode tuning off after: " + t);
            return b;
        }
    }

    /** True when the stock lights() is replaced (its prelude has run). Public: patch code is inlined into the target class. */
    public static boolean lights(Object frame) {
        if (!Stock.ready()) return false;
        try {
            Stock.prelude(frame);
        } catch (Throwable t) {
            Log.once("prelude", "stock lights prelude failed: " + t);
        }
        Look.frame();
        return true;
    }

    /** Where tuning writes to fields Viewpoint 0.1.7 no longer has go. Public: patch code is inlined into the target class. */
    public static float sink;

    private static final java.lang.reflect.Field SINK_FIELD = initSink();
    private static final java.util.Set<String> MISSING_SF = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> MISSING_TF = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static java.lang.reflect.Field initSink() {
        try { return Patches.class.getField("sink"); } catch (Throwable t) { return null; }
    }

    /** Public: patch code is inlined into the target class. */
    public static java.lang.reflect.Field sinkField() { return SINK_FIELD; }

    private static String key(Class<?> c, String name) { return (c == null ? "" : c.getName()) + "#" + name; }

    /** Public: patch code is inlined into the target class. */
    public static boolean isMissingSf(Object obj, String name) {
        return SINK_FIELD != null && obj != null && name != null && MISSING_SF.contains(key(obj.getClass(), name));
    }

    /** Public: patch code is inlined into the target class. */
    public static boolean isMissingTf(Class<?> cls, String name) {
        return SINK_FIELD != null && cls != null && name != null && MISSING_TF.contains(key(cls, name));
    }

    /**
     * The stock applyConfig writes each tuning key to a Viewpoint field; for a field 0.1.7 removed (flashCos, flashStrength,
     * flashRange, flashHot, flashIntensity) the lookup throws, and the stock mod then deletes that key from its config, so
     * effFor, which beam() reads, loses the per-mode cone, reach and strength. A missing field answers with the sink instead.
     */
    public static java.lang.reflect.Field missing(String name) {
        Log.once("sink-" + name, "tuning key " + name + ": Viewpoint has no such field any more, kept for the beam modes");
        return SINK_FIELD;
    }

    /** Public: patch code is inlined into the target class. */
    public static java.lang.reflect.Field missingSf(Object obj, String name) {
        if (obj != null && name != null) MISSING_SF.add(key(obj.getClass(), name));
        return missing(name);
    }

    /** Public: patch code is inlined into the target class. */
    public static java.lang.reflect.Field missingTf(Class<?> cls, String name) {
        if (cls != null && name != null) MISSING_TF.add(key(cls, name));
        return missing(name);
    }

    @Patch(className = Stock.CLASS, methodName = "sf")
    public static class SpotField {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object obj, @Patch.Argument(1) String name, @Patch.Local("s") boolean s) {
            s = isMissingSf(obj, name);
            return s;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("s") boolean s, @Patch.Argument(0) Object obj, @Patch.Argument(1) String name,
                                @Patch.Thrown(readOnly = false) Throwable thrown,
                                @Patch.Return(readOnly = false) java.lang.reflect.Field ret) {
            if (s) { ret = sinkField(); return; }
            if (thrown instanceof NoSuchFieldException) {
                java.lang.reflect.Field f = missingSf(obj, name);
                if (f != null) { ret = f; thrown = null; }
            }
        }
    }

    @Patch(className = Stock.CLASS, methodName = "tf")
    public static class StaticField {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Class<?> cls, @Patch.Argument(1) String name, @Patch.Local("s") boolean s) {
            s = isMissingTf(cls, name);
            return s;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("s") boolean s, @Patch.Argument(0) Class<?> cls, @Patch.Argument(1) String name,
                                @Patch.Thrown(readOnly = false) Throwable thrown,
                                @Patch.Return(readOnly = false) java.lang.reflect.Field ret) {
            if (s) { ret = sinkField(); return; }
            if (thrown instanceof NoSuchFieldException) {
                java.lang.reflect.Field f = missingTf(cls, name);
                if (f != null) { ret = f; thrown = null; }
            }
        }
    }

    @Patch(className = "viewpoint.render.TorchBeams", methodName = "of")
    public static class Of {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) String type, @Patch.Return(readOnly = false) TorchBeam ret) {
            ret = beam(type, ret);
        }
    }

    /** The stock per-frame hook: keep its camera probe, config load and Lua hookup, drop the scene-field and diagnostics part. */
    @Patch(className = Stock.CLASS, methodName = "lights")
    public static class Lights {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object frame) { return lights(frame); }
    }

    /** The stock shader edits: their anchors are gone in 0.1.7 and the falloff one would change ordinary lamps. */
    @Patch(className = Stock.CLASS, methodName = "tuneShader")
    public static class Shader {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return true; }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(1) String text, @Patch.Return(readOnly = false) String ret) {
            ret = text;
        }
    }
}
