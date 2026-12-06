package pzbutter;

/** The Viewpoint patch's switch (hidden key modViewpoint); its held items also answer to +vp.&lt;item&gt; in overrides. */
final class VpGateConfig {
    private VpGateConfig() {}

    static final AddonGate.Cfg CFG = new AddonGate.Cfg("PZ Butter Viewpoint", "vp", "modViewpoint", false, why -> "");
}
