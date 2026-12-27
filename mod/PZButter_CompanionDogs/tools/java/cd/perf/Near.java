package cd.perf;

import java.util.List;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.inventory.InventoryItem;
import zombie.iso.objects.IsoFeedingTrough;
import zombie.iso.objects.IsoWorldInventoryObject;

/**
 * Native box query for the perf mod. Returns a single Lua table holding, on request,
 * zombies, animals, troughs and matching dishes found in the square box around (x, y, z).
 */
public final class Near {
    private Near() {}

    // getObjects() returns PZArrayList on some game builds and a plain List on others; a direct call is bound to one descriptor,
    // so it is resolved by name when the class loads.
    private static final java.lang.invoke.MethodHandle OBJECTS = objectsHandle();

    private static java.lang.invoke.MethodHandle objectsHandle() {
        try {
            return java.lang.invoke.MethodHandles.lookup().unreflect(IsoGridSquare.class.getMethod("getObjects"))
                .asType(java.lang.invoke.MethodType.methodType(Object.class, IsoGridSquare.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<IsoObject> objectsOf(IsoGridSquare square) {
        try {
            return (List<IsoObject>) (Object) OBJECTS.invokeExact(square);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    @LuaMethod(name = "cdNear", global = true)
    public static KahluaTable near(double x, double y, double z, double r,
                                 boolean wantZombies, boolean wantAnimals,
                                 boolean wantTroughs, Object dishTypeArg) {
        KahluaTable out = LuaManager.platform.newTable();
        try {
            String dishType = (dishTypeArg instanceof String) ? (String) dishTypeArg : null;

            IsoWorld world = IsoWorld.instance;
            IsoCell cell = (world == null) ? null : world.getCell();
            if (cell == null) return out;

            int cx = (int) Math.floor(x);
            int cy = (int) Math.floor(y);
            int cz = (int) Math.floor(z);
            int R = (int) Math.ceil(r);
            if (R < 0) R = 0;
            if (R > 48) R = 48;

            // one walk over the box, in the originals' order (dx outer, dy inner), caching chunk+level across consecutive squares
            KahluaTable zs = wantZombies ? LuaManager.platform.newTable() : null;
            KahluaTable as = wantAnimals ? LuaManager.platform.newTable() : null;
            // troughs and dishes in one list, troughs first within a square, as findTroughNear visits them
            KahluaTable fs = wantTroughs ? LuaManager.platform.newTable() : null;
            int nz = 0, na = 0, nf = 0;
            int lastWx = Integer.MIN_VALUE, lastWy = Integer.MIN_VALUE;
            IsoGridSquare[] lastLevel = null;
            for (int dx = -R; dx <= R; dx++) {
                int gx = cx + dx, wx = gx >> 3, lx = gx & 7;
                for (int dy = -R; dy <= R; dy++) {
                    int gy = cy + dy, wy = gy >> 3;
                    if (wx != lastWx || wy != lastWy) {
                        lastWx = wx; lastWy = wy;
                        zombie.iso.IsoChunk ch = cell.getChunkForGridSquare(gx, gy, cz);   // getChunk knows no chunk on a server
                        lastLevel = (ch != null && cz >= ch.getMinLevel() && cz <= ch.getMaxLevel()) ? ch.getSquaresForLevel(cz) : null;
                    }
                    IsoGridSquare sq = lastLevel == null ? null : lastLevel[lx + ((gy & 7) << 3)];
                    if (sq == null) continue;
                    if (zs != null) {
                        List<IsoMovingObject> mo = sq.getMovingObjects();
                        if (mo != null) for (int i = 0, n = mo.size(); i < n; i++) {
                            Object o = mo.get(i);
                            if (o instanceof IsoZombie) zs.rawset(++nz, o);
                        }
                    }
                    if (as != null) {
                        List<IsoAnimal> an = sq.getAnimals();
                        if (an != null) for (int i = 0, n = an.size(); i < n; i++) {
                            Object o = an.get(i);
                            if (o != null) as.rawset(++na, o);
                        }
                    }
                    if (fs != null) {
                        List<IsoObject> ob = objectsOf(sq);
                        if (ob != null) for (int i = 0, n = ob.size(); i < n; i++) {
                            Object o = ob.get(i);
                            if (o instanceof IsoFeedingTrough) fs.rawset(++nf, o);
                        }
                    }
                    if (fs != null && dishType != null) {
                        List<IsoWorldInventoryObject> wo = sq.getWorldObjects();
                        if (wo != null) for (int i = 0, n = wo.size(); i < n; i++) {
                            IsoWorldInventoryObject w = wo.get(i);
                            InventoryItem item = w == null ? null : w.getItem();
                            if (item != null && dishType.equals(item.getFullType())) fs.rawset(++nf, w);
                        }
                    }
                }
            }
            if (zs != null) out.rawset("zombies", zs);
            if (as != null) out.rawset("animals", as);
            if (fs != null) out.rawset("feed", fs);
        } catch (Throwable ignored) { }
        return out;
    }
}
