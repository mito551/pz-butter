package pzbutter;

import java.util.Random;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

/**
 * modEventFilters, VisualSoundsKA: its OnZombieUpdate handler drops every zombie 15 tiles away or more, rolls random(0, 25 + 10 * distance)
 * for the others and shows a cue on a 1. Distance and roll are made here; on a 1 the mod's own public function gets the zombie. The mod's
 * handler is off the event, and an empty one, the marker, stands in for it: the game does not raise an event nobody listens to.
 */
public final class SoundCue {
    private SoundCue() {}

    static final Guard guard = new Guard("modEventFilters");
    /** SHA-256 of the SoundDirectionIndicatorMain.lua that was read. */
    static final String READ = "27ac5d1d609528003b617b22675769d119e390c263a568c307d80f76837e9c5a";
    static final double RANGE_SQ = 15 * 15;

    /** The empty handler on OnZombieUpdate; null while the patch is off. */
    public static volatile LuaClosure marker;
    private static LuaClosure hit;
    private static final Random random = new Random();

    /** Lua: the handler comes from the file version that was read. */
    @LuaMethod(name = "pzbSoundCueKnown", global = true)
    public static boolean known(Object handler) {
        try { return guard.arm() && Callbacks.from(handler, READ); }
        catch (Throwable t) { guard.fail(t); return false; }
    }

    /** Lua: from now on the roll is made here; onHit(zombie) is called for a zombie that gets a cue. */
    @LuaMethod(name = "pzbSoundCue", global = true)
    public static boolean start(Object empty, Object onHit) {
        if (!(empty instanceof LuaClosure m) || !(onHit instanceof LuaClosure h)) return false;
        hit = h;
        marker = m;
        return true;
    }

    /** One zombie update, before the event's handlers. */
    public static void zombie(LuaCaller caller, Object[] args) {
        try {
            if (args == null || args.length == 0 || !(args[0] instanceof IsoZombie z)) return;
            IsoPlayer p = IsoPlayer.players[0];
            if (p == null) return;
            double dx = p.getX() - z.getX(), dy = p.getY() - z.getY();
            if (rolls(dx * dx + dy * dy, random)) caller.protectedCallVoid(LuaManager.thread, hit, z);
        } catch (Exception e) { zombie.core.logger.ExceptionLogger.logException(e); }
    }

    /** The mod's test: near enough, and its random(0, n) comes out as 1. */
    static boolean rolls(double distSq, Random r) {
        return distSq < RANGE_SQ && r.nextInt((int) (25 + Math.sqrt(distSq) * 10) + 1) == 1;
    }
}
