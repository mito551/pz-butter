package pzbutter;

/**
 * P10: world.SnowMotion.animationCondition runs on every animation-condition check of every character and reads the
 * condition's name reflectively. It returns its third argument unless animationBush(character) is true, and animationBush is
 * false for anything that is not an IsoPlayer (offsets 14-35). So for zombies the answer is the third argument; the first
 * 5000 such calls still run the original and must agree.
 */
public final class AtmAnimCond {
    private AtmAnimCond() {}

    public static final AddonGate gate = AddonGate.held(AtmGateConfig.CFG, "animCond");
    public static final AddonCheck check = new AddonCheck(gate, 5000);

    public static boolean predictsUnchanged(boolean player) { return !player; }
}
