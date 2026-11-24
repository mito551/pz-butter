/** Zoom-retain helpers, called once per off-screen chunk level (keepRect) and once per frame (planBudget, planNearest). Game thread. */
final class Impl {
    /**
     * Whether a chunk level's render bounds overlap the screen as the widest zoom would show it, widened by one chunk of margin.
     * (rx, ry, rw, rh): the level's bounds in screen pixels at the current zoom; (sw, sh): the screen size in pixels; zoomCur: the current zoom;
     * zoomWide: the widest zoom (smaller number = more world on screen). The bounds are scaled about the screen centre by s = zoomWide / zoomCur: the box centre
     * c' = (c - screenCentre) * s + screenCentre, its half sizes and its margin (one full scaled width / height on each side) are w*s/2 and w*s.
     * Kept when the widened box overlaps the open rectangle (0, sw) x (0, sh): right edge > 0, left edge < sw, bottom edge > 0, top edge < sh (strict).
     * Returns false when zoomCur <= 0 or zoomWide <= 0.
     */
    static boolean keepRect(float rx, float ry, float rw, float rh, float sw, float sh, float zoomCur, float zoomWide) { throw new UnsupportedOperationException(); }

    /**
     * The number of returned levels allowed to redraw this frame. n = last (but 4 when last < 4); a frame longer than frameMs halves it (integer division);
     * a frame shorter than 0.75 * frameMs adds 2; in between it stays. The result is clamped to [4, max(4, max)].
     */
    static int planBudget(int last, float lastFrameMs, int frameMs, int max) { throw new UnsupportedOperationException(); }

    /** The indices of the n smallest values of dist, smallest first; equal values in index order; fewer when dist has fewer than n entries. dist is not modified. */
    static int[] planNearest(double[] dist, int n) { throw new UnsupportedOperationException(); }
}
