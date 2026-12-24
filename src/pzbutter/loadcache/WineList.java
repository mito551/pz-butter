package pzbutter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * bootNativeList (C-291): under Wine, bootDirCache's tables come from the Linux {@code find}, started through {@code Z:\bin\sh},
 * instead of a Java walk. Every Wine file call is a round trip to the one wineserver (Java File.list of the Workshop folder:
 * 11 s; find: 4.3 s for all 173k entries, off the game's threads). Wine gives no handle for a Linux process, so the listing
 * comes back through a file in /tmp. The tables follow BootDirs.walk's rules (links, odd names and names that fold together
 * taint the root) and Wine's list order (names sorted by their upper case). A root find could not list is walked in Java.
 */
public final class WineList {
    private WineList() {}

    public static final Guard guard = new Guard("bootNativeList");
    static volatile long timeoutMs = 8000;

    /**
     * One find for every root (xargs), not one per root: each process the game starts carries Steam's overlay preload and the runtime's
     * library path; 350 finds took 20-70 s in game (R-293) against 2 s from a shell. Records: depth, type, path; then "rc=N" and
     * find's error text, which names any root it could not list whole.
     */
    static final String SCRIPT = String.join("\n",
        "unset LD_PRELOAD",
        "while IFS= read -r r; do printf '%s/%s\\0' \"$3\" \"$r\"; done < \"$1\" | xargs -0 sh -c 'find -H \"$@\" -printf \"%d\\\\t%y\\\\t%p\\\\0\"' sh > \"$2.tmp\" 2> \"$2.err\"",
        "printf 'rc=%s\\0' \"$?\" >> \"$2.tmp\"",
        "cat \"$2.err\" >> \"$2.tmp\"",
        "rm -f \"$2.err\"",
        "mv \"$2.tmp\" \"$2\"", "");

    /** The roots find can list, in drive form ({@code s:/steamapps/...}, below dosdevices); a UNC root is left to the Java walk. */
    static List<String> driveRoots(List<String> winRoots) {
        var out = new ArrayList<String>();
        for (String w : winRoots) {
            String d = Wine.driveForm(w);
            if (d != null && !out.contains(d)) out.add(d);
        }
        return out;
    }

    /** The tables find made, by BootDirs key of the root; a root missing from the map is left to the Java walk. Null: none listed. */
    static Map<String, BootDirs.Table> list(List<String> winRoots) {
        List<String> roots = driveRoots(winRoots);
        String dd = Wine.dosdevices();
        if (roots.isEmpty() || dd == null) return null;
        String tag = "pzbutter-list-" + ProcessHandle.current().pid() + "-" + System.nanoTime();
        Path script = Path.of(Wine.winPath("/tmp/" + tag + ".sh")), rootsFile = Path.of(Wine.winPath("/tmp/" + tag + ".roots"));
        Path out = Path.of(Wine.winPath("/tmp/" + tag + ".bin"));
        try {
            Files.writeString(script, SCRIPT, StandardCharsets.UTF_8);
            Files.writeString(rootsFile, String.join("\n", roots) + "\n", StandardCharsets.UTF_8);
            long t0 = System.nanoTime();
            try {
                new ProcessBuilder(Wine.winPath("/bin/sh"), "/tmp/" + tag + ".sh", "/tmp/" + tag + ".roots", "/tmp/" + tag + ".bin", dd)
                    .redirectInput(ProcessBuilder.Redirect.from(new File("NUL")))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();   // never waited on: Wine has no handle for it (waitFor throws)
            } catch (java.io.IOException ignored) {}
            byte[] got = await(out, timeoutMs);
            if (got == null) { Log.say("bootNativeList: no listing after " + timeoutMs + " ms: the Java walk"); return null; }
            var m = parse(got, winRoots, dd);
            Log.say("bootNativeList: " + m.size() + " of " + roots.size() + " roots listed in " + (System.nanoTime() - t0) / 1_000_000 + " ms (" + got.length / 1024 + " KiB)");
            return m;
        } catch (Throwable t) {
            guard.fail(t);
            return null;
        } finally {
            for (Path p : new Path[] {script, rootsFile, out}) try { Files.deleteIfExists(p); } catch (Throwable ignored) {}
        }
    }

    /** The file's bytes once it exists (the script moves it into place whole), or null after {@code ms}. */
    static byte[] await(Path out, long ms) throws Exception {
        long end = System.nanoTime() + ms * 1_000_000;
        while (!Files.isRegularFile(out)) {
            if (System.nanoTime() > end) return null;
            Thread.sleep(5);
        }
        return Files.readAllBytes(out);
    }

