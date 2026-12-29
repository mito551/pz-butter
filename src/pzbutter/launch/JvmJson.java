package pzbutter;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * jvmJson (inspired by PZO): once per launch a daemon thread edits the launcher JSON's vmArgs arrays for the next launch.
 * Every edit marks its arrays with {@code -Dpzbutter.<marker>=1}, so a later run can undo exactly its own entries.
 * With jvmJson off the writer only undoes. Ponytail: a flat string-array editor, no JSON parser; the stock launcher's
 * vmArgs are flat string arrays. Anything else is left unwritten and logged.
 */
final class JvmJson {
    private JvmJson() {}

    /**
     * playerHas: an item that makes us add nothing. The marker item carries exactly what we added
     * ({@code -Dpzbutter.<marker>=a,b}), so an undo removes those items and nothing the player changed since.
     */
    record Edit(String marker, List<String> add, Predicate<String> playerHas, Predicate<String> requires, Predicate<String> removes) {
        Edit(String marker, List<String> add, Predicate<String> playerHas) { this(marker, add, playerHas, null, null); }
        String markerPrefix() { return "-Dpzbutter." + marker + "="; }
    }

    // ---- pure edit ----

    /**
     * The heap and AOT edits look at the whole file: a player's -Xmx (or classpath, or AOT flag) in the top-level array must keep us out of the nested per-platform arrays
     * too (they may be appended after it and would override it). Our own items, listed in the marker, do not count.
     */
    private static List<Edit> heapGlobal(String json, List<Edit> edits) {
        List<String> all = new ArrayList<>(), ours = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"((?:[^\"\\\\]++|\\\\.)*+)\"").matcher(json);
        while (m.find()) all.add(unescape(m.group(1)));
        for (Edit e : edits) {
            if (!global(e)) continue;
            for (String v : all) if (v.startsWith(e.markerPrefix())) ours.addAll(List.of(v.substring(e.markerPrefix().length()).split(",")));
        }
        List<Edit> out = new ArrayList<>(edits.size());
        for (Edit e : edits) {
            boolean player = false;
            if (global(e) && !e.add().isEmpty())
                for (String v : all) if (!listed(ours, v) && !v.startsWith("-Dpzbutter.") && e.playerHas().test(v)) { player = true; break; }
            out.add(player ? undoOnly(e) : e);
        }
        return out;
    }

    private static boolean global(Edit e) { return e.marker().equals("heap") || e.marker().equals("aot"); }

    private static Edit undoOnly(Edit e) { return new Edit(e.marker(), List.of(), e.playerHas(), null, null); }

    /** True when position k of the file is directly in the outer object, not inside a platform's own block. */
    private static boolean topLevel(String s, int k) {
        int depth = 0;
        for (int i = 0; i < k; i++) {
            char c = s.charAt(i);
            if (c == '"') i = stringEnd(s, i);
            else if (c == '{') depth++;
            else if (c == '}') depth--;
        }
        return depth == 1;
    }

    static String apply(String json, List<Edit> edits) {
        edits = heapGlobal(json, edits);
        StringBuilder out = new StringBuilder(json.length() + 128);
        int pos = 0;
        while (true) {
            int k = json.indexOf("\"vmArgs\"", pos);
            if (k < 0) break;
            int i = k + 8;
            while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
            if (i >= json.length() || json.charAt(i) != ':') throw new IllegalArgumentException("vmArgs without a colon");
            i++;
            while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
            if (i >= json.length() || json.charAt(i) != '[') throw new IllegalArgumentException("vmArgs is not an array");
            int end = arrayEnd(json, i);
            // AOT flags and the classpath go into the top array only: the launcher appends the platform's array to it
            List<Edit> here = topLevel(json, k) ? edits : edits.stream().map(e -> e.marker().equals("aot") ? undoOnly(e) : e).toList();
            out.append(json, pos, i + 1).append(editArray(json.substring(i + 1, end), here));
            pos = end;
        }
        out.append(json, pos, json.length());
        return out.length() == json.length() && out.toString().equals(json) ? json : out.toString();
    }

    private static int arrayEnd(String s, int open) {
        for (int i = open + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') { i = stringEnd(s, i); }
            else if (c == ']') return i;
            else if (c == '[' || c == '{') throw new IllegalArgumentException("vmArgs holds a nested value");
        }
        throw new IllegalArgumentException("vmArgs array not closed");
    }

    private static int stringEnd(String s, int open) {
        for (int i = open + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') i++;
            else if (c == '"') return i;
        }
        throw new IllegalArgumentException("unterminated string");
    }

    private static String unescape(String raw) {
        if (raw.indexOf('\\') < 0) return raw;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 >= raw.length()) { b.append(c); continue; }
            char n = raw.charAt(++i);
            switch (n) {
                case 'n' -> b.append('\n'); case 'b' -> b.append('\b'); case 'f' -> b.append('\f'); case 't' -> b.append('\t'); case 'r' -> b.append('\r');
                case 'u' -> { b.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16)); i += 4; }
                default -> b.append(n);
            }
        }
        return b.toString();
    }

    private static String quote(String v) { return '"' + v.replace("\\", "\\\\").replace("\"", "\\\"") + '"'; }

    /** body = text between the brackets. Keeps untouched items' raw text and the file's layout. */
    private static String editArray(String body, List<Edit> edits) {
        List<String> raw = new ArrayList<>(), val = new ArrayList<>();
        String lead = "", tail;
        int i = 0, n = body.length();
        while (i < n && Character.isWhitespace(body.charAt(i))) i++;
        String firstWs = body.substring(0, i);
        int lastEnd = i;
        while (i < n) {
            char c = body.charAt(i);
            if (c == '"') {
                int e = stringEnd(body, i);
                raw.add(body.substring(i, e + 1)); val.add(unescape(body.substring(i + 1, e)));
                i = lastEnd = e + 1;
            } else if (c == ',' || Character.isWhitespace(c)) i++;
            else throw new IllegalArgumentException("vmArgs holds a non-string");
        }
        tail = body.substring(lastEnd);
        String sep = raw.size() > 1 ? ",\n" : ",";   // refined below from the file's own layout
        if (raw.size() > 1) {
            int a = body.indexOf(raw.get(0)) + raw.get(0).length(), b = body.indexOf(raw.get(1), a);
            sep = body.substring(a, b);
        } else if (!firstWs.isEmpty()) sep = "," + firstWs;
        lead = firstWs;
        boolean changed = false;
        for (Edit e : edits) {   // pass 1: undo every edit, so the re-add below keeps a stable order
            String was = "-Dpzbutter." + e.marker() + ".was=";
            for (int j = val.size() - 1; j >= 0; j--) {
                String v = val.get(j);
                boolean isWas = v.startsWith(was);
                if (!isWas && !v.startsWith(e.markerPrefix())) continue;
                val.remove(j); raw.remove(j); changed = true;
                List<String> items = List.of(v.substring((isWas ? was : e.markerPrefix()).length()).split(","));
                if (isWas) { for (String x : items) if (!x.isEmpty()) { val.add(x); raw.add(quote(x)); } }
                else for (int q = val.size() - 1; q >= 0; q--) if (listed(items, val.get(q))) { val.remove(q); raw.remove(q); }
                j = Math.min(j, val.size());
            }
        }
        for (Edit e : edits) {   // pass 2: apply
            if (e.add().isEmpty()) continue;
            boolean player = false, needs = e.requires() == null;
            for (String v : val) {
                if (e.playerHas().test(v)) { player = true; break; }
                if (!needs && e.requires().test(v)) needs = true;
            }
            if (player || !needs) continue;
            if (e.removes() != null) {
                changed = true;
                List<String> gone = new ArrayList<>();
                for (int j = val.size() - 1; j >= 0; j--) if (e.removes().test(val.get(j))) { gone.add(0, val.remove(j)); raw.remove(j); }
                if (!gone.isEmpty()) { String w = "-Dpzbutter." + e.marker() + ".was=" + String.join(",", gone); val.add(w); raw.add(quote(w)); }
            }
            List<String> added = new ArrayList<>();
            for (String a2 : e.add()) if (!val.contains(a2)) added.add(a2);   // an equal item of the player's stays theirs: not added, not listed, never undone
            if (added.isEmpty()) continue;
            for (String a2 : added) {
                int at = a2.startsWith("-javaagent:" + WovenGuard.JAR) ? 0 : val.size();   // before any agent that needs the saved jar's classes (C-521)
                val.add(at, a2); raw.add(at, quote(a2));
            }
            String mk = e.markerPrefix() + String.join(",", added.stream().map(JvmJson::shortKey).toList());
            val.add(mk); raw.add(quote(mk));
            changed = true;
        }
        if (!changed) return body;
        return raw.isEmpty() ? "" : lead + String.join(sep, raw) + tail;
    }

    /** A long item (the class path) is listed in its marker by its first 40 characters, not copied: the copy doubled the command line. */
    private static final int LONG_ITEM = 200, KEY_LEN = 40;

    static String shortKey(String item) {
        return item.length() > LONG_ITEM && !item.substring(0, KEY_LEN).contains(",") ? "@" + item.substring(0, KEY_LEN) : item;
    }

    private static boolean listed(List<String> items, String v) {
        if (items.contains(v)) return true;
        return v.length() > LONG_ITEM && items.contains(shortKey(v));
    }

    // ---- file ----

    /** The rename step; tests swap it to simulate Proton refusing a rename over a file the launcher holds open. */
    interface Mover { void move(Path from, Path to) throws IOException; }
    static Mover mover = (from, to) -> {
        try { Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(from, to, StandardCopyOption.REPLACE_EXISTING); }
    };

    /** Backs the file up once, writes a temp file beside it, reads it back, then renames over the original. */
    static void writeAtomic(Path file, String text) throws IOException {
        Path bak = file.resolveSibling(file.getFileName() + ".pzbutter.bak");
        if (!Files.exists(bak)) Files.copy(file, bak);
        Path tmp = file.resolveSibling(file.getFileName() + ".pzbutter.tmp");
        Files.writeString(tmp, text);
        if (!Files.readString(tmp).equals(text)) { Files.deleteIfExists(tmp); throw new IOException("read-back mismatch"); }
        try { mover.move(tmp, file); }
        catch (AccessDeniedException e) {
            // Proton: the launcher holds the json open, so a rename over it is refused; write in place (the .pzbutter.bak above is the safety net)
            Files.writeString(file, text);   // an IOException here propagates: callers (JvmJson.run, ZbOrder) already catch it and leave the file alone
            if (!Files.readString(file).equals(text)) throw new IOException("read-back mismatch");
            Files.deleteIfExists(tmp);
            Log.say("jvmJson: rename refused (" + e.getMessage() + "), wrote " + file.getFileName() + " in place");
        }
    }

    /** Reads, edits, writes only when the text changed. Missing or unparsable file: logged or silent, never written. */
    /** Dry run of an edit's flags against the file's classpath (init installs JvmPreflight; tests leave the accepting default). */
    static java.util.function.BiPredicate<List<String>, List<String>> preflight = (flags, cp) -> true;

    static boolean run(Path file, List<Edit> edits) {
        try {
            if (!Files.isRegularFile(file)) return false;
            String old = Files.readString(file), nu = apply(old, launcherItems(file, edits));
            if (System.getProperty("pzbutter.harness") == null && ours(old, edits)) keepGood(file, old);
            if (nu == old) return false;
            nu = apply(old, sized(old, launcherItems(file, checked(old, edits))));
            if (nu.equals(old)) return false;
            writeAtomic(file, nu);
            Log.say("jvmJson: wrote " + file.getFileName() + " for the next launch");
            return true;
        } catch (IOException | RuntimeException e) {
            Log.say("jvmJson: " + file.getFileName() + " left alone: " + e);
            return false;
        }
    }

    /** Only a file we edit (or may edit now) is worth a last-known-good copy: one of our markers is in it, or an edit adds something. */
    private static boolean ours(String text, List<Edit> edits) {
        for (Edit e : edits) if (!e.add().isEmpty() || text.contains("\"" + e.markerPrefix())) return true;
        return false;
    }

    /** The file as it stands started this JVM, so it is good: keep it beside the file as the last known good copy. */
    private static void keepGood(Path file, String text) {
        try {
            Path good = file.resolveSibling(file.getFileName() + ".pzbutter.good");
            if (!Files.isRegularFile(good) || !Files.readString(good).equals(text)) Files.writeString(good, text);
        } catch (IOException | RuntimeException e) { Log.say("jvmJson: last known good copy failed: " + e); }
    }

    /** Windows refuses a command line over 32,767 characters, and the launcher joins the top vmArgs with the platform's: stay well under. */
    static final int CMDLINE_LIMIT = 28_000;

    /** Characters the vmArgs of the top array plus the longest nested one put on the command line (each item quoted, one space). */
    static int cmdLineChars(String json) {
        java.util.List<Integer> sizes = new ArrayList<>();
        int pos = 0;
        while (true) {
            int k = json.indexOf("\"vmArgs\"", pos);
            if (k < 0) break;
            int i = json.indexOf('[', k), end = arrayEnd(json, i), n = 0;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"((?:[^\"\\\\]++|\\\\.)*+)\"").matcher(json.substring(i + 1, end));
            while (m.find()) n += unescape(m.group(1)).length() + 3;
            sizes.add(n);
            pos = end;
        }
        if (sizes.isEmpty()) return 0;
        return sizes.get(0) + sizes.subList(1, sizes.size()).stream().mapToInt(Integer::intValue).max().orElse(0);
    }

    /** An edit that would push the command line over the limit is dropped, biggest first (the woven class path, 2026-12-13: no start). */
    static List<Edit> sized(String json, List<Edit> edits) {
        List<Edit> cur = edits;
        while (cmdLineChars(apply(json, cur)) > CMDLINE_LIMIT) {
            int big = -1, bigLen = 0;
            for (int i = 0; i < cur.size(); i++) {
                int len = cur.get(i).add().stream().mapToInt(String::length).sum();
                if (len > bigLen) { big = i; bigLen = len; }
            }
            if (big < 0) break;
            Edit e = cur.get(big);
            Log.say("jvmJson: " + e.marker() + " not written, the launcher command line would pass " + CMDLINE_LIMIT + " characters (Windows refuses 32767): " + bigLen + " characters for it");
            cur = new ArrayList<>(cur);
            cur.set(big, new Edit(e.marker(), List.of(), e.playerHas(), null, null));
        }
        return cur;
    }

    /** ProjectZomboid64.exe prints each vmArgs item through a 1,024-byte buffer and ends itself when one does not fit (990 characters start, 1,020 do not). */
    static final int ITEM_LIMIT = 950;
    static boolean windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");

    /**
     * For the Windows launcher: a class path over the limit goes into an options file beside the json, which Java reads itself. In the game
     * folder and by its bare name, like the launcher's own class path: clearing the Zomboid folder must not take it away. Any other edit with
     * an over-long item is left out.
     */
    static List<Edit> launcherItems(Path file, List<Edit> edits) throws IOException {
        if (!windows) return edits;
        List<Edit> out = new ArrayList<>(edits.size());
        for (Edit e : edits) {
            List<String> add = new ArrayList<>(e.add());
            Predicate<String> has = e.playerHas();
            for (int i = 0; i < add.size(); i++) {
                String item = add.get(i);
                if (!item.startsWith("-Djava.class.path=") || fits(item)) continue;
                String name = file.getFileName().toString().replace(".json", "") + ".pzbutter.opts", text = '"' + item + "\"\n";
                Path opts = file.resolveSibling(name), tmp = file.resolveSibling(name + ".tmp");
                if (!Files.isRegularFile(opts) || !Files.readString(opts).equals(text)) { Files.writeString(tmp, text); mover.move(tmp, opts); }
                add.set(i, "-XX:VMOptionsFile=" + name);
                has = has.or(a -> a.startsWith("-XX:VMOptionsFile="));   // Java takes only one
            }
            boolean ok = fits(e.markerPrefix() + String.join(",", add.stream().map(JvmJson::shortKey).toList())) && add.stream().allMatch(JvmJson::fits);
            if (!ok) Log.say("jvmJson: " + e.marker() + " not written, the Windows launcher does not start with an entry over " + ITEM_LIMIT + " characters");
            out.add(ok ? new Edit(e.marker(), add, has, e.requires(), e.removes()) : undoOnly(e));
        }
        return out;
    }

    private static boolean fits(String item) { return item.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= ITEM_LIMIT; }

    /** Edits whose flags a dry run refuses become undo-only. One run for all of them; one per edit only when that fails. */
    static List<Edit> checked(String json, List<Edit> edits) {
        List<String> cp = JvmFlags.classpath(json), all = new ArrayList<>();
        for (Edit e : edits) all.addAll(e.add());
        if (all.isEmpty() || preflight.test(all, cp)) return edits;
        List<Edit> out = new ArrayList<>(edits.size());
        for (Edit e : edits) {
            if (e.add().isEmpty() || preflight.test(e.add(), cp)) out.add(e);
            else {
                Log.say("jvmJson: " + e.marker() + " not written, the JVM refused its flags " + e.add() + (JvmPreflight.why.isEmpty() ? "" : " (" + JvmPreflight.why + ")"));
                out.add(new Edit(e.marker(), List.of(), e.playerHas(), null, null));
            }
        }
        return out;
    }

    // ---- the heap rule ----

    /** C-303: the game's own launcher file ships this heap; the full mod list ran out of it (2026-12-13). It is the game's value, not the player's: replaced, kept in the .was marker. */
    static final String STOCK_HEAP = "-Xmx3072m";

    static boolean heapPlayerHas(String a) {
        return !a.equals(STOCK_HEAP) && (a.startsWith("-Xmx") || a.startsWith("-Xms") || a.startsWith("-XX:MaxRAMPercentage") || a.startsWith("-XX:InitialRAMPercentage"));
    }

    /**
     * C-286: on <= 16 GiB RAM machines, half of RAM (~8 GiB) plus off-heap buffers + Proton/GL pushes the host into swap; cap at min(5120, ram/3).
     * Never under the game's own 3 GB: the key is on by default since 2026-12-26 and must not take memory from an 8 GB machine.
     */
    static long heapMb(long ramMb) { return ramMb <= 17_408 ? Math.max(3072, Math.min(5120, ramMb / 3)) : ramMb / 2; }

    static Edit heapEdit(long ramMb) {
        long target = heapMb(ramMb);
        return new Edit("heap", List.of("-Xmx" + target + "m"), JvmJson::heapPlayerHas, null, STOCK_HEAP::equals);
    }

    // ---- the collector, with Viewpoint ----

    /**
     * C-304: Viewpoint's memory window wants the stock -XX:+UseZGC (the game's Windows 10 array) gone and swaps it for Shenandoah by
     * rewriting this file and closing the game (and refuses once we touched the file: 2026-12-13 the click did nothing, the next launch
     * closed). With Viewpoint installed we swap it ourselves, no prompt and no forced quit, to G1 and not Shenandoah: on the 16 GB test
     * machine Shenandoah never finished a full-list world load (R-299-S8, R-302-S4-off hit the 900 s timeout, swap grew 11 GB) and the
     * user plays on G1 without trouble; Viewpoint only asks "not ZGC". Without Viewpoint, undone (an older Shenandoah entry of ours too).
     */
    static Edit collectorEdit(boolean viewpoint) {
        // Viewpoint's own click-swap may have written Shenandoah before we ever ran (no marker of ours): that entry goes to G1 too
        return new Edit("collector", viewpoint ? List.of("-XX:+UseG1GC") : List.of(), a -> false,
            a -> a.equals("-XX:+UseZGC") || a.equals("-XX:+UseShenandoahGC"),
            a -> a.equals("-XX:+UseZGC") || a.equals("-XX:+UseShenandoahGC") || a.contains("ZGenerational"));
    }

    private static final List<java.util.function.Supplier<Edit>> EDITS = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** The feature edits (L1-L3 register theirs here before Main starts the writer). */
    static void register(java.util.function.Supplier<Edit> e) { EDITS.add(e); }

    private static Thread writer;
    /** Seam for tests. */
    static Runnable rewrite = JvmJson::init;

    /** After an options-page write: these must reach the launcher now, so that one restart gives the signed jar, the training run, or a start without the saved jar. */
    static void afterUiWrite(String key) {
        if ("jvmJson".equals(key) || "aotCache".equals(key) || "aotUnsigned".equals(key) || "aotTraining".equals(key) || "wovenJar".equals(key)) rewrite.run();
    }

    /** At Main, and again after wovenJar saved a jar: one writer at a time, the later one wins. */
    static synchronized void init() {
        Thread before = writer;
        boolean on = Settings.flag("jvmJson");
        Thread t = Threads.daemon(() -> {
            try {
                if (before != null) before.join();
                long ram = ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize() >> 20;
                List<Edit> edits = new ArrayList<>();
                edits.add(heapEdit(ram));
                long max = Runtime.getRuntime().maxMemory() >> 20, want = heapMb(ram);
                if (on && max < want - 256)   // C-303: the 14:39 crash ran on the stock 3 GB and never said so
                    Log.say("jvmJson: this launch runs on a " + max + " MB heap, under the " + want + " MB this machine should get; a large mod list can run out of memory"
                        + " before the next launch picks up the launcher file (unless the player's own -Xmx keeps it)");
                edits.addAll(ModCoords.jsonEdits());
                // the player's gcMode wins: with G1 wanted the gc edit turns ZGC into G1, so Viewpoint's Shenandoah swap stays out of its way
                boolean g1 = JvmFlags.wantG1(Settings.mode("gcMode"), Runtime.getRuntime().availableProcessors(), 4);
                edits.add(collectorEdit(pzbutter.Main.classPresent("viewpoint.platform.Collector") && !g1));
                for (var s : EDITS) edits.add(s.get());
                Path file = Path.of(System.getProperty("user.dir", "."), "ProjectZomboid64.json");
                String json = Files.isRegularFile(file) ? Files.readString(file) : null;
                JvmFlags.AotPaths ap = null;
                try {
                    ap = new JvmFlags.AotPaths(Dirs.out("aot").toPath(), file.resolveSibling("projectzomboid.jar"),
                        Path.of(JvmJson.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
                } catch (Throwable t3) { Log.say("jvmJson: aot paths: " + t3); }
                edits.addAll(JvmFlags.all(json, on, ap));
                preflight = JvmPreflight::ok;
                if (!on) edits = edits.stream().map(e -> new Edit(e.marker(), List.of(), e.playerHas(), null, null)).toList();
                run(file, edits);
            } catch (Throwable t2) { Log.say("jvmJson: " + t2); }
        }, "PZButter-jvmJson");
        writer = t;
        t.start();
    }
}
