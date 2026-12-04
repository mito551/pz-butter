package atm.perf;

/** Plan 38 T19: this add-on's settings for the kit's Gate (mod/_kit/java/kit/Gate.java, copied into this package at build time). */
final class GateConfig {
    private GateConfig() {}

    static final String TAG = "PZ Butter ATM", PREFIX = "atm";
    /** Whether the line printed when five failures turn an item off ends with {@link #suffix} too. */
    static final boolean FAIL_SUFFIX = true;

    /** A mismatch is the runtime proof failing, not a sign of another target version. */
    static String suffix(String why) { return why.startsWith("mismatch") ? "" : " (target 0.2.19 expected)"; }
}
