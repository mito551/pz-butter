package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** What PZ Butter patches, printed once at startup: the target count by state, every own-vs-own overlap, and on request the whole table. */
final class PatchTable {
    private PatchTable() {}

    /**
     * yielded: an owner key was forced off by modCompat. foreign: another jar patches the same method and replaces stock. on: an owner
     * key reads true (a flag) or off its default (a number, mode or text). Otherwise off.
     */
    static String state(ModCompat.Target t, List<ModCompat.Target> theirs) {
        String[] keys = t.owner().isEmpty() ? new String[0] : t.owner().split(",");
        for (String k : keys) if (Settings.forced(k)) return "yielded";
        for (ModCompat.Target o : theirs)
            if (o.replaces() && o.className().equals(t.className()) && ModCompat.nameMatches(o.methodName(), t.methodName())) return "foreign";
        for (String k : keys) if (reads(k)) return "on";
        return "off";
    }

    private static boolean reads(String k) {
        Keys.Key key = Keys.BY_NAME.get(k);
        if (key == null) return false;
        return switch (key.type()) {
            case FLAG -> Settings.flag(k);
            case NUM -> Settings.num(k, Integer.parseInt(key.dflt()), Integer.MIN_VALUE, Integer.MAX_VALUE) != Integer.parseInt(key.dflt());
            case MODE -> !Settings.mode(k).equals(key.dflt());
            case TEXT -> !Settings.text(k, key.dflt()).equals(key.dflt());
        };
    }

    /** One line per own target, sorted: patch: class.method | mode | owner keys | state. */
    static List<String> table(List<ModCompat.Target> ours, List<ModCompat.Target> theirs) {
        TreeSet<String> out = new TreeSet<>();
        for (ModCompat.Target t : ours)
            out.add("patch: " + t.className() + "." + t.methodName() + " | " + t.mode() + " | " + t.owner() + " | " + state(t, theirs));
        return new ArrayList<>(out);
    }

    /** Lines without the prefix: one per unordered pair of own holders on one method where one replaces stock, then the count. */
    static List<String> report() {
        List<ModCompat.Target> ours = ModCompat.ours();
        TreeSet<String> overlaps = new TreeSet<>();
        for (String[] c : ModCompat.conflicts(ours, ours)) {
            if (c[0].compareTo(c[2]) >= 0) continue;   // drops self pairs and the mirror of each pair
            overlaps.add("patches: overlap " + c[1] + ": " + c[0] + " + " + c[2] + " (" + (c[3].equals("both") ? "both" : "one") + ")");
        }
        int on = 0, off = 0, yielded = 0, foreign = 0;
        List<ModCompat.Target> theirs = ModCompat.theirs();
        for (ModCompat.Target t : ours) {
            switch (state(t, theirs)) {
                case "on" -> on++;
                case "yielded" -> yielded++;
                case "foreign" -> foreign++;
                default -> off++;
            }
        }
        List<String> out = new ArrayList<>(overlaps);
        out.add("patches: " + ours.size() + " targets (" + on + " on, " + off + " off, " + yielded + " yielded, " + foreign + " foreign), " + overlaps.size() + " overlaps");
        return out;
    }

    static void init() {
        try {
            if (Settings.flag("patchTable")) for (String l : table(ModCompat.ours(), ModCompat.theirs())) Log.say(l);
            for (String l : report()) Log.say(l);
        } catch (Throwable ignored) { }
    }
}
