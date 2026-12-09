package pzbutter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * luaBudgetAuto: the mod handlers luaAdvise names become rules in Zomboid/LuaBudget.properties, and stay current.
 *
 * An auto rule is three lines: a "# luaBudgetAuto" note, "#auto <value>" (the fingerprint) and "rule.N=<value>".
 * Only a rule whose value still equals its fingerprint is ours: it is re-tuned when its cost changes and removed when
 * its mod is off. Everything else (the player's rules, an auto rule the player edited or commented out) is left alone,
 * and a handler a player rule already covers gets no auto rule. Every rule ever added is remembered in
 * PZButter/luabudget-auto.txt, so one the player deleted is not added again.
 */
final class LuaBudgetAuto {
    static final String NOTE = "# luaBudgetAuto ";
    static final String PRINT = "#auto ";
    private static final Pattern RULE = Pattern.compile("^\\s*(#\\s*)?rule\\.(\\d{1,9})\\s*[=:]\\s*(.*?)\\s*$");

    /** What one call changed: the new text, and the log line (null when nothing changed). */
    record Change(String text, String said) {}

    private LuaBudgetAuto() {}

    /** The path from the mod folder on, lower case, '/' separated; null outside mods/ or with non-ASCII characters. */
    static String needleOf(String path) {
        if (path == null) return null;
        String p = path.replace('\\', '/');
        int at = p.indexOf("/mods/");
        int from = at >= 0 ? at + 6 : p.startsWith("mods/") ? 5 : -1;
        if (from < 0 || p.indexOf('/', from) <= from) return null;
        String n = p.substring(from).toLowerCase(Locale.ROOT);
        // Properties files are Latin-1 and the path ends up in one: a character it cannot hold would never match.
        for (int i = 0; i < n.length(); i++) if (n.charAt(i) > 127 || n.charAt(i) == '|') return null;
        return n;
    }

    /** N from the cost, against luaAdvise's threshold: under 2x it runs every 2nd frame, under 4x every 3rd, else every 4th. */
    static int everyFor(double msPerSec, int budgetMs) {
        return msPerSec < 2.0 * budgetMs ? 2 : msPerSec < 4.0 * budgetMs ? 3 : 4;
    }

    private static String[] parts(String value) { return value.split("\\|", -1); }

    private static String needleOfValue(String value) {
        return parts(value)[0].trim().replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    private static boolean hasEvent(String value, String event) {
        String[] p = parts(value);
        return p.length > 2 && Arrays.stream(p[2].split(",")).map(String::trim).anyMatch(event::equals);
    }

    /** The fingerprint on the line before {@code i} when line {@code i} is one of our untouched rules, else null. */
    private static String owned(List<String> lines, int i, Matcher m) {
        if (m.group(1) != null || i == 0) return null;
        String prev = lines.get(i - 1).trim();
        if (!prev.startsWith(PRINT)) return null;
        String print = prev.substring(PRINT.length()).trim();
        return print.equals(m.group(3)) ? print : null;
    }

    /** Removes our rule at line {@code i}: the rule, its fingerprint and its note. */
    private static void removeOwned(List<String> lines, int i) {
        lines.remove(i);
        lines.remove(i - 1);
        if (i >= 2 && lines.get(i - 2).trim().startsWith(NOTE)) lines.remove(i - 2);
    }

    private static List<String> split(String text) { return new ArrayList<>(Arrays.asList(text.split("\n", -1))); }

    private static String note(String what) { return NOTE + LocalDate.now() + ": " + what + ". Edit it freely; an edited rule is left alone."; }

    /**
     * Adds the rule for one handler, or re-tunes ours when N changed. {@code path} is the handler's file path,
     * {@code what} the note's text (mod, file:line, cost). {@code remembered} gains the key of a rule added.
     */
    static Change upsert(String text, String path, String event, int every, String what, Set<String> remembered) {
        String needle = needleOf(path);
        if (needle == null || !LuaBudget.ALLOWED.contains(event)) return new Change(text, null);
        String lowerPath = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String value = needle + "|" + every + "|" + event;
        List<String> lines = split(text);
        int max = 0;
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = RULE.matcher(lines.get(i));
            if (!m.matches()) continue;
            max = Math.max(max, Integer.parseInt(m.group(2)));
            String v = m.group(3);
            if (!hasEvent(v, event)) continue;
            String ours = owned(lines, i, m);
            if (ours != null) {
                if (!needleOfValue(v).equals(needle)) continue;
                if (v.equals(value)) return new Change(text, null);
                lines.set(i, "rule." + m.group(2) + "=" + value);
                lines.set(i - 1, PRINT + value);
                if (i >= 2 && lines.get(i - 2).trim().startsWith(NOTE)) lines.set(i - 2, note(what));
                return new Change(String.join("\n", lines), "rule." + m.group(2) + " re-tuned to " + value + " (was " + v + ")");
            }
            String n = needleOfValue(v);
            boolean covers = m.group(1) != null ? n.equals(needle) : !n.isEmpty() && lowerPath.contains(n);
            if (covers) return new Change(text, null);   // the player's rule, or our rule the player edited or turned off
        }
        String key = needle + "|" + event;
        if (remembered.contains(key)) return new Change(text, null);   // added once, then deleted by the player
        remembered.add(key);
        String sep = text.isEmpty() || text.endsWith("\n") ? "" : "\n";
        String rule = "rule." + (max + 1) + "=" + value;
        return new Change(text + sep + note(what) + "\n" + PRINT + value + "\n" + rule + "\n", "added " + rule);
    }

    /** Removes our rules whose mod folder is not in {@code activeFolders} (lower case), and forgets their keys. */
    static Change prune(String text, Set<String> activeFolders, Set<String> remembered) {
        if (activeFolders.isEmpty()) return new Change(text, null);   // the mod list is unknown: remove nothing
        List<String> lines = split(text);
        List<String> gone = new ArrayList<>();
        for (int i = lines.size() - 1; i >= 1; i--) {
            Matcher m = RULE.matcher(lines.get(i));
            if (!m.matches() || owned(lines, i, m) == null) continue;
            String needle = needleOfValue(m.group(3));
            String folder = needle.substring(0, Math.max(0, needle.indexOf('/')));
            if (activeFolders.contains(folder) && !LuaAdvice.profilerWrapper(needle)) continue;
            String[] p = parts(m.group(3));
            if (p.length > 2) for (String e : p[2].split(",")) remembered.remove(needle + "|" + e.trim());
            gone.add(0, "rule." + m.group(2));
            removeOwned(lines, i);
            i = Math.min(i, lines.size());
        }
        if (gone.isEmpty()) return new Change(text, null);
        return new Change(String.join("\n", lines), "removed " + String.join(", ", gone) + ": their mod is off or the file is a profiler wrapper");
    }

    // ---- files ----

    static File rulesFile() { return new File(Dirs.zomboid(), "LuaBudget.properties"); }

    static File memoryFile() { return Dirs.state("luabudget-auto.txt"); }

    private static String read(File f, String dflt) throws IOException {
        return f.exists() ? Files.readString(f.toPath(), StandardCharsets.ISO_8859_1) : dflt;
    }

    private static Set<String> readMemory(File f) throws IOException {
        Set<String> out = new LinkedHashSet<>();
        if (f.exists()) for (String l : Files.readAllLines(f.toPath(), StandardCharsets.ISO_8859_1)) if (!l.isBlank()) out.add(l.trim());
        return out;
    }

    /** Write beside, then move over: a crash mid-write leaves the old file whole. */
    private static void write(File f, String text) throws IOException {
        File dir = f.getAbsoluteFile().getParentFile();
        if (dir != null) dir.mkdirs();
        Path tmp = new File(dir, f.getName() + ".tmp").toPath();
        Files.writeString(tmp, text, StandardCharsets.ISO_8859_1);
        try { Files.move(tmp, f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(tmp, f.toPath(), StandardCopyOption.REPLACE_EXISTING); }
    }

    /** From the minute report: one rule per handler luaAdvise just named. Never throws. */
    static void named(Collection<LuaTiming.Stat> named, double seconds, int budgetMs) {
        named(named, seconds, budgetMs, rulesFile(), memoryFile());
    }

    static void named(Collection<LuaTiming.Stat> named, double seconds, int budgetMs, File rules, File memory) {
        if (named.isEmpty()) return;
        try {
            String text = read(rules, LuaBudget.DEFAULTS), start = text;
            Set<String> remembered = readMemory(memory);
            int known = remembered.size();
            double s = Math.max(1e-9, seconds);
            for (LuaTiming.Stat st : named) {
                double ms = st.ns / 1e6 / s;
                String what = String.format(Locale.ROOT, "%s %s:%d, %s ms/s in %s calls/s",
                    LuaAdvice.modOf(st.file), st.file, st.line, Fmt.f1(ms), Fmt.f1(st.calls / s));
                Change c = upsert(text, st.file, st.event, everyFor(ms, budgetMs), what, remembered);
                text = c.text();
                if (c.said() != null) Log.say("luaBudgetAuto: " + c.said() + "; takes effect at the next start");
            }
            if (!text.equals(start)) write(rules, text);
            if (remembered.size() != known) write(memory, String.join("\n", remembered) + "\n");
        } catch (Throwable t) {
            Log.say("luaBudgetAuto: could not update " + rules.getName() + ": " + t);
        }
    }

    /** At LuaBudget init, before the file is read: our rules for mods that are off go. Never throws. */
    static void prune(File rules, File memory, Collection<String> modDirs) {
        try {
            if (!rules.exists()) return;
            Set<String> folders = new LinkedHashSet<>();
            for (String d : modDirs) {
                String n = d.replace('\\', '/').replaceAll("/+$", "");
                folders.add(n.substring(n.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT));
            }
            String text = read(rules, "");
            Set<String> remembered = readMemory(memory);
            Change c = prune(text, folders, remembered);
            if (c.said() == null) return;
            write(rules, c.text());
            write(memory, String.join("\n", remembered) + (remembered.isEmpty() ? "" : "\n"));
            Log.say("luaBudgetAuto: " + c.said());
        } catch (Throwable t) {
            Log.say("luaBudgetAuto: could not prune " + rules.getName() + ": " + t);
        }
    }
}
