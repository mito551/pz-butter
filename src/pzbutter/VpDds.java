package pzbutter;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/**
 * G10: BC7 .dds model art beside the .png names, decoded to the RGBA8 levels Viewpoint uploads.
 * Held: -Dpzbutter.vp.ddsArt=true. Thread: pack worker (CPU only, no GL).
 */
public final class VpDds {
    private VpDds() {}

    public static final AddonGate gate = Addons.vpGap("ddsArt");

    public record Info(int width, int height, int mips, int dataOffset) {}

    private static final int MAGIC = 0x20534444; // "DDS "

    /** BC7 per mode: partitions, partitionBits, pBits, rotationBits, indexModeBits, indexPrec, indexPrec2, prec RGBA, prec RGBA with P. */
    private static final int[][] MODES = {
        {2, 4, 6, 0, 0, 3, 0, 4, 4, 4, 0, 5, 5, 5, 0},
        {1, 6, 2, 0, 0, 3, 0, 6, 6, 6, 0, 7, 7, 7, 0},
        {2, 6, 0, 0, 0, 2, 0, 5, 5, 5, 0, 5, 5, 5, 0},
        {1, 6, 4, 0, 0, 2, 0, 7, 7, 7, 0, 8, 8, 8, 0},
        {0, 0, 0, 2, 1, 2, 3, 5, 5, 5, 6, 5, 5, 5, 6},
        {0, 0, 0, 2, 0, 2, 2, 7, 7, 7, 8, 7, 7, 7, 8},
        {0, 0, 2, 0, 0, 4, 0, 7, 7, 7, 7, 8, 8, 8, 8},
        {1, 6, 4, 0, 0, 2, 0, 5, 5, 5, 5, 6, 6, 6, 6},
    };

    private static final int[] W2 = {0, 21, 43, 64};
    private static final int[] W3 = {0, 9, 18, 27, 37, 46, 55, 64};
    private static final int[] W4 = {0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64};

