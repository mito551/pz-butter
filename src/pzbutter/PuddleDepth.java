package pzbutter;

/** Plan 27: the depth helper's arithmetic without the ThreadLocal lookup. Bit-identical to zombie.iso.IsoDepthHelper. */
public final class PuddleDepth {
    private PuddleDepth() {}

    private static final float CHUNK_SCALE = 0.46187335f, LEVEL_DEPTH = 0.0028867084f;

    /** IsoDepthHelper.getChunkDepthData(...).depthStart, with the same int and float operations in the same order. */
    public static float chunk(int a, int b, int c, int d, int level) {
        int i6 = a + 10, i7 = b + 10;
        int i8 = a - 10, i9 = b - 10;
        int i10 = Math.abs(i8 - i6), i11 = Math.abs(i9 - i7);
        int i12 = i10 - (c - i8), i13 = i11 - (d - i9);
        i12 *= 8;
        i13 *= 8;
        i10 *= 8;
        i11 *= 8;
        float f = (float) (i12 + i13) / 8.0f / 40.0f;
        f *= CHUNK_SCALE;
        f -= (float) zombie.iso.fboRenderChunk.FBORenderLevels.calculateMinLevel(zombie.core.math.PZMath.fastfloor((float) level)) * LEVEL_DEPTH;
        return f;
    }

    /** IsoDepthHelper.getSquareDepthData(camX, camY, x, y, z).depthStart. */
    public static float square(int camX, int camY, float x, float y, float z) {
        return chunk(zombie.core.math.PZMath.fastfloor((float) camX / 8.0f), zombie.core.math.PZMath.fastfloor((float) camY / 8.0f),
                     zombie.core.math.PZMath.fastfloor(x / 8.0f), zombie.core.math.PZMath.fastfloor(y / 8.0f),
                     zombie.core.math.PZMath.fastfloor(z))
             + zombie.iso.IsoDepthHelper.calculateDepth(x, y, z);
    }
}
