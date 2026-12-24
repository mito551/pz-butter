package pzbutter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.function.Function;
import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

/**
 * modEventFilters, SkullysZombieCollision: every 200 ms its UpdateCandidates reads the target and animation state of every zombie in
 * the cell (a dozen string searches each) and only then drops those beyond MaxDistSq. PZB_SkullyNear.lua hands it, through the global
 * getPlayer it asks, a zombie list without the ones it would drop. No look inside the mod's functions, so it works with pz-luajit too.
 * Of the rest it keeps only the MaxHitboxes nearest whose state is not one it leaves out: so nearest first, and the list ends once that many
 * are in that are sure to count. A zombie that might not count goes in without being counted; the mod decides on it.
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

    /** Lua: the player's cell's zombies the mod could keep, nearest first when there are more than it keeps; null when it cannot say. */
    @LuaMethod(name = "pzbSkullyNear", global = true)
    public static ArrayList<IsoZombie> near(Object player, double maxDistSq, double keep) {
        if (!guard.on || !(player instanceof IsoPlayer p)) return null;
        try { return near(p.getCell().getZombieList(), p.getX(), p.getY(), maxDistSq, Math.max(2, (int) Math.ceil(keep))); }
        catch (Throwable t) { guard.fail(t); return null; }
    }

    static ArrayList<IsoZombie> near(ArrayList<IsoZombie> all, double px, double py, double maxDistSq, int keep) {
        near.clear();
        for (int i = 0, n = all.size(); i < n; i++) {
            IsoZombie z = all.get(i);
            if (z == null || !(z.getTarget() instanceof IsoPlayer)) continue;
            double dx = z.getX() - px, dy = z.getY() - py;
            if (dx * dx + dy * dy <= maxDistSq) near.add(z);
        }
        if (near.size() <= keep) return near;
        near.sort(Comparator.comparingDouble(z -> {
            double dx = z.getX() - px, dy = z.getY() - py;
            return dx * dx + dy * dy;
        }));
        int sure = 0, end = 0;
        while (end < near.size() && sure < keep) if (sureToCount(near.get(end++))) sure++;
        near.subList(end, near.size()).clear();
        return near;
    }

    /** The action state's name; a test and the bench put a stand-in here, a bare zombie has no action context. */
    static Function<IsoZombie, String> stateName = IsoZombie::getActionStateName;
    /** State name -> does it hold one of the words for which the mod leaves a zombie out. A few dozen names. */
    private static final HashMap<String, Boolean> leftOut = new HashMap<>();
    private static final String[] WORDS = { "onground", "floor", "ragdoll", "thump", "destroy", "smash" };

    /** None of the reasons for which the mod leaves a zombie out holds; false also for some it keeps (a dead one on the floor). */
    private static boolean sureToCount(IsoZombie z) {
        if (z.isOnFloor() || z.isRagdoll() || z.getThumpTarget() != null) return false;
        String name = stateName.apply(z);
        return name == null || !leftOut.computeIfAbsent(name, s -> {
            String low = s.toLowerCase(Locale.ROOT);
            for (String w : WORDS) if (low.contains(w)) return true;
            return false;
        });
    }
}
