package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.concurrent.atomic.LongAdder;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.LosUtil;
import zombie.network.ServerMap;

/**
 * serverLosFast: for each player who has moved, the server's LOS thread asks ServerMap for each of 96 x 96 x 16 squares by its
 * coordinates, 60 % of that thread's time (eight players, 2026-12-23), and the game thread waits for it before an area is finished or
 * unloaded. Consecutive squares lie in the same map chunk, so the chunk is looked up once and asked for its squares. The same
 * squares in the same order. Before that, 640,000 answers for the last player are emptied one by one; here row by row. ServerMap changes only while this thread is stopped, so a chunk stays right for one calculation.
 */
@On(Threads.Kind.ANY)
public final class LosColumns {
    private LosColumns() {}

    public static final Guard guard = Guard.auto("serverLosFast");
    static final String CLS = "zombie/network/ServerLOS$LOSThread";
    private static final LongAdder WORK = Work.counter("serverLosFast");

    // the LOS thread only
    private static IsoChunk chunk;
    private static int wx, wy;
    private static boolean known;

    /** calcLOS starts. Public (both): the rewritten class calls them. */
    public static void begin() { known = false; chunk = null; WORK.increment(); }

    /** ServerMap.getGridSquare(x, y, z). */
    public static IsoGridSquare at(ServerMap map, int x, int y, int z) {
        if (!guard.on) return map.getGridSquare(x, y, z);
        int cx = x >> 3, cy = y >> 3;
        if (!known || cx != wx || cy != wy) {
            chunk = zombie.iso.IsoWorld.instance.isValidSquare(x, y, 0) ? map.getChunk(cx, cy) : null;   // the world ends on a chunk's edge
            wx = cx; wy = cy;
            known = true;
        }
        return chunk == null ? null : chunk.getGridSquare(x & 7, y & 7, z);   // answers null above and below its levels
    }

    /** LosUtil.sizeX where the loop that empties the last player's answers asks for it: they are emptied row by row, and 0 ends the loop. */
    public static int emptied() {
        if (!guard.on) return LosUtil.sizeX;
        for (byte[][] column : LosUtil.cachedresults[0].cachedresults) for (byte[] row : column) Arrays.fill(row, (byte) 0);
        return 0;
    }

    /** Null unless calcLOS asks ServerMap for a square, and for the size of the answers, exactly once each. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        byte[] out = Rewrites.swap(CLS, "calcLOS", "zombie/network/ServerMap.getGridSquare(III)Lzombie/iso/IsoGridSquare;", 1, "pzbutter.LosColumns", "at").apply(bytes, loader);
        ClassDesc self = ClassDesc.of("pzbutter.LosColumns");
        return Edit.in(out, loader, CLS, "calcLOS", Edit.start(b -> b.invokestatic(self, "begin", ConstantDescs.MTD_void)),
            Edit.at(1, Edit.field(Opcode.GETSTATIC, "zombie/iso/LosUtil", "sizeX"), (b, e, n) -> b.invokestatic(self, "emptied", MethodTypeDesc.of(ConstantDescs.CD_int))));
    }
}
