package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.math.PZMath;
import zombie.iso.IsoLot;
import zombie.iso.LotHeader;
import zombie.iso.MapFiles;

/** mapCollisionFast: a loading world asks for the zombie density of 1,024 chunks per map cell, and every answer searches the map folders again. Neighbouring chunks get the same folder, so it is remembered. */
@On(Threads.Kind.ANY)
public final class MapCells {
    private MapCells() {}

    public static final Guard guard = new Guard("mapCollisionFast");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/MapCollisionData";
    private static volatile Thread owner;
    private static final LotHeader[] asked = new LotHeader[4], found = new LotHeader[4];
    private static final int[] xs = new int[4], ys = new int[4];

    static int slot(int cell300X, int cell300Y) { return cell300X & 1 | (cell300Y & 1) << 1; }

    @Guarded(value = "guard", check = true)
    public static void begin() { clear(); owner = Thread.currentThread(); }

    public static void end() { owner = null; clear(); }

    private static void clear() { Arrays.fill(asked, null); Arrays.fill(found, null); }

    /** Same answer as LotHeader.getZombieIntensityForChunk. Public: the rewritten class calls it. */
    public static int intensity(LotHeader h, int x, int y) {
        if (owner != Thread.currentThread() || h == null || x < 0 || y < 0 || x >= 32 || y >= 32) return LotHeader.getZombieIntensityForChunk(h, x, y);
        int cx = PZMath.fastfloor((float) (h.cellX * 256 + x * 8) / 300.0F), cy = PZMath.fastfloor((float) (h.cellY * 256 + y * 8) / 300.0F);
        int s = slot(cx, cy);
        if (asked[s] != h || xs[s] != cx || ys[s] != cy) {
            LotHeader hit = null;
            for (int j = h.mapFiles.priority; j < IsoLot.MapFiles.size(); j++) {
                MapFiles f = IsoLot.MapFiles.get(j);
                if (f.bgHasCell300.getValue(cx - f.minCell300X, cy - f.minCell300Y)) { hit = f.getLotHeader(h.cellX, h.cellY); break; }
            }
            if (hit == null) return LotHeader.getZombieIntensityForChunk(h, x, y);   // no folder, or one without a header: the game's own answer
            asked[s] = h; found[s] = hit; xs[s] = cx; ys[s] = cy;
        }
        return found[s].getZombieIntensity(x + y * 32) & 0xFF;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("MapCells.rewrite: not MapCollisionData");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("getZombieIntensityForChunk")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.MapCells"), "intensity", MethodTypeDesc.ofDescriptor("(Lzombie/iso/LotHeader;II)I"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("init"), ct);
        return hits[0] == 1 ? out : Miss.because("MapCells.rewrite: expected 1 call(s), found " + hits[0]);
    }

    @Patch(className = "zombie.MapCollisionData", methodName = "init")
    @Uses({"mapCollisionFast"})
    public static class Init {
        @Patch.OnEnter
        public static void enter() { begin(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { end(); }
    }
}
