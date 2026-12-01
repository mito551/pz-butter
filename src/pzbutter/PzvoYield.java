package pzbutter;

import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * texCompress beside PZViewpointOptimizer (docs/specs/PZViewpointOptimizer.md B1): it replaces TextureID.generateHwId for
 * large RGBA textures, so our worker's mips and BC3 blocks for those are thrown away. Its images are left alone.
 */
@On(Threads.Kind.ANY)
final class PzvoYield {
    private PzvoYield() {}

    private static final String[] EXCLUDED = {"font", ".fnt", "cursor", "mask", "lut", "noise", "fbo", "steamavatar", "/ui/", "/ui2/", "/ui_", "icon"};

    /** Test seam. */
    static BooleanSupplier active = PzvoYield::probe;

    private static volatile java.lang.reflect.Field atlasOn, compute;
    private static volatile boolean broken, said;

    /** The optimizer's own rule: both sides at least 512 and multiples of 4, flags 16 and 512 clear, a name that is not excluded. */
    static boolean takes(int w, int h, int flags, String name) {
        if (w < 512 || h < 512 || (w & 3) != 0 || (h & 3) != 0 || (flags & (16 | 512)) != 0 || name == null || name.isEmpty()) return false;
        String n = "/" + name.replace('\\', '/').toLowerCase(Locale.ROOT);
        for (String x : EXCLUDED) if (n.contains(x)) return false;
        return true;
    }

    /** True when this image should get no work from us. Never throws. */
    static boolean yields(int w, int h, int flags, String name) {
        try {
            if (!takes(w, h, flags, name) || !active.getAsBoolean()) return false;
            if (!said) { said = true; Log.say("texCompress: PZViewpointOptimizer compresses large textures; they are left to it"); }
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Its mod is active, its atlas compression is on and the GPU can run it. */
    private static boolean probe() {
        if (broken || !ThirdParty.active("PZViewpointOptimizer")) return false;
        try {
            if (atlasOn == null) {
                ClassLoader l = Thread.currentThread().getContextClassLoader();
                Class<?> config = Class.forName("pz.viewpoint.optimizer.OptimizerConfig", false, l);
                Class<?> gl = Class.forName("pz.viewpoint.optimizer.gpu.GlBackend", false, l);
                compute = gl.getField("computeSupported");
                atlasOn = config.getField("atlasCompressionEnabled");
            }
            return atlasOn.getBoolean(null) && compute.getBoolean(null);
        } catch (ClassNotFoundException e) {
            return false;   // its jar is not loaded yet: its patch is not live either
        } catch (Throwable t) {
            broken = true;
            Log.say("texCompress: cannot read PZViewpointOptimizer's settings, not yielding: " + t);
            return false;
        }
    }
}
