package vpp.perf;

// TODO: Variant rounds (V-014)
/** P3: vpp.RealCollision.ignoreSquare can only change the game's answer for a local player. */
public final class ZombieGuard {
    public static final Gate gate = new Gate("zombieGuard");
    public static final Check check = new Check(gate, 5000);

    /** true: the original would answer with the game's own value. */
    public static boolean predicts(boolean isPlayer, boolean isLocal) { return !isPlayer || !isLocal; }

    private ZombieGuard() {}
}
