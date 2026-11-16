package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** What PZ Butter patches, printed once at startup: the target count and every own-vs-own overlap. */
final class PatchTable {
    private PatchTable() {}

    /** Lines without the prefix: one per unordered pair of own holders on one method where one replaces stock, then the count. */
    static List<String> report() {
        List<ModCompat.Target> ours = ModCompat.ours();
        TreeSet<String> overlaps = new TreeSet<>();
        for (String[] c : ModCompat.conflicts(ours, ours)) {
            if (c[0].compareTo(c[2]) >= 0) continue;   // drops self pairs and the mirror of each pair
            overlaps.add("patches: overlap " + c[1] + ": " + c[0] + " + " + c[2] + " (" + (c[3].equals("both") ? "both" : "one") + ")");
        }
        List<String> out = new ArrayList<>(overlaps);
        out.add("patches: " + ours.size() + " targets, " + overlaps.size() + " overlaps");
        return out;
    }

    static void init() {
        try { for (String l : report()) Log.say(l); } catch (Throwable ignored) { }
    }
}
