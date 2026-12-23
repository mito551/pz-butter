package pzbutter;

import java.util.ArrayList;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.LuaClosure;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

/**
 * modEventFilters, SkullysZombieCollision: every 200 ms its UpdateCandidates reads the target and animation state of every zombie in
 * the cell (a dozen string searches each) and only then drops those beyond MaxDistSq. PZB_SkullyNear.lua hands it, through the global
 * getPlayer it asks, a zombie list without the ones it would drop. No look inside the mod's functions, so it works with pz-luajit too.
 */
public final class SkullyNear {
    private SkullyNear() {}

    static final Guard guard = new Guard("modEventFilters");
    /** SHA-256 of the ZombieHitboxCollision.lua that was read: another version may ask the player for more than the stand-in answers. */
    static final String READ = "9e196f9b7f4fe050fe6a7110add392cbb823f10efa13f0359a144a71c4ce565d";
    private static final ArrayList<IsoZombie> near = new ArrayList<>();

    /** Lua: the handler comes from the file version that was read. */
    @LuaMethod(name = "pzbSkullyKnown", global = true)
    public static boolean known(Object handler) {
        try {
            return guard.arm() && handler instanceof LuaClosure c && READ.equals(Callbacks.sha256(GameCompat.fullName(c.prototype)));
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** Lua: the player's cell's zombies the mod would not drop for target or distance, in the cell's order; null when it cannot say. */
    @LuaMethod(name = "pzbSkullyNear", global = true)
    public static ArrayList<IsoZombie> near(Object player, double maxDistSq) {
        if (!guard.on || !(player instanceof IsoPlayer p)) return null;
        try { return near(p.getCell().getZombieList(), p.getX(), p.getY(), maxDistSq); }
        catch (Throwable t) { guard.fail(t); return null; }
    }

    static ArrayList<IsoZombie> near(ArrayList<IsoZombie> all, double px, double py, double maxDistSq) {
        near.clear();
        for (int i = 0, n = all.size(); i < n; i++) {
            IsoZombie z = all.get(i);
            if (z == null || !(z.getTarget() instanceof IsoPlayer)) continue;
            double dx = z.getX() - px, dy = z.getY() - py;
            if (dx * dx + dy * dy <= maxDistSq) near.add(z);
        }
        return near;
    }
}
