package pzbutter;

import java.util.concurrent.atomic.LongAdder;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.network.ServerMap;

/**
 * serverLosFast: for each player who has moved, the server's LOS thread asks ServerMap for each of 96 x 96 x 16 squares by its
 * coordinates, 60 % of that thread's time (eight players, 2026-12-23), and the game thread waits for it before an area is finished or
 * unloaded. Consecutive squares lie in the same map chunk, so the chunk is looked up once and asked for its squares. The same
 * squares in the same order. ServerMap changes only while this thread is stopped, so a chunk stays right for one calculation.
 */
@On(Threads.Kind.ANY)
public final class LosColumns {
    private LosColumns() {}

    public static final Guard guard = new Guard("serverLosFast");
    static final String CLS = "zombie/network/ServerLOS$LOSThread";
    private static final LongAdder WORK = Work.counter("serverLosFast");

    static void init() { guard.arm(); }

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

    /** Null unless calcLOS asks ServerMap for a square exactly once. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        byte[] out = Rewrites.swap(CLS, "calcLOS", "zombie/network/ServerMap.getGridSquare(III)Lzombie/iso/IsoGridSquare;", 1, "pzbutter.LosColumns", "at").apply(bytes, loader);
        if (out == null) return null;
        return Rewrites.apply(Rewrites.parseAs(out, CLS), loader, x -> x.methodName().equalsString("calcLOS"), new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder b) {
                b.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.LosColumns"), "begin", java.lang.constant.ConstantDescs.MTD_void);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder b, java.lang.classfile.CodeElement e) { b.with(e); }
        });
    }
}
