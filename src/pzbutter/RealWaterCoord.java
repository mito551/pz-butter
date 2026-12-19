package pzbutter;

import java.lang.classfile.AccessFlags;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.function.Function;

/**
 * Real Water (Workshop 3832474484) coordination:
 * <ol>
 *   <li>Under parallel entity updates, {@code Patch_RwCollide} ({@code IsoGridSquare.testCollideAdjacent}) calls
 *       {@code RwWorld.ashore} (unsynchronized {@code WeakHashMap}, also iterated by {@code RwWorld.stand}) and
 *       {@code RwDepth.small} (unsynchronized {@code HashMap}). Both classes get {@code ACC_SYNCHRONIZED} on those static
 *       methods at first load. Nothing happens without Real Water; {@code overrides=-rw.sync} switches this off.</li>
 *   <li>Under {@code hordeBatch}, queued instanced draws bypass {@code Model.CharacterModelCameraBegin} ({@code RwBody.place})
 *       and {@code Shader.startCharacter} ({@code RwWet.draw}). Characters present in {@code RwBody.lowered} or
 *       {@code RwWet.shown} are routed to {@code RenderList.DrawImmediate}.</li>
 * </ol>
 */
public final class RealWaterCoord implements ClassFileTransformer {
    static final String RW_WORLD = "com/realwater/RwWorld";
    static final String RW_DEPTH = "com/realwater/RwDepth";

    static final Map<String, Map<String, String>> SYNC_TARGETS = Map.of(
        RW_WORLD, Map.of("ashore", "(Lzombie/characters/IsoZombie;)V", "stand", "(F)V"),
        RW_DEPTH, Map.of("small", "(Lzombie/iso/IsoCell;II)Z"));

    /** Premain, before any mod jar loads: changing ACC_SYNCHRONIZED requires first definition. */
    static void install(Instrumentation inst) {
        if (inst == null || !Settings.enabled || "false".equals(Settings.overrideValue("rw.sync"))) return;
        inst.addTransformer(new RealWaterCoord(), false);
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (redefining != null || name == null) return null;
        Map<String, String> methods = SYNC_TARGETS.get(name);
        if (methods == null) return null;
        try {
            byte[] out = synchronize(bytes, methods);
            if (out != null) Log.say("realWater: synchronized " + name + " (" + String.join(", ", methods.keySet()) + ")");
            return out;
        } catch (Throwable t) {
            Log.say("realWater: " + name + " left as it is: " + t);
            return null;
        }
    }

    /** Adds ACC_SYNCHRONIZED to matching methods; code untouched. Null if none matched. */
    static byte[] synchronize(byte[] bytes, Map<String, String> methods) {
        ClassFile cf = ClassFile.of();
        ClassModel m = cf.parse(bytes);
        int[] matched = {0};
        byte[] out = cf.transformClass(m, (cb, e) -> {
            if (e instanceof MethodModel mm && mm.methodType().equalsString(methods.getOrDefault(mm.methodName().stringValue(), ""))) {
                matched[0]++;
                cb.transformMethod(mm, (mb, me) -> {
                    if (me instanceof AccessFlags f) mb.withFlags(f.flagsMask() | ClassFile.ACC_SYNCHRONIZED);
                    else mb.with(me);
                });
            } else cb.with(e);
        });
        return matched[0] > 0 ? out : null;
    }

    // ---- hordeBatch submerged/wet immediate-draw gate ----

    private static String bodyClass = "com.realwater.RwBody";
    private static String wetClass = "com.realwater.RwWet";
    /** Extracts the character from a ModelSlotRenderData; tests swap it. */
    static Function<Object, Object> characterOf = s -> s instanceof zombie.core.skinnedmodel.model.ModelSlotRenderData ms ? ms.object : null;

    private static volatile boolean looked, present, failSafe;
    private static volatile Map<?, ?> lowered, shown;

    static void use(String body, String wet) {
        bodyClass = body;
        wetClass = wet;
        looked = false;
        present = false;
        failSafe = false;
        lowered = null;
        shown = null;
    }

    /** True when Real Water is active and this slot is lowered or its character is wet (must draw via DrawImmediate). Never throws. */
    public static boolean immediate(Object slot) {
        try {
            if (!looked) find();
            if (!present) return false;
            if (failSafe) return true;
            if (slot == null) return false;
            Map<?, ?> l = lowered;
            if (l != null && l.containsKey(slot)) return true;
            Map<?, ?> s = shown;
            if (s != null) {
                Object who = characterOf.apply(slot);
                if (who != null && s.containsKey(who)) return true;
            }
            return false;
        } catch (Throwable t) {
            return present;
        }
    }

    private static synchronized void find() {
        if (looked) return;
        try {
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            Class<?> bc = loadQuietly(bodyClass, cl);
            Class<?> wc = loadQuietly(wetClass, cl);
            if (bc == null && wc == null) return;
            present = true;
            Map<?, ?> l = bc == null ? null : readStaticMap(bc, "lowered");
            Map<?, ?> s = wc == null ? null : readStaticMap(wc, "shown");
            if (l == null || s == null) {
                failSafe = true;
                Log.say("realWater: submerged/wet maps not found in this version; routing queued characters to immediate draw");
            } else {
                lowered = l;
                shown = s;
                Log.say("realWater: submerged and wet characters bypass hordeBatch instancing");
            }
        } catch (Throwable t) {
            present = true;
            failSafe = true;
            Log.say("realWater: cannot read submerged/wet state (" + t + "); routing queued characters to immediate draw");
        } finally {
            looked = true;
        }
    }

    private static Class<?> loadQuietly(String name, ClassLoader cl) {
        if (name == null) return null;
        try { return Class.forName(name, false, cl); }
        catch (ClassNotFoundException | LinkageError absent) { return null; }
    }

    private static Map<?, ?> readStaticMap(Class<?> cls, String field) throws Exception {
        Field f = cls.getDeclaredField(field);
        f.setAccessible(true);
        Object v = f.get(null);
        return v instanceof Map<?, ?> m ? m : null;
    }
}
