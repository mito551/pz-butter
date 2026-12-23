package etw.perf;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.IsoGameCharacter;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.characters.IsoZombie;

/**
 * Fast nearby-living-zombie traversal for ETW_Perf. Returns one flat Lua array
 * { zombie1, distanceSquared1, zombie2, distanceSquared2, ... } so the Lua side can run
 * the (small) per-zombie callbacks without repeating the cell/square iteration in Lua.
 */
public final class Nearby {
    private Nearby() {}

    @LuaMethod(name = "etwPerfNearbyLivingZombies", global = true)
    public static KahluaTable nearbyLivingZombies(Object playerObject, double radius) {
        KahluaTable out = LuaManager.platform.newTable();
        if (playerObject instanceof IsoGameCharacter player) scan(player, radius, out);
        return out;
    }

    /** Living zombies within radius on the player's level; out, when given, gets { zombie, distanceSquared, ... }. */
    static int scan(IsoGameCharacter player, double radius, KahluaTable out) {
        IsoCell cell = player.getCell();
        if (cell == null) return 0;

        double r = radius < 0 ? 0 : radius;
        double r2 = r * r;
        float px = player.getX();
        float py = player.getY();
        int pz = (int) Math.floor(player.getZ());
        int tileX = (int) Math.floor(px);
        int tileY = (int) Math.floor(py);
        int tr = (int) Math.ceil(r);
        int n = 0;

        for (int x = tileX - tr; x <= tileX + tr; x++) {
            for (int y = tileY - tr; y <= tileY + tr; y++) {
                IsoGridSquare square = cell.getGridSquare(x, y, pz);
                if (square == null) continue;
                java.util.List<zombie.iso.IsoMovingObject> moving = square.getMovingObjects();
                int count = moving == null ? 0 : moving.size();
                for (int i = 0; i < count; i++) {
                    Object o = moving.get(i);
                    if (!(o instanceof IsoZombie)) continue;
                    IsoZombie z = (IsoZombie) o;
                    if (z.isDead()) continue;
                    float dx = z.getX() - px;
                    float dy = z.getY() - py;
                    double d2 = dx * dx + dy * dy;
                    if (d2 <= r2) {
                        n++;
                        if (out == null) continue;
                        out.rawset(2 * n - 1, z);
                        out.rawset(2 * n, (Object) Double.valueOf(d2));
                    }
                }
            }
        }
        return n;
    }
}
