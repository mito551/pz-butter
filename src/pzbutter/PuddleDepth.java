package pzbutter;

/** PuddleDepth: bit-identical to zombie.iso.IsoDepthHelper, integer part rearranged. */
public final class PuddleDepth {
    private PuddleDepth() {}

    /** PZMath.fastfloor, same f2i-then-step semantics (NaN -> 0, saturating). */
    private static int ff(float f) {
        int i = (int) f;
        return f < i ? i - 1 : i;
    }

    /** Int ops are mod 2^32, so 20-(c-(a-10)) == a-c+10 and the two <<3 fold into one;
     *  |(a-10)-(a+10)| is always 20, and FBORenderLevels.calculateMinLevel(n) is n &amp; ~1 for every int. */
    public static float chunk(int a, int b, int c, int d, int level) {
        int ix = ((a - c) + (b - d) + 20) << 3;
        return (float) ix / 8.0f / 40.0f * 0.46187335f - (float) (ff(level) & ~1) * 0.0028867084f;
    }

    // shortcut: the depth term is |z| < 2^24, where float holds every int; past that stock's float rounding and this
    // integer path can differ by one step, and a world coordinate that large is outside anything the game draws
    public static float square(int camX, int camY, float x, float y, float z) {
        int ix = ((ff((float) camX / 8.0f) - ff(x / 8.0f)) + (ff((float) camY / 8.0f) - ff(y / 8.0f)) + 20) << 3;
        return (float) ix / 8.0f / 40.0f * 0.46187335f - (float) (ff(z) & ~1) * 0.0028867084f
                + zombie.iso.IsoDepthHelper.calculateDepth(x, y, z);
    }
}