    /**
     * The listing as tables, keyed like BootDirs (the Wine path of each root). find printed paths as {@code <dd>/<drive form>/...};
     * a depth-0 record starts a root. A root its errors name is left out; so is every root when find failed without naming one,
     * or when the "rc=" record is missing (the listing stopped).
     */
    static Map<String, BootDirs.Table> parse(byte[] listing, List<String> winRoots, String dd) {
        var byDrive = new HashMap<String, String>();
        for (String w : winRoots) { String d = Wine.driveForm(w); if (d != null) byDrive.put(d, w); }
        var done = new LinkedHashMap<String, BootDirs.Table>();   // unix root -> table
        String text = new String(listing, StandardCharsets.UTF_8);
        String unixRoot = null, winRoot = null;
        BootDirs.Table t = null;
        Map<String, List<BootDirs.Entry>> dirs = null;
        Map<String, HashSet<String>> keys = null;
        int start = 0, rc = -1;
        String errors = "";
        for (int end; (end = text.indexOf('\0', start)) >= 0; start = end + 1) {
            String rec = text.substring(start, end);
            if (rec.startsWith("rc=")) {
                finish(done, unixRoot, winRoot, t, dirs);
                unixRoot = null;
                try { rc = Integer.parseInt(rec.substring(3)); } catch (NumberFormatException x) { rc = -1; }
                errors = text.substring(end + 1);
                break;
            }
            int a = rec.indexOf('\t'), b = a < 0 ? -1 : rec.indexOf('\t', a + 1);
            if (b < 0) { t = null; unixRoot = null; continue; }   // not a record of ours: this root is not kept
            String depth = rec.substring(0, a), head = rec.substring(a + 1, b), path = rec.substring(b + 1);
            if (depth.equals("0")) {   // a new root
                finish(done, unixRoot, winRoot, t, dirs);
                unixRoot = path;
                winRoot = path.startsWith(dd + "/") ? byDrive.get(path.substring(dd.length() + 1)) : null;
                t = new BootDirs.Table();
                dirs = new LinkedHashMap<>();
                keys = new HashMap<>();
                if (winRoot == null || !head.equals("d")) t.tainted = true;
                else dirs.put(BootDirs.key(winRoot), new ArrayList<>());
                continue;
            }
            if (t == null || t.tainted) continue;
            if (!path.startsWith(unixRoot + "/")) { t.tainted = true; continue; }
            String win = winRoot + path.substring(unixRoot.length()).replace('/', '\\');
            int slash = win.lastIndexOf('\\');
            String parent = win.substring(0, slash), name = win.substring(slash + 1);
            boolean dir = head.equals("d");
            if (!(dir || head.equals("f")) || !okName(name)) { t.tainted = true; continue; }
            String pk = BootDirs.key(parent);
            List<BootDirs.Entry> es = dirs.get(pk);
            if (es == null || !keys.computeIfAbsent(pk, k -> new HashSet<>()).add(BootDirs.key(name))) { t.tainted = true; continue; }   // folded names, or an entry outside a listed folder
            es.add(new BootDirs.Entry(name, dir));
            if (dir) dirs.put(BootDirs.key(win), new ArrayList<>());
        }
        var out = new HashMap<String, BootDirs.Table>();
        if (rc < 0) return out;   // no rc record: the listing stopped
        boolean named = false;
        for (String r : done.keySet()) if (names(errors, r)) named = true;
        for (String d : byDrive.keySet()) if (names(errors, dd + "/" + d)) named = true;
        if (rc != 0 && !named) return out;   // failed, and it does not say where
        for (var e : done.entrySet()) {
            if (names(errors, e.getKey())) continue;
            String w = byDrive.get(e.getKey().substring(dd.length() + 1));
            out.put(BootDirs.key(w), e.getValue());
        }
        return out;
    }

    private static void finish(Map<String, BootDirs.Table> done, String unixRoot, String winRoot, BootDirs.Table t, Map<String, List<BootDirs.Entry>> dirs) {
        if (unixRoot == null || winRoot == null || t == null) return;
        if (!t.tainted) for (var e : dirs.entrySet()) {
            List<BootDirs.Entry> list = e.getValue();
            int n = list.size();
            if (n > 1) {
                // Precompute uppercase keys once per entry (avoids O(N log N) String allocations in comparator)
                Integer[] ord = new Integer[n];
                String[] up = new String[n];
                for (int i = 0; i < n; i++) { ord[i] = i; up[i] = list.get(i).name().toUpperCase(Locale.ROOT); }
                java.util.Arrays.sort(ord, (a, b) -> up[a].compareTo(up[b]));
                BootDirs.Entry[] sorted = new BootDirs.Entry[n];
                for (int i = 0; i < n; i++) sorted[i] = list.get(ord[i]);
                t.dirs.put(e.getKey(), sorted);
            } else {
                t.dirs.put(e.getKey(), list.toArray(new BootDirs.Entry[0]));
            }
        }
        if (t.tainted) t.dirs.clear();
        done.put(unixRoot, t);
    }

    /** True when find's error text names this path or one below it ("z:/m" is not named by an error about "z:/mods"). */
    static boolean names(String errors, String unixPath) {
        for (int i = errors.indexOf(unixPath); i >= 0; i = errors.indexOf(unixPath, i + 1)) {
            int after = i + unixPath.length();
            if (after == errors.length() || "/'\u2019\":\n".indexOf(errors.charAt(after)) >= 0) return true;
        }
        return false;
    }

    private static boolean okName(String name) { return ModScanPatches.okNameStr(name); }
}
