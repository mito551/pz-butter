package pzbutter;

import java.lang.invoke.VarHandle;

/**
 * F8 treeBakeDirect: while FBORenderCell.renderMinusFloor_NotDoorOrWall draws a tree into a chunk texture, FBORenderTrees.current is null, so
 * IsoTree.render takes its plain sprite path instead of adding the tree to the batch (which drops JUMBO trees beside town buildings). The batch
 * is put back when the call ends, by any way.
 */
public final class TreeDirect {
    private TreeDirect() {}

    static volatile boolean on;
    private static VarHandle currentH;
    private static Object saved;
    private static boolean held;
    static long direct;

    static void init() {
        on = Settings.flag("treeBakeDirect") && Settings.flag("treesInChunkTexture");
        held = false; saved = null; direct = 0;
    }

    /** Test seam: the holder of the current batch. */
    interface Holder {
        Object get();
        void set(Object o);
    }
    static Holder holder = new Holder() {
        public Object get() { return current().get(); }
        public void set(Object o) { current().set(o); }
        VarHandle current() {
            if (currentH == null) currentH = Game.staticField(zombie.iso.fboRenderChunk.FBORenderTrees.class, "current", zombie.iso.fboRenderChunk.FBORenderTrees.class);
            return currentH;
        }
    };

    /** Entry of the per-object bake call: a tree takes the batch away. */
    public static void enter(Object obj) {
        try {
            if (!on || held || !(obj instanceof zombie.iso.objects.IsoTree)) return;
            saved = holder.get();
            held = true;
            holder.set(null);
            direct++;
        } catch (Throwable t) {
            on = false;
            Log.say("tree bake direct off: " + t);
        }
    }

    /** Every exit of the call: the batch comes back. */
    public static void exit() {
        try {
            if (!held) return;
            held = false;
            holder.set(saved);
            saved = null;
        } catch (Throwable t) {
            on = false;
            Log.say("tree bake direct off: " + t);
        }
    }
}
