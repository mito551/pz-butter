package pzbutter;

import java.lang.invoke.VarHandle;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * metaGridBounds (audit B-03): IsoMetaGrid.Create widens the cell grid to the procedural world-gen bounds (a 501 x 501 square),
 * and each of the 8 MetaGridLoaderThreads then calls loadCell for every cell of it, which builds the name "x_y.lotheader" and
 * asks every map folder for it. Only cells inside the box the map folders themselves cover (minNonProcedural..maxNonProcedural,
 * taken before the widening) can have a header, so loadCell is skipped outside that box: the same cells load.
 */
@On(Threads.Kind.ANY)
public final class MetaGridBounds {
    public static final Guard guard = new Guard("metaGridBounds");

    private static final class H {
        static final VarHandle OUTER = outerHandle();
        private static VarHandle outerHandle() {
            Class<?> c = loaderClass();
            return c == null ? null : Game.field(c, "this$0", zombie.iso.IsoMetaGrid.class);
        }
    }

    @Guarded("guard")
    public static void init() {
        if (H.OUTER != null) guard.arm();
    }

    static Class<?> loaderClass() {
        for (Class<?> c : zombie.iso.IsoMetaGrid.class.getDeclaredClasses()) if (c.getSimpleName().equals("MetaGridLoaderThread")) return c;
        return null;
    }

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("metaGridBounds");

    /** True when the cell is outside the box any map folder covers: skipOn for loadCell(int, int). */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean outside(Object loader, int wX, int wY) {
        var g = (zombie.iso.IsoMetaGrid) H.OUTER.get(loader);
        boolean out = outside(wX, wY, g.minNonProceduralX, g.minNonProceduralY, g.maxNonProceduralX, g.maxNonProceduralY);
        if (out) WORK.increment();
        return out;
    }

    /** Fast MapFiles.postLoad: marks bgHasCell directly from infoHeaders.values() instead of width*height String.format("%d_%d.lotheader") calls. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean postLoadFast(zombie.iso.MapFiles mf) {
        if (mf.minX > mf.maxX) {
            mf.minX = mf.maxX = 0;
            mf.minY = mf.maxY = 0;
        }
        int w = mf.getWidthInCells(), h = mf.getHeightInCells();
        mf.bgHasCell = new zombie.core.utils.BooleanGrid(w, h);
        for (zombie.iso.LotHeader lh : mf.infoHeaders.values()) {
            int rx = lh.cellX - mf.minX, ry = lh.cellY - mf.minY;
            if (rx >= 0 && rx < w && ry >= 0 && ry < h) mf.bgHasCell.setValue(rx, ry, true);
        }
        mf.minCell300X = (int) Math.floor((double) ((float) mf.minX * 256.0F / 300.0F));
        mf.minCell300Y = (int) Math.floor((double) ((float) mf.minY * 256.0F / 300.0F));
        mf.maxCell300X = (int) Math.floor((double) ((float) (mf.maxX + 1) * 256.0F / 300.0F));
        mf.maxCell300Y = (int) Math.floor((double) ((float) (mf.maxY + 1) * 256.0F / 300.0F));
        mf.bgHasCell300 = new zombie.core.utils.BooleanGrid(mf.maxCell300X - mf.minCell300X + 1, mf.maxCell300Y - mf.minCell300Y + 1);
        for (int cy = mf.minCell300Y; cy <= mf.maxCell300Y; cy++) {
            for (int cx = mf.minCell300X; cx <= mf.maxCell300X; cx++) {
                int c256x = (int) Math.floor((double) ((float) cx * 300.0F / 256.0F));
                int c256y = (int) Math.floor((double) ((float) cy * 300.0F / 256.0F));
                if (mf.hasCell(c256x, c256y) && mf.hasCell(c256x + 1, c256y + 1)) {
                    mf.bgHasCell300.setValue(cx - mf.minCell300X, cy - mf.minCell300Y, true);
                }
            }
        }
        WORK.increment();
        return true;
    }

    static boolean outside(int x, int y, int minX, int minY, int maxX, int maxY) { return x < minX || x > maxX || y < minY || y > maxY; }

    static void resetForTest() { guard.rearm(); }

    @Patch(className = "zombie.iso.IsoMetaGrid$MetaGridLoaderThread", methodName = "loadCell", strictMatch = true)
    @Uses({"metaGridBounds"})
    public static class LoadCell {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int wX, @Patch.Argument(1) int wY) { return MetaGridBounds.outside(self, wX, wY); }
    }

    @Patch(className = "zombie.iso.MapFiles", methodName = "postLoad", strictMatch = true)
    @Uses({"metaGridBounds"})
    public static class PostLoad {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This zombie.iso.MapFiles self) { return MetaGridBounds.postLoadFast(self); }
    }
}
