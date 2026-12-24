package pzbutter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * worldGenVeinsHoist (audit B-10, ore half): for every generated square WorldGenChunk.applyOreVeins looks up the veins of the 21×21
 * cells around it: 441 lookups that are the same for the whole cell. With the key on they are collected once per cell into one list, in
 * the game's order, so the random numbers drawn and the tiles placed are the same.
 */
@On(Threads.Kind.ANY)
public final class WorldGenVeins {
    private WorldGenVeins() {}

    public static final Guard guard = new Guard("worldGenVeinsHoist");

    static final int RADIUS = 10;

    private record Near(Object veins, int cellX, int cellY, List<?> list) {}

    private static volatile Near last;
    private static Field veinsField, tileField;

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExit.join("worldGenVeinsHoist", () -> last = null).holds(() -> last == null ? 0 : 1); }

    /** Every vein of the cells within {@link #RADIUS}, x outer and y inner like the game's loops. */
    static <T> List<T> collect(BiFunction<Integer, Integer, List<T>> get, int cellX, int cellY) {
        List<T> out = new ArrayList<>();
        for (int px = -RADIUS; px <= RADIUS; px++)
            for (int py = -RADIUS; py <= RADIUS; py++) out.addAll(get.apply(cellX + px, cellY + py));
        return out;
    }

    /** True when the squares's veins were applied here (the game's loop is then skipped). */
    @Guarded(value = "guard", orElse = "false")
    public static boolean apply(Object chunk, zombie.iso.IsoCell cell, zombie.iso.IsoGridSquare square, int x, int y, int z,
                                int tileX, int tileY, int tileZ, java.util.EnumMap<zombie.iso.worldgen.biomes.FeatureType, String[]> done, java.util.Random rnd) {
        zombie.iso.worldgen.WorldGenTile tile;
        List<?> list;
        try {
            if (tileField == null) {
                veinsField = Game.fieldOf(chunk.getClass(), "veins");
                tileField = Game.fieldOf(chunk.getClass(), "wgTile");
            }
            var veins = (zombie.iso.worldgen.veins.Veins) veinsField.get(chunk);
            tile = (zombie.iso.worldgen.WorldGenTile) tileField.get(chunk);
            int cx = cell.getWorldX(), cy = cell.getWorldY();
            Near n = last;
            if (n == null || n.veins != veins || n.cellX != cx || n.cellY != cy) last = n = new Near(veins, cx, cy, collect(veins::get, cx, cy));
            list = n.list;
        } catch (Throwable t) {
            guard.fail(t);
            return false;   // nothing placed and no random number drawn yet: the game's loop runs
        }
        try {
            for (Object o : list) {
                var vein = (zombie.iso.worldgen.veins.OreVein) o;
                if (vein.isValid(x, y, rnd)) tile.setTile(vein, square, cell, x, y, z, tileX, tileY, tileZ, done, rnd);
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
        return true;
    }

    @Patch(className = "zombie.iso.worldgen.WorldGenChunk", methodName = "applyOreVeins", strictMatch = true)
    @Uses({"worldGenVeinsHoist"})
    public static class Ore {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) zombie.iso.IsoCell cell, @Patch.Argument(1) zombie.iso.IsoGridSquare square,
                                    @Patch.Argument(2) int x, @Patch.Argument(3) int y, @Patch.Argument(4) int z, @Patch.Argument(5) int tileX,
                                    @Patch.Argument(6) int tileY, @Patch.Argument(7) int tileZ,
                                    @Patch.Argument(8) java.util.EnumMap<zombie.iso.worldgen.biomes.FeatureType, String[]> done,
                                    @Patch.Argument(9) java.util.Random rnd) {
            return WorldGenVeins.apply(self, cell, square, x, y, z, tileX, tileY, tileZ, done, rnd);
        }
    }
}
