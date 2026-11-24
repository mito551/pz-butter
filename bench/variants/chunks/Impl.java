/** The set of (chunk x, chunk y) pairs that hold a vehicle, rebuilt once per frame, queried by every zombie. Game thread only. Coordinates are any ints (negatives too). */
final class Impl {
    void clear() { throw new UnsupportedOperationException(); }
    void add(int cx, int cy) { throw new UnsupportedOperationException(); }   // adding a pair twice is fine
    boolean has(int cx, int cy) { throw new UnsupportedOperationException(); }
    /** True when none of the pairs with x0 <= x < x1 and y0 <= y < y1 is in the set. Windows are about 4x4 and rarely hold a pair. */
    boolean emptyWindow(int x0, int y0, int x1, int y1) { throw new UnsupportedOperationException(); }
}
