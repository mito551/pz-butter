/** Interface stub. */
public class Impl {
    /**
     * PNG Paeth row un-filter, four bytes per pixel, in place. cur[0] is the filter byte (untouched); cur[1..len-1] are filtered bytes,
     * prev is the previous row (same layout, prev[0] unused). Stock algorithm: for i = 1..4: cur[i] += prev[i]; for i >= 5: a = cur[i-4] & 255,
     * b = prev[i] & 255, c = prev[i-4] & 255, p = a + b - c, pa = |p-a|, pb = |p-b|, pc = |p-c|;
     * predictor = (pa <= pb && pa <= pc) ? a : (pb <= pc ? b : c); cur[i] = (byte)(cur[i] + (byte) predictor).
     * len = cur.length is normally >= 5; a shorter row must throw ArrayIndexOutOfBoundsException like the stock loop (cur[4] is read for i = 1..4).
     */
    static void paeth4(byte[] cur, byte[] prev, int len) {
        throw new UnsupportedOperationException("not implemented");
    }
}
