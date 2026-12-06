package pzbutter;

/** P5: how often the target's safety sweep (vpp.Posed.scan) runs. */
public final class VppScanRate {
    public static final AddonGate gate = AddonGate.held(VppGateConfig.CFG, "scanRate");
    public static int every = Math.max(1, Integer.getInteger("pzbutter.vpp.scanEvery", 4));
    private static int calls;

    public static boolean skip() {
        if (!gate.on) return false;
        calls = (calls + 1) % every;
        return calls != 0;
    }

    private VppScanRate() {}
}
