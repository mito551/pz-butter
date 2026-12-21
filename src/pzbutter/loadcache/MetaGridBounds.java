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

    static long skipped, ran;
    private static VarHandle OUTER;

    @Guarded("guard")
    public static void init() {
        Class<?> c = loaderClass();
        OUTER = c == null ? null : Game.field(c, "this$0", zombie.iso.IsoMetaGrid.class);
        if (OUTER != null) guard.arm();
    }

    static Class<?> loaderClass() {
        for (Class<?> c : zombie.iso.IsoMetaGrid.class.getDeclaredClasses()) if (c.getSimpleName().equals("MetaGridLoaderThread")) return c;
        return null;
    }

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("metaGridBounds");

    /** True when the cell is outside the box any map folder covers: skipOn for loadCell(int, int). */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean outside(Object loader, int wX, int wY) {
        var g = (zombie.iso.IsoMetaGrid) OUTER.get(loader);
        boolean out = outside(wX, wY, g.minNonProceduralX, g.minNonProceduralY, g.maxNonProceduralX, g.maxNonProceduralY);
        if (out) { skipped++; WORK.increment(); } else ran++;
        return out;
    }

    static boolean outside(int x, int y, int minX, int minY, int maxX, int maxY) { return x < minX || x > maxX || y < minY || y > maxY; }

    static void resetForTest() { skipped = ran = 0; guard.rearm(); }

    @Patch(className = "zombie.iso.IsoMetaGrid$MetaGridLoaderThread", methodName = "loadCell", strictMatch = true)
    @Uses({"metaGridBounds"})
    public static class LoadCell {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int wX, @Patch.Argument(1) int wY) { return MetaGridBounds.outside(self, wX, wY); }
    }
}
