package pzbutter;

/** What the Viewpoint patch's units need beside {@link AddonGate}: a gap unit is held and stays off while PZViewpointOptimizer is installed. */
final class VpGates {
    private VpGates() {}

    static AddonGate gap(String name) {
        AddonGate g = AddonGate.held(VpGateConfig.CFG, name);
        if (g.on && !gapOn(true, optimizerPresent())) g.off("PZViewpointOptimizer is installed");
        return g;
    }

    /** A unit runs only when its switch is set and the optimizer mod is absent. */
    static boolean gapOn(boolean property, boolean optimizer) { return property && !optimizer; }

    /** True when the PZViewpointOptimizer mod is on the classpath. */
    static boolean optimizerPresent() {
        try { AddonGate.cls("pz.viewpoint.optimizer.OptimizerConfig"); return true; }
        catch (ClassNotFoundException e) { return false; }
    }
}
