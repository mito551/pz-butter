package pzbutter;

// TODO: Variant rounds (V-014)
/** P3: vpp.RealCollision.ignoreSquare can only change the game's answer for a local player. */
public final class VppZombieGuard {
    public static final AddonGate gate = new AddonGate(VppGateConfig.CFG, "zombieGuard");
    public static final AddonCheck check = new AddonCheck(gate, 5000);

    /** true: the original would answer with the game's own value. */
    public static boolean predicts(boolean isPlayer, boolean isLocal) { return !isPlayer || !isLocal; }

    private VppZombieGuard() {}
}
