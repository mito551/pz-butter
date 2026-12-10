package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** G2: release Viewpoint's idle 2D chunk framebuffers after a wait by VRAM tier, or at once under VRAM pressure. */
public final class VpFboRelease {
    static final AddonGate gate = Addons.vpGap("fboRelease");

    private static MethodHandle release;

    private VpFboRelease() {}

    public static void bind() throws ReflectiveOperationException {
        if (release != null) return;
        Class<?> c = AddonGate.cls("viewpoint.game.IsoChunkTextures");
        release = MethodHandles.privateLookupIn(c, MethodHandles.lookup())
            .findStatic(c, "release", MethodType.methodType(void.class));
    }

    /** Hook: IsoChunkTextures.update exit. Returns the MiB the caller should report (0 right after a release). */
    public static int onUpdate(boolean in3d, int ret) {
        if (!gate.on) return ret;
        try {
            if (stay.step(in3d, ret, System.currentTimeMillis(), VpTiers.vram(), VpTiers.Vram.pressure(System.currentTimeMillis()))) {
                bind();
                release.invokeExact();
                return 0;
            }
        } catch (Throwable t) {
            gate.fail(t);   // a failed release keeps the stay's latch: no retry this stay
        }
        return ret;
    }

    public static void reset() {
        try { stay.reset(); } catch (Throwable t) { gate.fail(t); }
    }

    static final Stay stay = new Stay();

    /** Per-run state: how long 3D has been idle, and whether this stay already released. */
    static final class Stay {
        private long anchorMs = -1;   // -1 = not anchored yet
        private boolean released;

        /** Pure: true when the caller must call release() now. */
        boolean step(boolean in3d, int mib, long nowMs, int vramTier, boolean pressure) {
            if (!in3d || mib <= 0) {   // leaving 3D or nothing held re-arms the wait
                anchorMs = -1;
                released = false;
                return false;
            }
            if (anchorMs < 0) anchorMs = nowMs;
            if (pressure) {
                released = true;
                return true;
            }
            if (released) return false;   // once per stay
            if (nowMs - anchorMs >= VpTiers.pick(vramTier, 5_000, 8_000, 10_000, 12_000, 15_000)) {
                released = true;
                return true;
            }
            return false;
        }

        void reset() {
            anchorMs = -1;
            released = false;
        }
    }
}