    private static final int[] PARTITION = {
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1, 1, 1, 0, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 1, 0, 0, 1, 1, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 1, 0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 0, 0, 1, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1,
0, 0, 0, 0, 1, 0, 0, 0, 1, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 1, 0, 0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 0, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 0, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 0, 0, 0, 0, 0, 1, 0, 1, 1, 1, 1, 1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 1, 1, 1, 0, 0, 0, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 1, 0, 0,
0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 1, 0, 1, 1, 0, 1, 0, 0, 1, 0, 1, 1, 0, 1, 0, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 0, 0, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 1, 0, 1, 0, 1, 0, 1, 1, 0, 1, 0, 1, 0, 1, 0, 0, 1, 1, 0, 1, 0, 0, 1, 0, 1, 1, 0, 1, 0, 0, 1, 0, 1, 0, 1, 1, 0, 1, 0, 1, 0, 1, 0, 0, 1, 0, 1, 0, 1, 1, 1, 0, 0, 1, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0, 0, 0, 1, 0, 0, 1, 1, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 1, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0, 1, 1, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0, 1, 1, 0, 0, 0, 1, 1, 1, 1, 0, 0, 1, 1, 0, 0, 0, 0, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 0, 0, 0,
0, 1, 0, 0, 1, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 1, 1, 0, 0, 1, 0, 0, 0, 1, 1, 0, 1, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 0, 1, 1, 0, 0, 1, 0, 0, 1, 0, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 0, 0, 1, 0, 1, 1, 0, 0, 0, 1, 1, 0, 0, 1, 1, 1, 0, 0, 1, 0, 1, 1, 1, 1, 1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1, 1, 1, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 1, 0, 1, 1, 1,
0, 0, 1, 1, 0, 0, 1, 1, 0, 2, 2, 1, 2, 2, 2, 2, 0, 0, 0, 1, 0, 0, 1, 1, 2, 2, 1, 1, 2, 2, 2, 1, 0, 0, 0, 0, 2, 0, 0, 1, 2, 2, 1, 1, 2, 2, 1, 1, 0, 2, 2, 2, 0, 0, 2, 2, 0, 0, 1, 1, 0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2, 1, 1, 2, 2, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 2, 2, 0, 0, 2, 2, 0, 0, 2, 2, 0, 0, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 2, 2, 1, 1, 2, 2, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 1, 1, 2, 0, 1, 1, 2, 0, 1, 1, 2, 0, 1, 1, 2, 0, 1, 2, 2, 0, 1, 2, 2, 0, 1, 2, 2, 0, 1, 2, 2, 0, 0, 1, 1, 0, 1, 1, 2, 1, 1, 2, 2, 1, 2, 2, 2, 0, 0, 1, 1, 2, 0, 0, 1, 2, 2, 0, 0, 2, 2, 2, 0,
0, 0, 0, 1, 0, 0, 1, 1, 0, 1, 1, 2, 1, 1, 2, 2, 0, 1, 1, 1, 0, 0, 1, 1, 2, 0, 0, 1, 2, 2, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2, 1, 1, 2, 2, 1, 1, 2, 2, 0, 0, 2, 2, 0, 0, 2, 2, 0, 0, 2, 2, 1, 1, 1, 1, 0, 1, 1, 1, 0, 1, 1, 1, 0, 2, 2, 2, 0, 2, 2, 2, 0, 0, 0, 1, 0, 0, 0, 1, 2, 2, 2, 1, 2, 2, 2, 1, 0, 0, 0, 0, 0, 0, 1, 1, 0, 1, 2, 2, 0, 1, 2, 2, 0, 0, 0, 0, 1, 1, 0, 0, 2, 2, 1, 0, 2, 2, 1, 0, 0, 1, 2, 2, 0, 1, 2, 2, 0, 0, 1, 1, 0, 0, 0, 0, 0, 0, 1, 2, 0, 0, 1, 2, 1, 1, 2, 2, 2, 2, 2, 2, 0, 1, 1, 0, 1, 2, 2, 1, 1, 2, 2, 1, 0, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 0, 1, 2, 2, 1, 1, 2, 2, 1, 0, 0, 2, 2, 1, 1, 0, 2, 1, 1, 0, 2, 0, 0, 2, 2, 0, 1, 1, 0, 0, 1, 1, 0, 2, 0, 0, 2, 2, 2, 2, 2, 0, 0, 1, 1, 0, 1, 2, 2, 0, 1, 2, 2, 0, 0, 1, 1, 0, 0, 0, 0, 2, 0, 0, 0, 2, 2, 1, 1, 2, 2, 2, 1,
0, 0, 0, 0, 0, 0, 0, 2, 1, 1, 2, 2, 1, 2, 2, 2, 0, 2, 2, 2, 0, 0, 2, 2, 0, 0, 1, 2, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 2, 0, 0, 2, 2, 0, 2, 2, 2, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 0, 0, 0, 0, 0, 1, 2, 0, 1, 2, 0, 1, 2, 0, 1, 2, 0, 1, 2, 0, 0, 1, 2, 0, 2, 0, 1, 2, 1, 2, 0, 1, 0, 1, 2, 0, 0, 0, 1, 1, 2, 2, 0, 0, 1, 1, 2, 2, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 0, 0, 0, 0, 1, 1, 0, 1, 0, 1, 0, 1, 0, 1, 2, 2, 2, 2, 2, 2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 2, 1, 2, 1, 2, 1, 2, 1, 0, 0, 2, 2, 1, 1, 2, 2, 0, 0, 2, 2, 1, 1, 2, 2, 0, 0, 2, 2, 0, 0, 1, 1, 0, 0, 2, 2, 0, 0, 1, 1, 0, 2, 2, 0, 1, 2, 2, 1, 0, 2, 2, 0, 1, 2, 2, 1, 0, 1, 0, 1, 2, 2, 2, 2, 2, 2, 2, 2, 0, 1, 0, 1, 0, 0, 0, 0, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1,
0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 2, 2, 2, 2, 0, 2, 2, 2, 0, 1, 1, 1, 0, 2, 2, 2, 0, 1, 1, 1, 0, 0, 0, 2, 1, 1, 1, 2, 0, 0, 0, 2, 1, 1, 1, 2, 0, 0, 0, 0, 2, 1, 1, 2, 2, 1, 1, 2, 2, 1, 1, 2, 0, 2, 2, 2, 0, 1, 1, 1, 0, 1, 1, 1, 0, 2, 2, 2, 0, 0, 0, 2, 1, 1, 1, 2, 1, 1, 1, 2, 0, 0, 0, 2, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 2, 2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 2, 1, 1, 2, 2, 1, 1, 2, 0, 1, 1, 0, 0, 1, 1, 0, 2, 2, 2, 2, 2, 2, 2, 2, 0, 0, 2, 2, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 2, 2, 0, 0, 2, 2, 1, 1, 2, 2, 1, 1, 2, 2, 0, 0, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 1, 1, 2, 0, 0, 0, 2, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 1, 0, 2, 2, 2, 1, 2, 2, 2, 0, 2, 2, 2, 1, 2, 2, 2, 0, 1, 0, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 0, 1, 1, 1, 2, 0, 1, 1, 2, 2, 0, 1, 2, 2, 2, 0
    };

