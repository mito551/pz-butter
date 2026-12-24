package pzbutter;

import java.util.ArrayList;
import se.krka.kahlua.integration.annotations.LuaMethod;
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
    /** The same for the TrippingZombiesBridge.lua whose wrapper runs the handler between Real Limbs' begin and end; neither asks for the player. */
    static final String READ_BRIDGE = "89acaa7090232cd8f09f47843fa56c1fbcb555565f0d3d129828ccc40bca3960";
    private static final ArrayList<IsoZombie> near = new ArrayList<>();
    static { WorldExit.join("modEventFilters", near::clear).holds(near::size); }

    /**
     * Lua: the mod's OnPlayerUpdate handler, when it comes from the file version that was read; false for another version, null when there
     * is none. Taken from the event itself: the mod's file is a shared one and can load before PZ Butter's handler census.
     */
    @LuaMethod(name = "pzbSkullyHandler", global = true)
    public static Object handler() { return find("ZombieHitboxCollision.lua", READ); }

    /** Lua: the same for Tripping Zombies' wrapper, which takes the handler's place in the event at the start of a game with Real Limbs. */
    @LuaMethod(name = "pzbSkullyWrapper", global = true)
    public static Object wrapper() { return find("TrippingZombiesBridge.lua", READ_BRIDGE); }

    private static Object find(String file, String sha) {
        try {
            if (!guard.arm()) return null;
            Object fn = Callbacks.find("OnPlayerUpdate", file);
            return fn == null ? null : Callbacks.from(fn, sha) ? fn : (Object) Boolean.FALSE;
        } catch (Throwable t) { guard.fail(t); return null; }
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
