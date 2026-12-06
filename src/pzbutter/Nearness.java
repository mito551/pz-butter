package pzbutter;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoMovingObject;

/**
 * C4: the nearest local player to an object, written once (it was four loops with three rules). No per-frame cache: the loops
 * run over at most four players, a map lookup costs more (audit N-01, D-034).
 */
final class Nearness {
    private Nearness() {}

    // TODO: Variant rounds (V-033)
    /**
     * The smallest squared 2D distance from {@code o} to a non-null player among the first {@code limit} slots,
     * {@code Float.MAX_VALUE} when there is none. {@code skipDead} leaves out dead players.
     */
    static float distSq(IsoMovingObject o, boolean skipDead, int limit) {
        IsoPlayer[] ps = IsoPlayer.players;
        float best = Float.MAX_VALUE;
        if (ps == null) return best;
        float ox = o.getX(), oy = o.getY();
        for (int i = 0; i < limit && i < ps.length; i++) {
            IsoPlayer p = ps[i];
            if (p == null || skipDead && p.isDead()) continue;
            float dx = p.getX() - ox, dy = p.getY() - oy;
            float d = dx * dx + dy * dy;
            if (d < best) best = d;
        }
        return best;
    }

    /** {@link #distSq} over every local player, as a length: {@code Float.MAX_VALUE} when there is none. */
    static float dist(IsoMovingObject o, boolean skipDead) {
        float d2 = distSq(o, skipDead, IsoPlayer.numPlayers);
        return d2 == Float.MAX_VALUE ? d2 : (float) Math.sqrt(d2);
    }

    /**
     * The game's own metric ({@code IsoMovingObject.DistTo}, |dx| + |dy|) to the nearest non-null player, {@code Float.MAX_VALUE}
     * when there is none.
     */
    static float distTo(IsoMovingObject o) {
        IsoPlayer[] ps = IsoPlayer.players;
        float best = Float.MAX_VALUE;
        if (ps == null) return best;
        for (int i = 0, n = IsoPlayer.numPlayers; i < n && i < ps.length; i++) {
            IsoPlayer p = ps[i];
            if (p == null) continue;
            float d = o.DistTo(p);
            if (d < best) best = d;
        }
        return best;
    }

    /** True when {@code o} is one of the local players. */
    static boolean isLocalPlayer(IsoMovingObject o) {
        IsoPlayer[] ps = IsoPlayer.players;
        if (ps == null) return false;
        for (int i = 0, n = IsoPlayer.numPlayers; i < n && i < ps.length; i++) if (ps[i] == o) return true;
        return false;
    }
}
