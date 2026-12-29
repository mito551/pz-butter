package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import org.lwjgl.opengl.GL20;
import zombie.core.skinnedmodel.model.VertexBufferObject;

/**
 * blendAttribCache (audit R-07, FinishDraw half): after every skinned draw VertexBufferObject.FinishDraw scans the vertex format twice
 * (two lambda searches) for the blend weight and blend index attribute positions. With the key on the two positions are remembered per
 * format object and only the two glDisableVertexAttribArray calls run, with the same arguments. Render thread only.
 */
@On(Threads.Kind.ANY)
public final class BlendAttribCache {
    private BlendAttribCache() {}

    public static final Guard guard = new Guard("blendAttribCache");
    private static final LongAdder WORK = Work.counter("blendAttribCache");
    private static final WeakHashMap<Object, int[]> SLOTS = new WeakHashMap<>();
    // Render-thread identity cache: avoids WeakHashMap ReferenceQueue polling + hashing on every skinned draw (~3-5 formats exist).
    private static Object lastFmt;
    private static int lastW, lastI;
    private static final Object[] RING_FMT = new Object[8];
    private static final int[] RING_W = new int[8], RING_I = new int[8];
    private static int ringCount;

    private static final class H {
        static final VarHandle ELEMENTS = Game.field(VertexBufferObject.VertexFormat.class, "elements", VertexBufferObject.VertexElement[].class);
    }

    @Guarded("guard")
    public static void init() {
        if (H.ELEMENTS != null) guard.arm();
    }

    /** {blend weight index, blend index index}, -1 when absent: what PZArrayUtil.indexOf gives. */
    static int[] slots(VertexBufferObject.VertexElement[] els) {
        int[] r = {-1, -1};
        for (int i = 0; i < els.length; i++) {
            if (r[0] < 0 && els[i].type == VertexBufferObject.VertexType.BlendWeightArray) r[0] = i;
            if (r[1] < 0 && els[i].type == VertexBufferObject.VertexType.BlendIndexArray) r[1] = i;
        }
        return r;
    }

    private static int[] lookupSlow(Object format) {
        for (int i = 0, n = ringCount; i < n; i++) {
            if (RING_FMT[i] == format) {
                lastFmt = format; lastW = RING_W[i]; lastI = RING_I[i];
                return null;
            }
        }
        int[] s = SLOTS.get(format);
        if (s == null) SLOTS.put(format, s = slots((VertexBufferObject.VertexElement[]) H.ELEMENTS.get(format)));
        if (ringCount < RING_FMT.length) {
            int idx = ringCount++;
            RING_FMT[idx] = format; RING_W[idx] = s[0]; RING_I[idx] = s[1];
        }
        lastFmt = format; lastW = s[0]; lastI = s[1];
        return s;
    }

    /** True: the attributes were disabled here and the game method is skipped. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean finish(Object format, Object shader, boolean blendWeights) {
        if (!blendWeights || shader == null) return false;   // the game method does nothing then
        int w, idx;
        if (format == lastFmt) {
            w = lastW; idx = lastI;
        } else {
            lookupSlow(format);
            w = lastW; idx = lastI;
        }
        GL20.glDisableVertexAttribArray(w);
        GL20.glDisableVertexAttribArray(idx);
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.core.skinnedmodel.model.VertexBufferObject", methodName = "FinishDraw", strictMatch = true)
    @Uses({"blendAttribCache"})
    public static class Finish {
        // strictMatch: only the static (format, shader, blendWeights) overload, not the instance (shader, blendWeights) one that calls it
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) VertexBufferObject.VertexFormat format, @Patch.Argument(1) zombie.core.skinnedmodel.shader.Shader shader,
                                    @Patch.Argument(2) boolean blendWeights) {
            return BlendAttribCache.finish(format, shader, blendWeights);
        }
    }
}