    private static final int[] FIXUP = {
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0,
0, 15, 0, 0, 2, 0, 0, 8, 0, 0, 2, 0, 0, 2, 0, 0, 8, 0, 0, 8, 0, 0, 15, 0, 0, 2, 0, 0, 8, 0, 0, 2, 0, 0, 2, 0, 0, 8, 0, 0, 8, 0, 0, 2, 0, 0, 2, 0,
0, 15, 0, 0, 15, 0, 0, 6, 0, 0, 8, 0, 0, 2, 0, 0, 8, 0, 0, 15, 0, 0, 15, 0, 0, 2, 0, 0, 8, 0, 0, 2, 0, 0, 2, 0, 0, 2, 0, 0, 15, 0, 0, 15, 0, 0, 6, 0,
0, 6, 0, 0, 2, 0, 0, 6, 0, 0, 8, 0, 0, 15, 0, 0, 15, 0, 0, 2, 0, 0, 2, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 15, 0, 0, 2, 0, 0, 2, 0, 0, 15, 0,
0, 3, 15, 0, 3, 8, 0, 15, 8, 0, 15, 3, 0, 8, 15, 0, 3, 15, 0, 15, 3, 0, 15, 8, 0, 8, 15, 0, 8, 15, 0, 6, 15, 0, 6, 15, 0, 6, 15, 0, 5, 15, 0, 3, 15, 0, 3, 8,
0, 3, 15, 0, 3, 8, 0, 8, 15, 0, 15, 3, 0, 3, 15, 0, 3, 8, 0, 6, 15, 0, 10, 8, 0, 5, 3, 0, 8, 15, 0, 8, 6, 0, 6, 10, 0, 8, 15, 0, 5, 15, 0, 15, 10, 0, 15, 8,
0, 8, 15, 0, 15, 3, 0, 3, 15, 0, 5, 10, 0, 6, 10, 0, 10, 8, 0, 8, 9, 0, 15, 10, 0, 15, 6, 0, 3, 15, 0, 15, 8, 0, 5, 15, 0, 15, 3, 0, 15, 6, 0, 15, 6, 0, 15, 8,
0, 3, 15, 0, 15, 3, 0, 5, 15, 0, 5, 15, 0, 5, 15, 0, 8, 15, 0, 5, 15, 0, 10, 15, 0, 5, 15, 0, 10, 15, 0, 8, 15, 0, 13, 15, 0, 15, 3, 0, 12, 15, 0, 3, 15, 0, 3, 8
    };

    /** Byte count of one BC7 mip level. */
    public static int levelBytes(int w, int h) {
        return ((w + 3) >> 2) * ((h + 3) >> 2) * 16;
    }

