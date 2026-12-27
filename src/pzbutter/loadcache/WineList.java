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

    private static final class DirBuf {
        final ArrayList<BootDirs.Entry> es = new ArrayList<>();
        HashSet<String> ks;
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
        String ddSlash = dd + "/";
        int ddSlashLen = ddSlash.length();
        boolean lower = BootDirs.sep == '\\';
        String unixRoot = null, winRoot = null, rootKey = null;
        byte[] unixRootBytes = null;
        int unixRootLen = 0;
        BootDirs.Table t = null;
        Map<String, DirBuf> dirs = null;
        int lastPStart = -1, lastPLen = -1;
        String lastPk = null;
        DirBuf lastBuf = null;
        int len = listing.length, start = 0, rc = -1;
        String errors = "";
        while (start < len) {
            int end = start;
            while (end < len && listing[end] != 0) end++;
            if (end >= len) break;
            if (end - start >= 3 && listing[start] == 'r' && listing[start + 1] == 'c' && listing[start + 2] == '=') {
                finish(done, unixRoot, winRoot, t, dirs);
                unixRoot = null;
                rc = parseNonNegInt(listing, start + 3, end);
                errors = end + 1 < len ? new String(listing, end + 1, len - (end + 1), StandardCharsets.UTF_8) : "";
                break;
            }
            int a = indexOfByte(listing, start, end, (byte) '\t');
            if (a < 0) { t = null; unixRoot = null; start = end + 1; continue; }
            int b = indexOfByte(listing, a + 1, end, (byte) '\t');
            if (b < 0) { t = null; unixRoot = null; start = end + 1; continue; }
            int pStart = b + 1;
            int hLen = b - (a + 1);
            byte hc = hLen == 1 ? listing[a + 1] : 0;
            if (a - start == 1 && listing[start] == '0') {   // a new root
                finish(done, unixRoot, winRoot, t, dirs);
                unixRoot = decodeSlice(listing, pStart, end);
                unixRootBytes = java.util.Arrays.copyOfRange(listing, pStart, end);
                unixRootLen = unixRootBytes.length;
                winRoot = unixRoot.startsWith(ddSlash) ? byDrive.get(unixRoot.substring(ddSlashLen)) : null;
                t = new BootDirs.Table();
                dirs = new LinkedHashMap<>();
                lastPStart = -1; lastPLen = -1; lastPk = null; lastBuf = null;
                if (winRoot == null || hc != 'd') { t.tainted = true; rootKey = null; }
                else {
                    rootKey = BootDirs.key(winRoot);
                    dirs.put(rootKey, new DirBuf());
                }
                start = end + 1;
                continue;
            }
            if (t == null || t.tainted) { start = end + 1; continue; }
            if (end - pStart <= unixRootLen || listing[pStart + unixRootLen] != '/'
                    || !java.util.Arrays.equals(listing, pStart, pStart + unixRootLen, unixRootBytes, 0, unixRootLen)) {
                t.tainted = true;
                start = end + 1;
                continue;
            }
            boolean dir = hc == 'd';
            if (!(dir || hc == 'f')) { t.tainted = true; start = end + 1; continue; }
            int lastSlash = end - 1;
            while (lastSlash >= pStart && listing[lastSlash] != '/') lastSlash--;
            if (lastSlash < pStart + unixRootLen) { t.tainted = true; start = end + 1; continue; }
            String name = decodeSlice(listing, lastSlash + 1, end);
            if (!okName(name)) { t.tainted = true; start = end + 1; continue; }
            int pLen = lastSlash - pStart;
            String pk;
            DirBuf buf;
            if (pLen == lastPLen && lastPStart >= 0
                    && java.util.Arrays.equals(listing, pStart, lastSlash, listing, lastPStart, lastPStart + pLen)) {
                pk = lastPk; buf = lastBuf;
            } else {
                pk = pLen == unixRootLen ? rootKey : childPathKey(rootKey, listing, pStart + unixRootLen, lastSlash, lower);
                buf = dirs.get(pk);
                lastPStart = pStart; lastPLen = pLen; lastPk = pk; lastBuf = buf;
            }
            if (buf == null) { t.tainted = true; start = end + 1; continue; }
            String nameKey = lower ? asciiLower(name) : name;
            HashSet<String> ks = buf.ks;
            if (ks == null) buf.ks = ks = new HashSet<>();
            if (!ks.add(nameKey)) { t.tainted = true; start = end + 1; continue; }   // folded names
            buf.es.add(new BootDirs.Entry(name, dir));
            if (dir) {
                String dk = pk.endsWith("/") ? pk + nameKey : pk + "/" + nameKey;
                dirs.put(dk, new DirBuf());
            }
            start = end + 1;
        }
        var out = new HashMap<String, BootDirs.Table>();
        if (rc < 0) return out;   // no rc record: the listing stopped
        boolean named = false;
        for (String r : done.keySet()) if (names(errors, r)) named = true;
        for (String d : byDrive.keySet()) if (names(errors, ddSlash + d)) named = true;
        if (rc != 0 && !named) return out;   // failed, and it does not say where
        for (var e : done.entrySet()) {
            if (names(errors, e.getKey())) continue;
            String w = byDrive.get(e.getKey().substring(ddSlashLen));
            out.put(BootDirs.key(w), e.getValue());
        }
        return out;
    }

    private static int indexOfByte(byte[] a, int from, int to, byte target) {
        for (int i = from; i < to; i++) if (a[i] == target) return i;
        return -1;
    }

    private static int parseNonNegInt(byte[] a, int from, int to) {
        if (from >= to) return -1;
        int v = 0;
        for (int i = from; i < to; i++) {
            int d = a[i] - '0';
            if (d < 0 || d > 9) return -1;
            v = v * 10 + d;
        }
        return v;
    }

    private static String decodeSlice(byte[] a, int from, int to) {
        for (int i = from; i < to; i++) if (a[i] < 0) return new String(a, from, to - from, StandardCharsets.UTF_8);
        return new String(a, from, to - from, StandardCharsets.ISO_8859_1);
    }

    private static String childPathKey(String rootKey, byte[] listing, int relStart, int relEnd, boolean lower) {
        int rLen = rootKey.length(), sLen = relEnd - relStart;
        boolean trimRootSlash = rLen > 0 && rootKey.charAt(rLen - 1) == '/';
        int off = trimRootSlash ? rLen - 1 : rLen;
        byte[] b = new byte[off + sLen];
        for (int i = 0; i < off; i++) {
            char rc = rootKey.charAt(i);
            if (rc >= 128) return childPathKeyUtf(rootKey, off, listing, relStart, relEnd, lower);
            b[i] = (byte) rc;
        }
        for (int i = 0; i < sLen; i++) {
            byte ch = listing[relStart + i];
            if (ch < 0) return childPathKeyUtf(rootKey, off, listing, relStart, relEnd, lower);
            b[off + i] = (lower && ch >= 'A' && ch <= 'Z') ? (byte) (ch + 32) : ch;
        }
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    private static String childPathKeyUtf(String rootKey, int off, byte[] listing, int relStart, int relEnd, boolean lower) {
        String rel = new String(listing, relStart, relEnd - relStart, StandardCharsets.UTF_8);
        if (lower) rel = rel.toLowerCase(Locale.ROOT);
        return rootKey.substring(0, off) + rel;
    }

    private static String asciiLower(String s) {
        int len = s.length();
        for (int i = 0; i < len; i++) {
            char ch = s.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                byte[] b = new byte[len];
                for (int k = 0; k < i; k++) {
                    char ck = s.charAt(k);
                    if (ck >= 128) return s.toLowerCase(Locale.ROOT);
                    b[k] = (byte) ck;
                }
                b[i] = (byte) (ch + 32);
                for (int j = i + 1; j < len; j++) {
                    char cj = s.charAt(j);
                    if (cj >= 128) return s.toLowerCase(Locale.ROOT);
                    b[j] = (byte) ((cj >= 'A' && cj <= 'Z') ? (cj + 32) : cj);
                }
                return new String(b, StandardCharsets.ISO_8859_1);
            }
            if (ch >= 128) return s.toLowerCase(Locale.ROOT);
        }
        return s;
    }

    /** Allocation-free ASCII-uppercase comparator (matches toUpperCase(Locale.ROOT).compareTo for ASCII okName entries). */
    private static final java.util.Comparator<BootDirs.Entry> UPPER_ORDER = (ea, eb) -> {
        String a = ea.name(), b = eb.name();
        int la = a.length(), lb = b.length(), lim = Math.min(la, lb);
        for (int i = 0; i < lim; i++) {
            char ca = a.charAt(i), cb = b.charAt(i);
            if (ca >= 'a' && ca <= 'z') ca -= 32;
            if (cb >= 'a' && cb <= 'z') cb -= 32;
            if (ca != cb) return ca - cb;
        }
        return la - lb;
    };

    private static void finish(Map<String, BootDirs.Table> done, String unixRoot, String winRoot, BootDirs.Table t, Map<String, DirBuf> dirs) {
        if (unixRoot == null || winRoot == null || t == null) return;
        if (!t.tainted) for (var e : dirs.entrySet()) {
            ArrayList<BootDirs.Entry> list = e.getValue().es;
            int n = list.size();
            BootDirs.Entry[] arr = list.toArray(new BootDirs.Entry[n]);
            if (n > 1) java.util.Arrays.sort(arr, UPPER_ORDER);
            t.dirs.put(e.getKey(), arr);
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
