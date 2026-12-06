package pzbutter;

/** Plan 38 T19: this add-on's settings for the kit's AddonGate (mod/_kit/java/kit/AddonGate.java, copied into this package at build time). */
final class VhGateConfig {
    private VhGateConfig() {}

    static final String TAG = "PZ Butter VH", PREFIX = "vh";
    /** Whether the line printed when five failures turn an item off ends with {@link #suffix} too. */
    static final boolean FAIL_SUFFIX = true;

    static String suffix(String why) { return " (target 0.2.19 expected)"; }

    static final AddonGate.Cfg CFG = new AddonGate.Cfg(TAG, PREFIX, "modViewpointVehicleHandling", FAIL_SUFFIX, VhGateConfig::suffix);
}
