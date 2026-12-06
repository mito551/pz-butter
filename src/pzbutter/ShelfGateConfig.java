package pzbutter;

/** The Shelf Contents 3D patch's switch (hidden key modShelfContents3D). */
final class ShelfGateConfig {
    private ShelfGateConfig() {}

    static final AddonGate.Cfg CFG = new AddonGate.Cfg("PZ Butter ShelfContents3D", "shelf", "modShelfContents3D", false, why -> "");
    static final AddonGate GATE = new AddonGate(CFG, "shelf");
}
