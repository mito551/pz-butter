package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import java.util.function.ToLongFunction;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;

/**
 * F5 translucentOrderCache: FBORenderCell.renderOneLevel_Translucent merges three cached square lists (items, cutaway window frames, translucent
 * objects) with a containment check and sorts the result by world position every frame. The merged order is kept per chunk, player and level
 * with a copy of the three inputs (squares in order, with their x / y); a frame with the same inputs copies it out and skips the merge and sort.
 */
public final class TranslucentOrder {
    private TranslucentOrder() {}

    static volatile boolean on;
    static boolean check;
    static long reused, rebuilt, mismatches;

    static void init() {
        on = Settings.flag("translucentOrderCache");
        check = Settings.flag("devTlOrderCheck");
        reset();
    }

    static final class Entry {
        Object[] in;      // a, b, c squares in order
        long[] xy;        // their packed x / y
        int na, nb;       // list sizes of a and b (c fills the rest)
        Object[] out;
    }

    static final WeakHashMap<IsoChunk, Entry[]> kept = new WeakHashMap<>();

    static void reset() { kept.clear(); reused = 0; rebuilt = 0; mismatches = 0; }

    static int slot(int p, int level) { return p < 0 || p > 3 || level < -32 || level > 31 ? -1 : p * 64 + level + 32; }

    static long pack(IsoGridSquare s) { return (long) s.x << 32 | s.y & 0xFFFFFFFFL; }

    /** True when the stored inputs are the three lists: same squares, same order, same packed positions. */
    static boolean sameInputs(Entry e, List<?> a, List<?> b, List<?> c, ToLongFunction<Object> xy) {
        if (e == null || e.in == null || e.na != a.size() || e.nb != b.size() || e.in.length != a.size() + b.size() + c.size()) return false;
        int i = 0;
        for (List<?> l : List.of(a, b, c))
            for (Object o : l) {
                if (e.in[i] != o || e.xy[i] != xy.applyAsLong(o)) return false;
                i++;
            }
        return true;
    }

    static Entry capture(List<?> a, List<?> b, List<?> c, List<?> out, ToLongFunction<Object> xy) {
        Entry e = new Entry();
        e.na = a.size(); e.nb = b.size();
        e.in = new Object[a.size() + b.size() + c.size()];
        e.xy = new long[e.in.length];
        int i = 0;
        for (List<?> l : List.of(a, b, c)) for (Object o : l) { e.in[i] = o; e.xy[i] = xy.applyAsLong(o); i++; }
        e.out = out.toArray();
        return e;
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

    /** After the scratch list is cleared: true when it now holds the kept order (the merge and sort are skipped). The lists are: translucent (a), frames (b), items (c) as the game names them. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean reuse(IsoChunk chunk, int p, int level, ArrayList scratch, List translucent, List frames, List items) {
        try {
            int s = slot(p, level);
            if (!on || s < 0) return false;
            Entry[] es = kept.get(chunk);
            Entry e = es == null ? null : es[s];
            if (!sameInputs(e, translucent, frames, items, o -> pack((IsoGridSquare) o))) return false;
            for (Object o : e.out) scratch.add(o);
            reused++;
            if (check) verify(scratch, items, frames, translucent);
            return true;
        } catch (Throwable t) {
            on = false;
            Log.say("translucent order cache off: " + t);
            scratch.clear();   // the stock merge starts from an empty list
            return false;
        }
    }

    /** After the stock merge and sort: keeps the result with its inputs. */
    @SuppressWarnings("rawtypes")
    public static void store(IsoChunk chunk, int p, int level, ArrayList scratch, List translucent, List frames, List items) {
        try {
            int s = slot(p, level);
            if (!on || s < 0) return;
            Entry[] es = kept.computeIfAbsent(chunk, k -> new Entry[256]);
            es[s] = capture(translucent, frames, items, scratch, o -> pack((IsoGridSquare) o));
            rebuilt++;
        } catch (Throwable t) {
            on = false;
            Log.say("translucent order cache off: " + t);
        }
    }

    @SuppressWarnings("rawtypes")
    private static void verify(ArrayList scratch, List items, List frames, List translucent) {
        int maxX = zombie.iso.IsoWorld.instance.getMetaGrid().getMaxX() * 256;
        List<Object> want = stock(items, frames, translucent, o -> ((IsoGridSquare) o).x + (long) ((IsoGridSquare) o).y * maxX);
        if (!want.equals(scratch)) {
            if (mismatches++ < 10) Log.say("translucent order check: reused order differs from the stock one (" + scratch.size() + " vs " + want.size() + " squares)");
        }
    }
}
