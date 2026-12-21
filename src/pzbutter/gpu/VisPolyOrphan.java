package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import org.lwjgl.opengl.GL15;

/**
 * visPolyOrphan (audit R-10): the visibility polygon's draw rewrites the same 60 KB vertex buffer with glBufferSubData every frame
 * while the GPU may still be reading last frame's contents from it, so the driver waits. The buffer is orphaned first (glBufferData
 * with the same size and usage and no data), which hands the driver a fresh store and leaves the old one to the frame in flight;
 * the draw then writes and reads the new store exactly as before. Same pixels, no wait.
 */
@On(Threads.Kind.ANY)
public final class VisPolyOrphan {
    private VisPolyOrphan() {}

    public static final Guard guard = new Guard("visPolyOrphan");
    static final String CLS = "zombie.vispoly.VisibilityPolygon2$Drawer$PolygonData";
    static final int ARRAY_BUFFER = 34962, DYNAMIC_DRAW = 35048;   // glBufferData(.., 35048) as the game allocates it
    private static VarHandle ID, DATA;
    private static final LongAdder WORK = Work.counter("visPolyOrphan");

    @Guarded("guard")
    public static void init() {
        try { Class<?> c = Class.forName(CLS); ID = Game.field(c, "bufferId", int.class); DATA = Game.field(c, "data", java.nio.FloatBuffer.class); } catch (ClassNotFoundException e) { return; }
        if (ID != null && DATA != null) guard.arm();
    }

    /** PolygonData.draw entry: orphan the buffer. The draw binds it again itself. */
    @Guarded(value = "guard", check = true)
    public static void orphan(Object self) {
        int id = (int) ID.get(self);
        if (id < 0) return;
        GL15.glBindBuffer(ARRAY_BUFFER, id);
        GL15.glBufferData(ARRAY_BUFFER, (long) ((java.nio.FloatBuffer) DATA.get(self)).capacity() * 4L, DYNAMIC_DRAW);   // the store keeps the game's own size
        WORK.increment();
    }

    @Patch(className = CLS, methodName = "draw", strictMatch = true)
    @Uses({"visPolyOrphan"})
    public static class Draw {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { VisPolyOrphan.orphan(self); }
    }
}
