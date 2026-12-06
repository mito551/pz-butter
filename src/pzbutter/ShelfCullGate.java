package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import zombie.core.skinnedmodel.model.ModelMesh;

/**
 * Plan P1 (F2). While shelfcontents.Draw.draw runs, Viewpoint's ModelDraws.add drops a piece whose size over its distance is
 * under a threshold (a piece a fraction of a pixel wide). Held: -Dpzbutter.shelf.cull=<size/distance> (for example 0.004); unset = off.
 * The three calls Draw.draw makes after add (material, light, bounds) write into values[handle * 68 ...] only, so a dropped add
 * returns the next free slot without taking it: they write into unused space, and the next real add overwrites it. When the
 * arrays are full (no free slot) the add runs. Matrix m is the piece's camera-relative world matrix: translation = column 3,
 * size = length of column 0.
 */
public final class ShelfCullGate {
    private ShelfCullGate() {}

    public static final float THRESHOLD = Float.parseFloat(System.getProperty("pzbutter.shelf.cull", "0"));
    private static final ThreadLocal<boolean[]> inside = ThreadLocal.withInitial(() -> new boolean[1]);
    private static VarHandle count, meshes;
    private static boolean broken;
    public static long dropped, kept;

    public static void enter() { inside.get()[0] = true; }
    public static void exit() { inside.get()[0] = false; }

    /** True when the drop test says the piece is too small for its distance. */
    static boolean tooSmall(float threshold, float tx, float ty, float tz, float sx, float sy, float sz) {
        float d2 = tx * tx + ty * ty + tz * tz;
        return sx * sx + sy * sy + sz * sz < threshold * threshold * d2;
    }

    /** The slot to hand back when the add is dropped, or -1 to let it run. Never throws. */
    public static boolean tooSmallForTest(float t, float tx, float ty, float tz, float sx, float sy, float sz) { return tooSmall(t, tx, ty, tz, sx, sy, sz); }

    public static int drop(Object draws, org.joml.Matrix4f m) {
        if (!ShelfGateConfig.GATE.on || THRESHOLD <= 0 || broken || !inside.get()[0] || m == null) return -1;
        try {
            if (count == null) {
                Class<?> c = draws.getClass();
                var l = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
                meshes = l.findVarHandle(c, "meshes", ModelMesh[].class);
                count = l.findVarHandle(c, "count", int.class);
            }
            int n = (int) count.get(draws);
            if (n >= ((ModelMesh[]) meshes.get(draws)).length) return -1;
            if (!tooSmall(THRESHOLD, m.m30(), m.m31(), m.m32(), m.m00(), m.m01(), m.m02())) { kept++; return -1; }
            dropped++;
            return n;
        } catch (Throwable t) {
            broken = true;
            Log.say("shelf: cull off: " + t);
            return -1;
        }
    }
}
