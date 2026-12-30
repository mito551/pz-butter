package pzbutter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.fboRenderChunk.ObjectRenderInfo;
import zombie.iso.fboRenderChunk.ObjectRenderLayer;

/**
 * translucentMarks (plan spec-gaps Task 2.9): the see-through pass goes three times over all objects of a square (see-through, the ones after characters,
 * cutaway outlines) and reads each one's render info to find the one or two it draws. Waiting for that memory was 1.8 % of the game thread in a drive.
 * Here a chunk level keeps, per square, which objects those are, and the game's own three loops jump from one to the next; what they find they check and
 * draw as before.
 *
 * The marks live in the level's own list of see-through squares, which the game empties whenever an object, a layer or a cutaway of the level changes, and
 * go with it. The one other place that gives an object a see-through layer (a roof joined over a chunk border) drops the marks of its square.
 */
public final class SeeThrough extends ArrayList<IsoGridSquare> {
    static final int MAX = 16;                          // objects a square; more: the game's own search
    private static final long KNOWN = 1L << 63;

    static volatile boolean on;
    /** devToggle turns the use off and on; the marks are kept up meanwhile. */
    static final Guard live = new Guard("translucentMarks");
    static boolean check;
    static long used, built, checked, mismatches;

    // render pass on the game thread only: the level being drawn
    private static SeeThrough now;
    private static IsoChunk chunk;
    private static int level, player;
    static { WorldExit.join("translucentMarks", SeeThrough::leave).holds(() -> chunk == null ? 0 : 1); }

    /** By square of the two levels that share the list: bit 63, the number of objects from bit 48, and 16 bits each for see-through, after characters, outline. */
    private long[] marks;

    static void init() {
        on = live.arm();
        check = Settings.flag("devTlOrderCheck");
        used = built = checked = mismatches = 0;
    }

    static void leave() { now = null; chunk = null; }

    /** From the constructor of a level pair: its list of see-through squares. */
    public static List<?> list(List<?> l) { return on && l.isEmpty() ? new SeeThrough() : l; }

    /** From renderOneLevel_Translucent: the squares asked about next are of this level. */
    static void level(IsoChunk c, int p, int z, List<?> squares) {
        now = on && live.on && squares instanceof SeeThrough s ? s : null;
        chunk = c; player = p; level = z;
    }

    @Override public void clear() { super.clear(); if (marks != null) Arrays.fill(marks, 0); }
    @Override public boolean add(IsoGridSquare s) { if (marks != null) marks[slot(s)] = 0; return super.add(s); }

    private static int slot(IsoGridSquare s) { return (s.z & 1) << 6 | (s.y & 7) << 3 | s.x & 7; }

    /** From the loop of renderTranslucent(square, layer), before each step: the next object to look at, or size. */
    public static int next(IsoGridSquare s, List<?> objects, int i, int p, int size, ObjectRenderLayer layer) {
        return now == null ? i : layer == ObjectRenderLayer.Translucent ? next(s, objects, i, p, size, 0) : layer == ObjectRenderLayer.TranslucentSE ? next(s, objects, i, p, size, 1) : i;
    }

    /** From the loop of renderCutawayOutline(square, last object first). */
    public static int nextOutline(IsoGridSquare s, List<?> objects, int i, int p, int size, boolean backwards) {
        return now == null || backwards ? i : next(s, objects, i, p, size, 2);
    }

    private static int next(IsoGridSquare s, List<?> objects, int i, int p, int size, int what) {
        SeeThrough l = now;
        if (s.chunk != chunk || s.z != level || p != player || size > MAX || i >= size) return i;
        try {
            if (l.marks == null) l.marks = new long[128];
            int at = slot(s);
            long w = l.marks[at];
            if (w >>> 48 != (KNOWN >>> 48 | size)) { l.marks[at] = w = mark(objects, p, size); built++; }
            used++;
            int m = (int) (w >>> what * MAX) & 0xFFFF & -1 << i, to = m == 0 ? size : Integer.numberOfTrailingZeros(m);
            if (check) check(objects, i, to, p, what);
            return to;
        } catch (Throwable t) {
            on = false;
            now = null;
            Log.say("translucentMarks off: " + t);
            return i;
        }
    }

    private static boolean is(ObjectRenderInfo r, int what) {
        return what == 0 ? r.layer == ObjectRenderLayer.Translucent : what == 1 ? r.layer == ObjectRenderLayer.TranslucentSE : r.cutawayOutline;
    }

    /** An outline is only set while its object is drawn: before this pass with the level's picture, or in this pass, then the object is a see-through one. */
    private static long mark(List<?> objects, int p, int size) {
        long w = KNOWN | (long) size << 48;
        for (int i = 0; i < size; i++) {
            ObjectRenderInfo r = ((IsoObject) objects.get(i)).getRenderInfo(p);
            if (is(r, 0)) w |= 1L << i | 1L << 2 * MAX + i;
            else if (is(r, 1)) w |= 1L << MAX + i | 1L << 2 * MAX + i;
            else if (is(r, 2)) w |= 1L << 2 * MAX + i;
        }
        return w;
    }

    /** At the end of calculateObjectRenderInfo(player, square, object). */
    public static void changed(int p, IsoGridSquare s, IsoObject o) {
        try {
            if (!on || s == null || s.chunk == null) return;
            ObjectRenderInfo r = o.getRenderInfo(p);
            if ((is(r, 0) || is(r, 1)) && s.chunk.getRenderLevels(p).getCachedSquares_TranslucentNonFloor(s.z) instanceof SeeThrough l && l.marks != null) l.marks[slot(s)] = 0;
        } catch (Throwable t) {
            on = false;
            Log.say("translucentMarks off: " + t);
        }
    }

    private static void check(List<?> objects, int from, int to, int p, int what) {
        checked++;
        for (int i = from; i < to; i++) {
            if (is(((IsoObject) objects.get(i)).getRenderInfo(p), what) && mismatches++ < 10) Log.say("translucentMarks: object " + i + " of " + objects.size() + " missed, kind " + what);
        }
    }

    /** devTlOrderCheck, at scene end; the harness quits before the world is left. */
    public static void report() {
        if (check) Log.say("translucentMarks: " + mismatches + " missed in " + checked + " searches, " + built + " squares marked; order: " + TranslucentOrder.mismatches + " wrong of "
            + TranslucentOrder.ordered + ", " + TranslucentOrder.refused + " left to the game");
    }
}
