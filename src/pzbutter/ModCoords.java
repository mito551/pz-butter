package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Lifecycle of the three yield coordinators (pz-luajit, Lugli, Chad): which keys they may switch off, their launcher-json edits, and
 * their premain and main steps, in one place. Preload, ModCompat, Settings and JvmJson ask here instead of naming each coordinator.
 * LimbsCoord, RealWaterCoord and GameCompat have other protocols and stay out.
 */
public final class ModCoords {
    private ModCoords() {}

    /** Who keeps a part both mods have: ours, theirs, both, or neither of theirs (their part is switched off whatever we do). */
    enum Winner { OURS, THEIRS, BOTH, THEIRS_OFF }

    /** One part of another mod and our keys that do the same work. */
    record Row(String part, List<String> ourKeys, Winner winner, String why) {}

    /**
     * The one stand-down rule: our keys of every OURS or THEIRS row whose other part runs. theirsOn answers null when it cannot tell, which
     * counts as running. OURS stands down too: two of the same part never run at once, also in the launch before theirs is switched off.
     */
    static Set<String> standDown(List<Row> rows, Function<Row, Boolean> theirsOn) {
        var out = new TreeSet<String>();
        for (Row r : rows) {
            if (r.winner() != Winner.OURS && r.winner() != Winner.THEIRS) continue;
            Boolean on = theirsOn.apply(r);
            if (on == null || on) out.addAll(r.ourKeys());
        }
        return out;
    }

    /** The rows whose other part we switch off: ours wins with one of our keys on, and every THEIRS_OFF row. */
    static List<Row> switchOff(List<Row> rows, Predicate<String> ourKeyOn) {
        return rows.stream().filter(r -> r.winner() == Winner.THEIRS_OFF
            || r.winner() == Winner.OURS && r.ourKeys().stream().anyMatch(ourKeyOn)).toList();
    }

    /** Premain, once: Chad, then pz-luajit (forces the yield keys before any rewrite arms), then Lugli (writes its off values before any package application). */
    static void premainAll() {
        ChadCoord.premain();
        LuajitCoord.premain();
        LugliCoord.premain();
    }

    /** Main, once, before the modCompat=off early return: the yield must be forced again after Main's Settings.load, and with off these never ran (R-294). */
    static void mainAll() {
        LuajitCoord.main();
        LugliCoord.main();
        ChadCoord.main();
    }

    /** Every key a coordinator may switch off after premain (WovenJar's staleness check reads them before that). */
    public static Set<String> coordinatedKeys() {
        var out = new HashSet<String>();
        for (var r : LugliCoord.TABLE) out.addAll(r.ourKeys());
        for (var r : ChadCoord.TABLE) out.addAll(r.ourKeys());
        out.addAll(LuajitCoord.YIELD);
        return out;
    }

    /** The launcher-json edits of the coordinators, in the order JvmJson applies them. */
    static List<JvmJson.Edit> jsonEdits() {
        List<JvmJson.Edit> out = new ArrayList<>();
        out.add(ChadCoord.edit());
        out.add(LugliCoord.edit());
        return out;
    }

    /** "part=side,part=side" (the dev override strings): each pair through parse, which answers null for an unknown side. Keys are trimmed and lower-cased. */
    static <E> Map<String, E> parseSideOverrides(String raw, Function<String, E> parse) {
        Map<String, E> out = new HashMap<>();
        if (raw == null) return out;
        for (String pair : raw.split(",")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            E side = parse.apply(pair.substring(eq + 1).trim().toLowerCase(Locale.ROOT));
            if (side != null) out.put(pair.substring(0, eq).trim().toLowerCase(Locale.ROOT), side);
        }
        return out;
    }
}
