import java.util.Map;
/** An exact-spelling memo in front of a case-insensitive tree. Game thread only. */
final class Impl {
    /** Answer of tree.get(k): asks the tree once per distinct exact spelling k and remembers the answer, a null answer too. A null key goes straight to tree.get(null). */
    String get(Map<String, String> tree, String k) { throw new UnsupportedOperationException(); }
    /** Forgets everything. */
    void clear() { throw new UnsupportedOperationException(); }
}
