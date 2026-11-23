import java.util.*;
import java.util.function.ToLongFunction;
/**
 * A per-chunk-level memo of a merged, sorted list of squares: the three input lists and the merged result of an earlier frame are kept, and a later
 * frame whose three lists hold the same squares in the same order at the same positions copies the kept result instead of merging and sorting again.
 * Called once per on-screen chunk level per frame (hundreds a frame), lists of 0 to 300 squares. Game thread only. Squares are pooled objects: the same
 * object can be moved to other coordinates, so identity alone is not enough; xy gives a square's packed position at the time of the call.
 */
final class Impl {
    /** What is kept for one chunk level. Add the fields you need. */
    static final class Entry { }

    /** True when e holds the inputs a, b, c: the same square objects (==), in the same order within each list, the same list sizes, and each square's xy equal to the one kept. false when e is null. */
    static boolean same(Entry e, List<?> a, List<?> b, List<?> c, ToLongFunction<Object> xy) { throw new UnsupportedOperationException(); }

    /** Keeps copies of the inputs (squares and their xy at this time) and of the merged result out (in order); later changes to the lists must not change the entry. */
    static Entry capture(List<?> a, List<?> b, List<?> c, List<?> out, ToLongFunction<Object> xy) { throw new UnsupportedOperationException(); }

    /** Appends the kept result, in order, to into. */
    static void copyOut(Entry e, ArrayList<Object> into) { throw new UnsupportedOperationException(); }
}
