package pzbutter;

import java.util.Locale;
import java.util.Map;

/**
 * preset (O6): one line that stands for a few existing settings. A preset only fills a key still at its default, so what the
 * player set stays. {@code auto} takes low on a machine with 8 GB of memory or 4 threads or less, else balanced.
 */
final class Presets {
    private Presets() {}

    static final Map<String, String> LOW = Map.of("textureCap", "128", "numberZombiesBlended", "8", "zombieLodDynamic", "true",
        "bakeMipLevels", "3", "corpseFliesCap", "true");
    static final Map<String, String> BALANCED = Map.of("numberZombiesBlended", "12", "zombieLodDynamic", "true", "bakeMipLevels", "3");
    static final Map<String, String> FPS = Map.of("textureCap", "256", "numberZombiesBlended", "10", "zombieLodDynamic", "true",
        "bakeMipLevels", "3", "cutawayRadius", "6", "chunkHandoffFrameBudgetUs", "2500");

    static String classify(long ramMb, int threads) { return ramMb <= 8192 || threads <= 4 ? "low" : "balanced"; }

    private static volatile boolean said;

    static Map<String, String> bundle(String preset) {
        Map<String, String> b = fills(preset);
        if (!said && !b.isEmpty()) { said = true; Log.say("preset " + preset.trim() + " fills what is at its default: " + b); }
        return b;
    }

    private static Map<String, String> fills(String preset) {
        if (preset == null) return Map.of();
        return switch (preset.trim().toLowerCase(Locale.ROOT)) {
            case "low" -> LOW;
            case "balanced" -> BALANCED;
            case "fps" -> FPS;
            case "auto" -> fills(Auto.NAME);
            default -> Map.of();
        };
    }

    private static final class Auto {
        static final String NAME = classify(ramMb(), Runtime.getRuntime().availableProcessors());

        private static long ramMb() {
            try {
                return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean())
                    .getTotalMemorySize() >> 20;
            } catch (Throwable t) {
                return Long.MAX_VALUE;   // unknown: the thread count decides
            }
        }
    }
}
