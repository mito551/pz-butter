package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.core.skinnedmodel.model.ModelMesh;

/** ShelfContents3D mod patch: check-gate dirty backstop (P2/F4) and tiny-piece draw cull (P1/F2). */
@Uses({"modShelfContents3D"})
@On(Threads.Kind.ANY)
public final class ShelfPatches {
    private ShelfPatches() {}

    static final AddonGate GATE = new AddonGate(Addons.SHELF, "shelf");

    /**
     * Plan P2 (F4): shelfcontents.Tracker.check hashes every item of every tracked container four times a second. It now runs only
     * after a scan (new shelves), after a container changed, or when 2 s have passed since it last ran.
     */
    static final long BACKSTOP_NS = 2_000_000_000L;
    static java.util.function.LongSupplier clock = System::nanoTime;
    private static volatile boolean dirty = true;
    private static long ranAt;
    public static long ran, skipped;

    /** A container changed, or a scan is about to rebuild the list. */
    @LuaMethod(name = "pzbShelfDirty", global = true)
    public static void mark() { dirty = true; }

    /** Tracker.check's entry: true skips this call. */
    public static boolean skipCheck() {
        try { return skipCheckNow(); }
        catch (Throwable t) { Log.say("shelf: check gate failed: " + t); return false; }
    }

    private static boolean skipCheckNow() {
        if (!GATE.on) return false;
        long now = clock.getAsLong();
        if (!dirty && now - ranAt < BACKSTOP_NS) {
            skipped++;
            return true;
        }
        dirty = false;
        ranAt = now;
        ran++;
        return false;
    }

    /**
     * Plan P1 (F2): while shelfcontents.Draw.draw runs, drop tiny ModelDraws.add pieces under a size/distance threshold.
     * Held: -Dpzbutter.shelf.cull=<size/distance>; unset = off.
     */
    public static final float CULL_THRESHOLD = Float.parseFloat(System.getProperty("pzbutter.shelf.cull", "0"));
    private static final ThreadLocal<boolean[]> insideDraw = ThreadLocal.withInitial(() -> new boolean[1]);
    private static VarHandle count, meshes;
    private static boolean cullBroken;
    public static long dropped, kept;

    public static void enterDraw() { if (CULL_THRESHOLD > 0f) insideDraw.get()[0] = true; }
    public static void exitDraw() { if (CULL_THRESHOLD > 0f) insideDraw.get()[0] = false; }

    static boolean tooSmall(float threshold, float tx, float ty, float tz, float sx, float sy, float sz) {
        float d2 = tx * tx + ty * ty + tz * tz;
        return sx * sx + sy * sy + sz * sz < threshold * threshold * d2;
    }

    public static int drop(Object draws, org.joml.Matrix4f m) {
        if (!GATE.on || CULL_THRESHOLD <= 0 || cullBroken || !insideDraw.get()[0] || m == null) return -1;
        try {
            if (count == null) {
                Class<?> c = draws.getClass();
                var l = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
                meshes = l.findVarHandle(c, "meshes", ModelMesh[].class);
                count = l.findVarHandle(c, "count", int.class);
            }
            int n = (int) count.get(draws);
            if (n >= ((ModelMesh[]) meshes.get(draws)).length) return -1;
            if (!tooSmall(CULL_THRESHOLD, m.m30(), m.m31(), m.m32(), m.m00(), m.m01(), m.m02())) { kept++; return -1; }
            dropped++;
            return n;
        } catch (Throwable t) {
            cullBroken = true;
            Log.say("shelf: cull off: " + t);
            return -1;
        }
    }

    @Patch(className = "shelfcontents.Tracker", methodName = "check")
    public static class AddonCheck {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return skipCheck(); }
    }

    /** scan ends by calling check to lay out what it found: that call must run. */
    @Patch(className = "shelfcontents.Tracker", methodName = "scan")
    public static class Scan {
        @Patch.OnEnter
        public static void enter() { mark(); }
    }

    /* P1: the flag that says Draw.draw is running; the drop itself is on ModelDraws.add. Both held with -Dpzbutter.shelf.cull. */
    @Patch(className = "shelfcontents.Draw", methodName = "draw")
    public static class DrawFlag {
        @Patch.OnEnter
        public static void enter() { enterDraw(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { exitDraw(); }
    }

    @Patch(className = "viewpoint.render.ModelDraws", methodName = "add")
    public static class DrawAdd {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(3) org.joml.Matrix4f m, @Patch.Local("slot") int slot) {
            if (CULL_THRESHOLD <= 0f) { slot = -1; return false; }
            slot = drop(self, m);
            return slot >= 0;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret, @Patch.Local("slot") int slot) {
            if (CULL_THRESHOLD > 0f && slot >= 0) ret = slot;
        }
    }
}
