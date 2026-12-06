package pzbutter;

/** The Xen's Enhanced GUI + Viewpoint patch's switch (hidden key modXensEnhancedGUIViewpoint). */
final class XegGateConfig {
    private XegGateConfig() {}

    static final AddonGate.Cfg CFG = new AddonGate.Cfg("PZ Butter XEG", "xeg", "modXensEnhancedGUIViewpoint", false, why -> "");
    static final AddonGate GATE = new AddonGate(CFG, "xegLookup");
}