    /** Header and mip-chain validation; the message is the reason the file is refused. */
    public static Info parse(ByteBuffer file) throws IOException {
        ByteBuffer b = file.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        if (b.remaining() < 128 || b.getInt(0) != MAGIC) throw new IOException("not DDS");
        int h = b.getInt(12), w = b.getInt(16), mips = b.getInt(28);
        if (b.getInt(84) != cc("DX10") || (b.getInt(124) != 98 && b.getInt(124) != 99)) throw new IOException("not BC7");
        int chain = 33 - Integer.numberOfLeadingZeros(Math.max(1, Math.max(w, h)));
        if (mips < Math.min(4, chain)) throw new IOException("missing mips");
        int off = 148;
        for (int i = 0; i < mips; i++) off += levelBytes(Math.max(1, w >> i), Math.max(1, h >> i));
        if (b.remaining() < off) throw new IOException("truncated");
        return new Info(w, h, mips, 148);
    }

    private static int cc(String s) {
        return s.charAt(0) | s.charAt(1) << 8 | s.charAt(2) << 16 | s.charAt(3) << 24;
    }

    private static final java.lang.invoke.VarHandle LONG_LE = MethodHandles.byteArrayViewVarHandle(long[].class, java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final class DecodeScratch {
        final int[] c = new int[24], pbv = new int[6], w1 = new int[16], w2 = new int[16];
    }
    private static final ThreadLocal<DecodeScratch> DEC_SCRATCH = ThreadLocal.withInitial(DecodeScratch::new);

    private static int bits(long lo, long hi, int start, int n) {
        if (n == 0) return 0;
        int mask = (1 << n) - 1;
        if (start + n <= 64) return (int) (lo >>> start) & mask;
        if (start >= 64) return (int) (hi >>> (start - 64)) & mask;
        int loBits = 64 - start;
        return (int) ((lo >>> start) | (hi << loBits)) & mask;
    }

    /**
     * One 4x4 BC7 block to 16 ARGB pixels (a<<24 | r<<16 | g<<8 | b). LSB-first bit stream per DirectXTex:
     * the mode is the position of the first set bit; a reserved block decodes to transparent black.
     * Zero per-block heap allocations + 64-bit register bit extraction.
     */
    static void decodeBlock(byte[] d, int[] out) {
        int b0 = d[0] & 0xFF;
        if (b0 == 0) {
            for (int i = 0; i < 16; i++) out[i] = 0;
            return;
        }
        int mode = Integer.numberOfTrailingZeros(b0);
        long lo = (long) LONG_LE.get(d, 0);
        long hi = (long) LONG_LE.get(d, 8);
        int[] m = MODES[mode];
        int p = mode + 1;
        int parts = m[0];
        int shape = bits(lo, hi, p, m[1]); p += m[1];
        int rotation = bits(lo, hi, p, m[3]); p += m[3];
        int indexMode = bits(lo, hi, p, m[4]); p += m[4];
        int nEnd = (parts + 1) << 1;
        int pr = m[7], pg = m[8], pb = m[9], pa = m[10];
        int ppr = m[11], ppg = m[12], ppb = m[13], ppa = m[14];
        DecodeScratch sc = DEC_SCRATCH.get();
        int[] c = sc.c;
        for (int i = 0; i < nEnd; i++) { c[i << 2] = bits(lo, hi, p, pr); p += pr; }
        for (int i = 0; i < nEnd; i++) { c[(i << 2) + 1] = bits(lo, hi, p, pg); p += pg; }
        for (int i = 0; i < nEnd; i++) { c[(i << 2) + 2] = bits(lo, hi, p, pb); p += pb; }
        for (int i = 0; i < nEnd; i++) { c[(i << 2) + 3] = bits(lo, hi, p, pa); p += pa; }
        int pBits = m[2];
        if (pBits > 0) {
            int[] pbv = sc.pbv;
            for (int i = 0; i < pBits; i++) { pbv[i] = bits(lo, hi, p, 1); p++; }
            for (int i = 0; i < nEnd; i++) {
                int pi = i * pBits / nEnd;
                int pv = pbv[pi];
                if (pr != ppr) c[i << 2] = c[i << 2] << 1 | pv;
                if (pg != ppg) c[(i << 2) + 1] = c[(i << 2) + 1] << 1 | pv;
                if (pb != ppb) c[(i << 2) + 2] = c[(i << 2) + 2] << 1 | pv;
                if (pa != ppa) c[(i << 2) + 3] = c[(i << 2) + 3] << 1 | pv;
            }
        }
        for (int i = 0; i < nEnd; i++) {
            int o = i << 2;
            c[o] = unq(c[o], ppr);
            c[o + 1] = unq(c[o + 1], ppg);
            c[o + 2] = unq(c[o + 2], ppb);
            c[o + 3] = unq(c[o + 3], ppa);
        }
        int ip = m[5], ip2 = m[6];
        int[] w1 = sc.w1, w2 = sc.w2;
        int fixBase = ((parts << 6) + shape) * 3;
        int f0 = FIXUP[fixBase], f1 = parts >= 1 ? FIXUP[fixBase + 1] : -1, f2 = parts >= 2 ? FIXUP[fixBase + 2] : -1;
        for (int i = 0; i < 16; i++) {
            int nb = (i == f0 || i == f1 || i == f2) ? ip - 1 : ip;
            w1[i] = bits(lo, hi, p, nb); p += nb;
        }
        if (ip2 > 0) {
            w2[0] = bits(lo, hi, p, ip2 - 1); p += ip2 - 1;
            for (int i = 1; i < 16; i++) { w2[i] = bits(lo, hi, p, ip2); p += ip2; }
        }
        int partBase = (parts << 10) + (shape << 4);
        int[] wcTab = weights(ip2 == 0 || indexMode == 0 ? ip : ip2);
        int[] waTab = weights(ip2 == 0 ? ip : indexMode == 0 ? ip2 : ip);
        for (int i = 0; i < 16; i++) {
            int eA = PARTITION[partBase + i] << 3;
            int eB = eA + 4;
            int ic, ia;
            if (ip2 == 0) { ic = ia = w1[i]; }
            else if (indexMode == 0) { ic = w1[i]; ia = w2[i]; }
            else { ic = w2[i]; ia = w1[i]; }
            int wc = wcTab[ic], wa = waTab[ia], iwc = 64 - wc, iwa = 64 - wa;
            int r = (c[eA] * iwc + c[eB] * wc + 32) >> 6;
            int g = (c[eA + 1] * iwc + c[eB + 1] * wc + 32) >> 6;
            int b = (c[eA + 2] * iwc + c[eB + 2] * wc + 32) >> 6;
            int a = (c[eA + 3] * iwa + c[eB + 3] * wa + 32) >> 6;
            if (rotation != 0) {
                if (rotation == 1) { int t = r; r = a; a = t; }
                else if (rotation == 2) { int t = g; g = a; a = t; }
                else { int t = b; b = a; a = t; }
            }
            out[i] = a << 24 | r << 16 | g << 8 | b;
        }
    }

    static int unq(int v, int prec) {
        if (prec == 0) return 255;
        if (prec == 8) return v;
        int s = v << (8 - prec) & 0xFF;
        return s | s >> prec;
    }

    static int[] weights(int prec) {
        return prec == 2 ? W2 : prec == 3 ? W3 : W4;
    }

    // ---- binding and hooks -------------------------------------------------

    private static final Set<String> LOGGED = new HashSet<>();

    /** The Viewpoint members this unit touches, resolved once on first use (JVM class init: no lock afterwards). */
    private static final class H {
        static final MethodHandle ART, IMAGE;
        static {
            try {
                Class<?> art = AddonGate.cls("viewpoint.packs.ArtReader$Art");
                Class<?> image = AddonGate.cls("viewpoint.packs.ArtReader$Image");
                ART = MethodHandles.privateLookupIn(art, MethodHandles.lookup())
                    .findConstructor(art, MethodType.methodType(void.class, int.class, int.class, int.class, int.class, byte[][].class));
                IMAGE = MethodHandles.privateLookupIn(image, MethodHandles.lookup())
                    .findConstructor(image, MethodType.methodType(void.class, int.class, int.class, byte[].class));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
        static void load() {}
    }

    /** Resolves {@link H} now; a failure is final. Called on every hook call and by VpViewpointJarTest. */
    public static void bind() throws ReflectiveOperationException {
        try { H.load(); }
        catch (ExceptionInInitializerError | NoClassDefFoundError e) { throw new ReflectiveOperationException(e); }
    }

    /** The .dds to serve for an art request: the name itself, or the sibling beside a named .png. */
    static File ddsFor(File f) {
        String n = f.getName();
        if (n.endsWith(".dds")) return f;
        if (n.endsWith(".png")) {
            File d = new File(f.getParentFile(), n.substring(0, n.length() - 4) + ".dds");
            if (d.isFile()) return d;
        }
        return null;
    }

    public static Object onArt(Object f) {
        if (!gate.on) return null;
        try {
            bind();
            File d = ddsFor((File) f);
            return d == null ? null : art(d);
        } catch (IOException e) {
            refuse((File) f, e.getMessage());
            return null;
        } catch (ReflectiveOperationException e) {
            gate.off("cannot bind: " + e);
            return null;
        } catch (Throwable t) {
            gate.fail(t);
            return null;
        }
    }

    public static Object onImage(Object f) {
        if (!gate.on) return null;
        try {
            bind();
            File d = ddsFor((File) f);
            return d == null ? null : image(d);
        } catch (IOException e) {
            refuse((File) f, e.getMessage());
            return null;
        } catch (ReflectiveOperationException e) {
            gate.off("cannot bind: " + e);
            return null;
        } catch (Throwable t) {
            gate.fail(t);
            return null;
        }
    }

    public static int[] onSize(Object f) {
        if (!gate.on) return null;
        try {
            bind();
            File d = ddsFor((File) f);
            if (d == null) return null;
            Info in = parse(ByteBuffer.wrap(Files.readAllBytes(d.toPath())));
            return new int[] {in.width(), in.height()};
        } catch (IOException e) {
            refuse((File) f, e.getMessage());
            return null;
        } catch (ReflectiveOperationException e) {
            gate.off("cannot bind: " + e);
            return null;
        } catch (Throwable t) {
            gate.fail(t);
            return null;
        }
    }

    static Object art(File d) throws Throwable {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(d.toPath()));
        Info in = parse(b);
        b.position(in.dataOffset());
        int pw = padded(in.width()), ph = padded(in.height());
        byte[][] levels = new byte[4][];
        for (int i = 0; i < 4; i++) {
            levels[i] = decodeMip(b, Math.max(1, in.width() >> i), Math.max(1, in.height() >> i),
                Math.max(1, pw >> i), Math.max(1, ph >> i));
        }
        return H.ART.invoke(in.width(), in.height(), pw, ph, levels);
    }

    static Object image(File d) throws Throwable {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(d.toPath()));
        Info in = parse(b);
        b.position(in.dataOffset());
        byte[] rgba = decodeMip(b, in.width(), in.height(), in.width(), in.height());
        return H.IMAGE.invoke(in.width(), in.height(), rgba);
    }

    static byte[] decodeMip(ByteBuffer b, int tw, int th, int pw, int ph) {
        byte[] out = new byte[pw * ph * 4];
        byte[] block = new byte[16];
        int[] px = new int[16];
        for (int by = 0; by < th; by += 4) {
            for (int bx = 0; bx < tw; bx += 4) {
                b.get(block);
                decodeBlock(block, px);
                for (int y = 0; y < 4; y++) {
                    int gy = by + y;
                    if (gy >= th) break;
                    for (int x = 0; x < 4; x++) {
                        int gx = bx + x;
                        if (gx >= tw) break;
                        int v = px[y * 4 + x];
                        int o = (gy * pw + gx) * 4;
                        out[o] = (byte) (v >> 16);
                        out[o + 1] = (byte) (v >> 8);
                        out[o + 2] = (byte) v;
                        out[o + 3] = (byte) (v >>> 24);
                    }
                }
            }
        }
        return out;
    }

    static void refuse(File f, String reason) {
        try {
            if (LOGGED.size() >= 1000) LOGGED.clear();
            if (LOGGED.add(f.getCanonicalPath())) {
                System.out.println("[PZ Butter Viewpoint] ddsArt: " + f.getCanonicalPath() + ": " + reason);
            }
        } catch (Throwable ignored) { }
    }

    static int padded(int v) {
        return (Math.max(1, v) + 7) / 8 * 8;
    }
}
