package pzbutter;

import java.io.IOException;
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
        String markerItem() { return markerPrefix() + String.join(",", add); }
    }

    // ---- pure edit ----

    static String apply(String json, List<Edit> edits) {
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
            out.append(json, pos, i + 1).append(editArray(json.substring(i + 1, end), edits));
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
                else for (int q = val.size() - 1; q >= 0; q--) if (items.contains(val.get(q))) { val.remove(q); raw.remove(q); }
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
                List<String> gone = new ArrayList<>();
                for (int j = val.size() - 1; j >= 0; j--) if (e.removes().test(val.get(j))) { gone.add(0, val.remove(j)); raw.remove(j); }
                if (!gone.isEmpty()) { String w = "-Dpzbutter." + e.marker() + ".was=" + String.join(",", gone); val.add(w); raw.add(quote(w)); }
            }
            for (String a2 : e.add()) { val.add(a2); raw.add(quote(a2)); }
            val.add(e.markerItem()); raw.add(quote(e.markerItem()));
            changed = true;
        }
        if (!changed) return body;
        return raw.isEmpty() ? "" : lead + String.join(sep, raw) + tail;
    }

    // ---- file ----

    /** Backs the file up once, writes a temp file beside it, reads it back, then renames over the original. */
    static void writeAtomic(Path file, String text) throws IOException {
        Path bak = file.resolveSibling(file.getFileName() + ".pzbutter.bak");
        if (!Files.exists(bak)) Files.copy(file, bak);
        Path tmp = file.resolveSibling(file.getFileName() + ".pzbutter.tmp");
        Files.writeString(tmp, text);
        if (!Files.readString(tmp).equals(text)) { Files.deleteIfExists(tmp); throw new IOException("read-back mismatch"); }
        try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
    }

    /** Reads, edits, writes only when the text changed. Missing or unparsable file: logged or silent, never written. */
    static boolean run(Path file, List<Edit> edits) {
        try {
            if (!Files.isRegularFile(file)) return false;
            String old = Files.readString(file), nu = apply(old, edits);
            if (nu == old) return false;
            writeAtomic(file, nu);
            Log.say("jvmJson: wrote " + file.getFileName() + " for the next launch");
            return true;
        } catch (IOException | RuntimeException e) {
            Log.say("jvmJson: " + file.getFileName() + " left alone: " + e);
            return false;
        }
    }

    // ---- the heap rule ----

    static boolean heapPlayerHas(String a) {
        return a.startsWith("-Xmx") || a.startsWith("-Xms") || a.startsWith("-XX:MaxRAMPercentage") || a.startsWith("-XX:InitialRAMPercentage");
    }

    static Edit heapEdit(long ramMb) {
        return new Edit("heap", List.of("-Xmx" + ramMb / 2 + "m"), JvmJson::heapPlayerHas);
    }

    private static final List<java.util.function.Supplier<Edit>> EDITS = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** The feature edits (L1-L3 register theirs here before Main starts the writer). */
    static void register(java.util.function.Supplier<Edit> e) { EDITS.add(e); }

    static void init() {
        boolean on = Settings.flag("jvmJson");
        Thread t = new Thread(() -> {
            try {
                long ram = ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize() >> 20;
                List<Edit> edits = new ArrayList<>();
                edits.add(heapEdit(ram));
                for (var s : EDITS) edits.add(s.get());
                try {
                    Path game = Path.of(System.getProperty("user.dir", "."));
                    edits.addAll(JvmFlags.all(Files.isRegularFile(game.resolve("ProjectZomboid64.json")) ? Files.readString(game.resolve("ProjectZomboid64.json")) : null,
                        Dirs.out("aot").toPath(), game.resolve("projectzomboid.jar"),
                        Path.of(JvmJson.class.getProtectionDomain().getCodeSource().getLocation().toURI())));
                } catch (Throwable t3) { Log.say("jvmJson: feature edits skipped: " + t3); }
                if (!on) edits = edits.stream().map(e -> new Edit(e.marker(), List.of(), e.playerHas(), null, null)).toList();
                run(Path.of(System.getProperty("user.dir", "."), "ProjectZomboid64.json"), edits);
            } catch (Throwable t2) { Log.say("jvmJson: " + t2); }
        }, "PZButter-jvmJson");
        t.setDaemon(true);
        t.start();
    }
}
