package pzbutter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * jvmJson: on the first boot PZ Butter rewrites the launcher file (ProjectZomboid64.json) so the next start runs with the flags that
 * measured best (README, "Recommended JVM flags"), and keeps the old file as ProjectZomboid64.json.pre-pzb. The running JVM has read its
 * flags already, so the rewrite takes effect at the next start, together with the restart other preloads ask for.
 *
 * <p>Rules (SPEC 3.14): every ZGC switch goes, in every vmArgs array including the OS-specific nested ones; G1 with the pause target is
 * added only when no collector switch is present; the heap is 50% of the machine's memory unless the file already has a heap switch of
 * the user's (a changed -Xmx, -Xms, a RAM percentage...), where it is left alone; the AOT cache is ours, recorded on the first run and used
 * afterwards, unless PZOptPreloader manages it. Idempotent: a file this wrote is rewritten to itself. Text edits only, so the file's own
 * layout survives; the write is a temp file renamed over the original.
 *
 * <p>The cores (edit, rewrite, heapMb) are pure and tested offline; apply() is the file part. Never throws.
 */
final class JvmJson {
    private JvmJson() {}

    static final String MARKER = "-Dpzbutter.jvmJson=1";
    static final String FILE = "ProjectZomboid64.json", BACKUP = "ProjectZomboid64.json.pre-pzb";
    /** The shipped launcher file's heap: a -Xmx of exactly this is the game's own, not a choice of the user's. */
    static final long STOCK_HEAP_MB = 8192;
    static final long MIN_HEAP_MB = 3072, MAX_HEAP_MB = 30720;
    /** The G1 flags measured to help (README) plus the file's other pause-tuning flags, each added only when its flag is absent. */
    static final String[][] G1_FLAGS = {{"-XX:+UseG1GC", "-XX:+UseG1GC"}, {"-XX:MaxGCPauseMillis=", "-XX:MaxGCPauseMillis=5"},
        {"-XX:G1HeapRegionSize=", "-XX:G1HeapRegionSize=8m"}, {"-XX:InitiatingHeapOccupancyPercent=", "-XX:InitiatingHeapOccupancyPercent=15"},
        {"-XX:G1MixedGCCountTarget=", "-XX:G1MixedGCCountTarget=4"}};

    /** What a rewrite should do. heapPercent 0 leaves the heap alone; aotPath null leaves every AOT switch as it is. */
    record Plan(boolean g1, int heapPercent, long ramMb, String aotPath, boolean aotExists) {}

    private static final Pattern XMX = Pattern.compile("-Xmx(\\d+)([kKmMgG]?)");
    private static final Pattern OTHER_HEAP = Pattern.compile("-Xms.*|-XX:(MaxRAMPercentage|InitialRAMPercentage|MinRAMPercentage|MaxRAM|MaxRAMFraction|MaxHeapSize|InitialHeapSize)[=:].*");
    private static final Pattern COLLECTOR = Pattern.compile("-XX:\\+Use(G1|Parallel|Serial|Shenandoah|Z)GC");
    private static final Pattern ZGC = Pattern.compile("-XX:\\+UseZGC|-XX:[+-]ZGenerational|-XX:Z[A-Za-z]+=.*");
    private static final Pattern AOT = Pattern.compile("-XX:[+-]?AOT[A-Za-z]*(=.*)?|-Xlog:aot.*|-Dpzoptpreloader\\.aotManaged=.*");

    // ---- pure cores ----

    /** The heap this much memory gives: pct percent, kept between 3 GB and 30 GB (compressed object pointers stop at 32 GB). */
    static long heapMb(long ramMb, int pct) { return Math.max(MIN_HEAP_MB, Math.min(MAX_HEAP_MB, ramMb * pct / 100)); }

    /** An -Xmx value in MB, or -1 when the token is not one. */
    static long xmxMb(String token) {
        var m = XMX.matcher(token);
        if (!m.matches()) return -1;
        long v = Long.parseLong(m.group(1));
        return switch (m.group(2).toLowerCase(java.util.Locale.ROOT)) { case "k" -> v / 1024; case "g" -> v * 1024; default -> v; };
    }

