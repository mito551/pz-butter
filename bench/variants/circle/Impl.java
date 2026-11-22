/** Vehicle line-of-sight pre-reject. Static, pure, thread-safe. */
final class Impl {
    /** Radius of the circle around a vehicle that holds its collision box: half the horizontal diagonal sqrt(extX^2 + extZ^2)/2, plus the length of the centre-of-mass offset (comX, comZ), plus 1.0. */
    static float vehicleRadius(float extX, float extZ, float comX, float comZ) { throw new UnsupportedOperationException(); }
    /** True when the circle centre (cx, cy), radius r, does NOT reach the segment a-b (distance from the centre to the segment is greater than r). A zero-length segment is a point. Must never answer true for a circle that touches the segment. */
    static boolean circleMissesSegment(float cx, float cy, float r, float ax, float ay, float bx, float by) { throw new UnsupportedOperationException(); }
}
