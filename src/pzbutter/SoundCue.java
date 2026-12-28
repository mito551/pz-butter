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
    static final float RANGE_F = 15f;
    static final float RANGE_SQ_F = 225f;

    /** The empty handler on OnZombieUpdate; null while the patch is off. */
    public static volatile LuaClosure marker;
    private static LuaClosure hit;
    /** Non-atomic splitmix64/xorshift64* state (game thread only): avoids java.util.Random AtomicLong CAS per zombie. */
    private static long rngState = 0x9E3779B97F4A7C15L ^ System.nanoTime();

    private static int nextIntFast(int bound) {
        long x = rngState;
        x ^= x >>> 12;
        x ^= x << 25;
        x ^= x >>> 27;
        rngState = x;
        long m = (x * 0x2545F4914F6CDD1DL) >>> 32;
        return (int) ((m * bound) >>> 32);
    }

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
            float dx = p.getX() - z.getX();
            if (dx >= RANGE_F || dx <= -RANGE_F) return;
            float dy = p.getY() - z.getY();
            if (dy >= RANGE_F || dy <= -RANGE_F) return;
            float d2 = dx * dx + dy * dy;
            if (d2 < RANGE_SQ_F && nextIntFast((int) (25.0 + Math.sqrt(d2) * 10.0) + 1) == 1) {
                caller.protectedCallVoid(LuaManager.thread, hit, z);
            }
        } catch (Exception e) { zombie.core.logger.ExceptionLogger.logException(e); }
    }

    /** Fast non-atomic roll used in production and benchmarks. */
    static boolean rollsFast(float distSq) {
        return distSq < RANGE_SQ_F && nextIntFast((int) (25.0 + Math.sqrt(distSq) * 10.0) + 1) == 1;
    }

    /** The mod's test: near enough, and its random(0, n) comes out as 1. */
    static boolean rolls(double distSq, Random r) {
        return distSq < RANGE_SQ && r.nextInt((int) (25 + Math.sqrt(distSq) * 10) + 1) == 1;
    }
}