    /** One vmArgs array's new contents. top: the file's own array (adds); a nested OS-specific one only loses ZGC switches. */
    static List<String> edit(List<String> in, boolean top, Plan p) {
        List<String> a = new ArrayList<>();
        boolean manageAot = top && p.aotPath() != null;
        for (String s : in) {
            if (ZGC.matcher(s).matches() || (top && s.equals(MARKER))) continue;   // the marker goes last again, after the AOT switches
            if (manageAot && AOT.matcher(s).matches()) continue;
            a.add(s);
        }
        if (!top) return a;
        if (p.g1() && a.stream().noneMatch(s -> COLLECTOR.matcher(s).matches()))
            for (String[] f : G1_FLAGS)
                if (a.stream().noneMatch(s -> s.startsWith(f[0]))) a.add(f[1]);
        if (p.heapPercent() > 0 && p.ramMb() > 0) {
            boolean other = a.stream().anyMatch(s -> OTHER_HEAP.matcher(s).matches());
            if (!other) {
                String want = "-Xmx" + heapMb(p.ramMb(), p.heapPercent()) + "m";
                int at = -1;
                for (int i = 0; i < a.size(); i++) if (xmxMb(a.get(i)) >= 0) { at = i; break; }
                if (at < 0) a.add(want);
                else if (xmxMb(a.get(at)) == STOCK_HEAP_MB) a.set(at, want);   // anything else is the user's choice
            }
        }
        if (manageAot) {
            a.add("-XX:-AOTClassLinking");   // class linking would archive classes past the transformers
            if (p.aotExists()) { a.add("-XX:AOTMode=auto"); a.add("-XX:AOTCache=" + p.aotPath()); }
            else a.add("-XX:AOTCacheOutput=" + p.aotPath());   // the first run records the cache when the JVM exits
        }
        a.add(MARKER);
        return a;
    }

