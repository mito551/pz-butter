package ws.perf;

/** Plan 38 T19: this add-on's settings for the kit's Gate (mod/_kit/java/kit/Gate.java, copied into this package at build time). */
final class GateConfig {
    private GateConfig() {}

    static final String TAG = "PZ Butter WindSway", PREFIX = "ws";
    /** Whether the line printed when five failures turn an item off ends with {@link #suffix} too. */
    static final boolean FAIL_SUFFIX = false;

    static String suffix(String why) { return ""; }
}
