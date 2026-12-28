package pzbutter;

/**
 * Viewpoint keeps its 3D world built while the isometric view shows (IsoUpkeep.frame), in every frame, though a switch of the view takes what is up
 * to 2 s old: 3.9 to 5.5 % of the game thread with a full list of mods at 76 fps (2026-12-28). Here at most 30 times a second. A switch to the 3D
 * view needs nothing from here: that view's own frame does all of the work.
 * Off: {@code -Dpzbutter.vp.isoUpkeepRate=false} or {@code overrides=-vp.isoUpkeepRate}.
 */
public final class VpIsoUpkeep {
    private VpIsoUpkeep() {}

    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "isoUpkeepRate");
    static final long EVERY_NS = 33_000_000L;
    /** Game thread. */
    private static long last = System.nanoTime() - EVERY_NS;

    /** IsoUpkeep.frame entry: true when the last one is younger than 33 ms. */
    public static boolean skip(long now) {
        if (gate.on && now - last < EVERY_NS) return true;
        last = now;
        return false;
    }
}