    /** The launcher file's text with every vmArgs array edited, or null when it has none (or one that is not a list of strings). */
    static String rewrite(String text, Plan p) {
        StringBuilder out = new StringBuilder(text.length() + 256);
        int depth = 0, i = 0, n = text.length();
        boolean found = false;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '"') {
                int e = stringEnd(text, i);
                out.append(text, i, e);
                boolean key = text.substring(i, e).equals("\"vmArgs\"");
                i = e;
                if (!key) continue;
                int j = skipWs(text, i);
                int k = j < n && text.charAt(j) == ':' ? skipWs(text, j + 1) : -1;
                if (k < 0 || k >= n || text.charAt(k) != '[') continue;
                int close = arrayEnd(text, k);
                List<String> args = close < 0 ? null : strings(text.substring(k + 1, close));
                if (args == null) continue;
                out.append(text, i, k).append(render(text.substring(k + 1, close), edit(args, depth == 1, p)));
                i = close + 1;
                found = true;
                continue;
            }
            if (c == '{') depth++;
            else if (c == '}') depth--;
            out.append(c);
            i++;
        }
        return found ? out.toString() : null;
    }

    private static int skipWs(String s, int i) { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; return i; }

    /** The index after the closing quote of the string starting at i. */
    private static int stringEnd(String s, int i) {
        for (int j = i + 1; j < s.length(); j++) {
            char c = s.charAt(j);
            if (c == '\\') j++;
            else if (c == '"') return j + 1;
        }
        return s.length();
    }

    /** The ] closing the array opened at k; -1 when there is none. Strings are skipped. */
    private static int arrayEnd(String s, int k) {
        for (int j = k + 1; j < s.length(); j++) {
            char c = s.charAt(j);
            if (c == '"') j = stringEnd(s, j) - 1;
            else if (c == ']') return j;
            else if (c == '[' || c == '{') return -1;   // not a flat list
        }
        return -1;
    }

    /** The decoded strings of a flat array body; null when anything else is in it. */
    private static List<String> strings(String body) {
        List<String> r = new ArrayList<>();
        int i = skipWs(body, 0);
        while (i < body.length()) {
            if (body.charAt(i) != '"') return null;
            int e = stringEnd(body, i);
            r.add(decode(body.substring(i + 1, e - 1)));
            i = skipWs(body, e);
            if (i >= body.length()) break;
            if (body.charAt(i) != ',') return null;
            i = skipWs(body, i + 1);
        }
        return r;
    }

    private static String decode(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
            char d = s.charAt(++i);
            switch (d) {
                case 'n' -> b.append('\n');
                case 't' -> b.append('\t');
                case 'r' -> b.append('\r');
                case 'b' -> b.append('\b');
                case 'f' -> b.append('\f');
                case 'u' -> { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                default -> b.append(d);   // \\ \" \/
            }
        }
        return b.toString();
    }

    private static String encode(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\t' -> b.append("\\t");
                case '\r' -> b.append("\\r");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }

    /** The array with the file's own layout: one element a line at the first element's indent, or on one line as it was. */
    private static String render(String oldBody, List<String> args) {
        if (args.isEmpty()) return "[]";
        int nl = oldBody.indexOf('\n');
        if (nl >= 0) {
            int q = oldBody.indexOf('"');
            String indent = q > nl ? oldBody.substring(nl + 1, q) : "  ";
            String closeIndent = oldBody.substring(oldBody.lastIndexOf('\n') + 1);
            String eol = oldBody.contains("\r\n") ? "\r\n" : "\n";   // the file's own line ends (the shipped one is CRLF)
            StringBuilder b = new StringBuilder("[").append(eol);
            for (int i = 0; i < args.size(); i++) b.append(indent).append(encode(args.get(i))).append(i + 1 < args.size() ? "," + eol : eol);
            return b.append(closeIndent).append(']').toString();
        }
        String pad = oldBody.startsWith(" ") ? " " : "";
        StringBuilder b = new StringBuilder("[").append(pad);
        for (int i = 0; i < args.size(); i++) b.append(i > 0 ? ", " : "").append(encode(args.get(i)));
        return b.append(pad).append(']').toString();
    }

    // ---- the file part ----

    /** The launcher file next to the game jar (or in the working directory), or null. */
    static File launcherFile() {
        List<File> dirs = new ArrayList<>();
        for (String e : System.getProperty("java.class.path", "").split(File.pathSeparator))
            if (e.toLowerCase(java.util.Locale.ROOT).endsWith("projectzomboid.jar")) { File d = new File(e).getAbsoluteFile().getParentFile(); if (d != null) dirs.add(d); }
        dirs.add(new File(System.getProperty("user.dir", ".")));
        for (File d : dirs) { File f = new File(d, FILE); if (f.isFile()) return f; }
        return null;
    }

    private static long totalRamMb() {
        try {
            var os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean m) return m.getTotalMemorySize() >> 20;
        } catch (Throwable ignored) {}
        return 0;
    }

    /** PZOptPreloader keeps its own AOT cache and rewrites these switches itself: two writers would fight, so then we leave AOT alone. */
    static boolean pzoManagesAot() {
        try {
            File cfg = new File(System.getProperty("user.home", "."), ".zombie_buddy" + File.separator + "config.json");
            return cfg.isFile() && Files.readString(cfg.toPath(), StandardCharsets.UTF_8).contains("\"PZOptPreloader\"");
        } catch (Throwable t) { return false; }
    }

    /** Names the cache after what it was recorded against, so a game, mod or JVM update starts a new one. */
    static String cacheName(String revision) {
        try {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            md.update((revision + "|" + System.getProperty("java.vm.version", "")).getBytes(StandardCharsets.UTF_8));
            for (String e : System.getProperty("java.class.path", "").split(File.pathSeparator)) {
                File f = new File(e);
                if (f.isFile()) md.update((f.getName() + f.length() + "@" + f.lastModified()).getBytes(StandardCharsets.UTF_8));
            }
            var src = JvmJson.class.getProtectionDomain().getCodeSource();
            if (src != null) { File f = new File(src.getLocation().toURI()); md.update((f.getName() + f.length() + "@" + f.lastModified()).getBytes(StandardCharsets.UTF_8)); }
            StringBuilder h = new StringBuilder("client-");
            for (byte b : java.util.Arrays.copyOf(md.digest(), 12)) h.append(String.format("%02x", b));
            return h.append(".aot").toString();
        } catch (Throwable t) { return "client-" + revision + ".aot"; }
    }

    /** premain entry. Writes the file for the next start; the running JVM keeps its flags. */
    static void apply() {
        try {
            File f = launcherFile();
            if (f == null) return;
            String text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            if (!Settings.flag("jvmJson")) { restore(f, text); return; }
            boolean ours = text.contains(MARKER);
            Planned p = plan();
            String next = rewrite(text, p.plan());
            if (next == null) { Log.say("jvmJson: " + f.getName() + " has no vmArgs list, left as it is"); return; }
            if (next.equals(text)) return;
            File backup = new File(f.getParentFile(), BACKUP);
            if (!backup.exists() || !ours) Files.copy(f.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);   // not ours: a first run, or Steam restored the file
            File tmp = new File(f.getParentFile(), FILE + ".pzb-tmp");
            Files.writeString(tmp.toPath(), next, StandardCharsets.UTF_8);
            try { Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (Throwable t) {
                Files.writeString(f.toPath(), next, StandardCharsets.UTF_8);
                if (!Files.readString(f.toPath(), StandardCharsets.UTF_8).equals(next)) { Files.copy(backup.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING); Log.say("jvmJson: write could not be verified, the old file is back"); return; }
                tmp.delete();
            }
            Log.say("jvmJson: rewrote " + f.getName() + " (the old one is " + BACKUP + "): " + p.describe() + "; restart the game to apply");
        } catch (Throwable t) {
            Log.say("jvmJson: " + t);
        }
    }

    private record Planned(Plan plan, String describe) {}

    private static Planned plan() {
        int pct = Settings.num("jvmHeapPercent", 50, 0, 90);
        long ram = totalRamMb();
        boolean workers = Settings.num("frameThreads", 0, 0, 32) > 1 && Settings.flag("luaWorkerGate");   // the worker preload refuses an AOT cache
        boolean aot = Settings.flag("jvmAot") && !workers && !pzoManagesAot();
        String path = null;
        boolean exists = false;
        if (aot) {
            File dir = Dirs.state("aot");
            String name = cacheName(Preload.gameRevision());
            File cache = new File(dir, name);
            exists = cache.isFile();
            path = cache.getAbsolutePath();
            dir.mkdirs();
            File[] old = dir.listFiles((d, n) -> n.startsWith("client-") && n.endsWith(".aot") && !n.equals(name));
            if (old != null) for (File o : old) o.delete();   // another build's cache is dead weight
            if (!pzoManagesAot()) dropPzoCaches();
        }
        String heap = pct > 0 && ram > 0 ? "heap " + heapMb(ram, pct) + " MB if the file has no heap switch of yours (" + pct + "% of " + ram + " MB)" : "heap untouched";
        return new Planned(new Plan(true, pct, ram, path, exists), heap + ", G1" + (aot ? ", own AOT cache (" + (exists ? "in use" : "recording on the next run") + ")" : ""));
    }

    /** PZOptPreloader's old cache files (39 MB each): we run our own now, and it is not preloading. */
    private static void dropPzoCaches() {
        try {
            File dir = new File(System.getProperty("user.home", "."), ".zombie_buddy" + File.separator + "PZOptPreloader" + File.separator + "aot");
            File[] fs = dir.listFiles((d, n) -> n.endsWith(".aot") || n.endsWith(".aot.config"));
            if (fs != null) for (File x : fs) x.delete();
        } catch (Throwable ignored) {}
    }

    /** jvmJson turned off: the file we wrote goes back to the copy made before. */
    private static void restore(File f, String text) throws java.io.IOException {
        File backup = new File(f.getParentFile(), BACKUP);
        if (!text.contains(MARKER) || !backup.isFile()) return;
        Files.copy(backup.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        Log.say("jvmJson off: " + f.getName() + " is back to the copy from before PZ Butter changed it; restart the game to apply");
    }
}
