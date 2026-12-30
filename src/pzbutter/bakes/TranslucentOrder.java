package pzbutter;

import java.util.ArrayList;
import java.util.List;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;

/**
 * F5 translucentOrderCache: FBORenderCell.renderOneLevel_Translucent merges three cached square lists (items, cutaway window frames, translucent
 * objects) with a containment check and sorts the result by world position every frame. All of them are squares of one chunk level, so the
 * position key orders them by their local index (y, then x): the three lists are ORed into one 64-bit mask and emitted by ascending bit.
 * Nothing is kept between frames. Two levels share the lists; the game skips the other level's squares when it draws, so they are left out here. A square
 * of another chunk, two objects on one position, or a square listed twice in items (stock keeps both) leaves the pass to the game's merge and sort.
 */
public final class TranslucentOrder {
    private TranslucentOrder() {}

    static volatile boolean on;
    /** devToggle turns it off and on. */
    static final Guard live = new Guard("translucentOrderCache");
    static boolean check;
    static long ordered, refused, mismatches;

    static void init() {
        on = live.arm();
        check = Settings.flag("devTlOrderCheck");
        ordered = 0; refused = 0; mismatches = 0;
    }

    /** The local index 0..63 of an object in this chunk level, OTHER_LEVEL, or -1. */
    interface Bit { int of(Object square, Object chunk, int level); }

    static final int OTHER_LEVEL = -2;

    private static final Bit SQUARE = (o, chunk, level) -> {
        IsoGridSquare s = (IsoGridSquare) o;
        return s.chunk != chunk ? -1 : s.z != level ? OTHER_LEVEL : (s.y & 7) << 3 | s.x & 7;
    };

    /** Game thread only; empty between calls. */
    private static final Object[] at = new Object[64];

    /** Appends the stock order to out (which the caller cleared); false, with out untouched, when the mask cannot give it. */
    static boolean ordered(List<?> items, List<?> frames, List<?> translucent, Bit bit, Object chunk, int level, ArrayList<Object> out) {
        long mask = 0;
        boolean ok = false;
        try {
            for (int list = 0; list < 3; list++) {
                List<?> l = list == 0 ? items : list == 1 ? frames : translucent;
                for (int i = 0, n = l.size(); i < n; i++) {
                    Object o = l.get(i);
                    int b = bit.of(o, chunk, level);
                    if (b == OTHER_LEVEL) continue;
                    if (b < 0) return false;
                    if ((mask & 1L << b) == 0) { mask |= 1L << b; at[b] = o; }
                    else if (list == 0 || at[b] != o) return false;
                }
            }
            for (long m = mask; m != 0; m &= m - 1) out.add(at[Long.numberOfTrailingZeros(m)]);
            return ok = true;
        } finally {
            if (!ok || mask != 0) for (long m = mask; m != 0; m &= m - 1) at[Long.numberOfTrailingZeros(m)] = null;
        }
    }

    /** The stock merge of the three lists (items first, then window frames, then translucent objects, no duplicates) and its stable sort. */
    static List<Object> stock(List<?> items, List<?> frames, List<?> translucent, java.util.function.ToLongFunction<Object> key) {
        ArrayList<Object> out = new ArrayList<>(items);
        for (Object o : frames) if (!out.contains(o)) out.add(o);
        for (Object o : translucent) if (!out.contains(o)) out.add(o);
        out.sort(java.util.Comparator.comparingLong(key::applyAsLong));
        return out;
    }

    // ---- hooks ----

    /** After the scratch list is cleared: true when it now holds the stock order (the merge and sort are skipped). The lists are: translucent (a), frames (b), items (c) as the game names them. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean reuse(IsoChunk chunk, int p, int level, ArrayList scratch, List translucent, List frames, List items) {
        try {
            SeeThrough.level(chunk, p, level, translucent);
            if (!on || !live.on) return false;
            if (!ordered(items, frames, translucent, SQUARE, chunk, level, scratch)) { refused++; return false; }
            ordered++;
            if (check) verify(scratch, items, frames, translucent, level);
            return true;
        } catch (Throwable t) {
            on = false;
            Log.say("translucent order cache off: " + t);
            scratch.clear();   // the stock merge starts from an empty list
            return false;
        }
    }

    @SuppressWarnings("rawtypes")
    private static void verify(ArrayList scratch, List items, List frames, List translucent, int level) {
        int maxX = zombie.iso.IsoWorld.instance.getMetaGrid().getMaxX() * 256;
        List<Object> want = stock(items, frames, translucent, o -> ((IsoGridSquare) o).x + (long) ((IsoGridSquare) o).y * maxX);
        want.removeIf(o -> ((IsoGridSquare) o).z != level);
        if (!want.equals(scratch)) {
            if (mismatches++ < 10) Log.say("translucent order check: mask order differs from the stock one (" + scratch.size() + " vs " + want.size() + " squares)");
        }
    }
}
