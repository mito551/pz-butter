package pzbutter;

import java.io.File;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * bootDirCache's table (Plan 30 Task 3, spec 6.11.1): per boot, worker threads list every folder of each mod root once.
 * list / isDir / uri answer from it, or return null / -1 meaning "take the game's code". Same lists, same order, same
 * strings; any odd case (see {@link ModScanPatches#okName}, links, junctions, a root still being walked) is stock.
 * One answer in 64 also asks the OS and counts differences; on a difference the OS answer is returned.
 */
public final class BootDirs {
    private BootDirs() {}

    public static final Guard guard = new Guard("bootDirCache");

    record Entry(String name, boolean dir) {}

    /** One root's folders: key = path (separators unified, lowercased when sep is a backslash), value = entries in stream order. */
    static final class Table {
        final Map<String, Entry[]> dirs = new HashMap<>();
        boolean tainted;
        /** Folder key -> (entry key -> entry), built at a large folder's first name lookup: a folder walk asks isDir for every child. */
        private final Map<String, Map<String, Entry>> byName = new java.util.concurrent.ConcurrentHashMap<>();

        /** The entry of the listed folder {@code dir} whose key is {@code name}, or null. */
        Entry find(String dir, Entry[] es, String name) {
            if (es.length <= 16) {
                for (Entry e : es) if (key(e.name()).equals(name)) return e;
                return null;
            }
            return byName.computeIfAbsent(dir, d -> {
                Map<String, Entry> m = HashMap.newHashMap(es.length);
                for (Entry e : es) m.putIfAbsent(key(e.name()), e);
                return m;
            }).get(name);
        }
    }

    /** Test seams. sep: File.separatorChar; holdWalk: a walk waits on it before completing. */
    static volatile char sep = File.separatorChar;
    static volatile CountDownLatch holdWalk;

    /** Sorted root snapshot for O(log N) zero-allocation prefix lookup (replaces TreeMap.lowerKey + r + "/" allocs). */
    private record RootIndex(String[] keys, String[] prefixes, CompletableFuture<Table>[] futures) {}

    private static volatile TreeMap<String, CompletableFuture<Table>> roots;   // index key -> table; null = no table
    private static volatile RootIndex rootIndex;
    private static ExecutorService pool;
    private static final AtomicLong answers = new AtomicLong(), verified = new AtomicLong(), differ = new AtomicLong();

    /** True while a table exists (between start and end). */
    public static boolean active() { return roots != null; }

    static long differ() { return differ.get(); }
    static long verified() { return verified.get(); }

    // ---- keys ----

    /** The path as a table key: no trailing slash, '/' separators, lowercased on a backslash system. */
    static String key(String abs) {
        String s = abs;
        if (sep == '\\') s = s.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        int end = s.length();
        while (end > 1 && s.charAt(end - 1) == '/') end--;
        return end == s.length() ? s : s.substring(0, end);
    }

    private static boolean isAbsPath(String p) {
        if (p == null || p.isEmpty()) return false;
        if (File.separatorChar == '/') return p.charAt(0) == '/';
        return new File(p).isAbsolute();
    }

    private static String abs(File f) { return f.isAbsolute() ? f.getPath() : null; }

    // ---- start / end ----

    /**
     * One walk per root, in list order, on {@code threads} daemon min-priority workers. With bootNativeList under Wine, one
     * Linux find lists every root first (C-291); a root it did not list is walked here as before.
     */
    @Guarded("guard")
    public static void start(List<File> rootDirs, int threads) {
        end(null);
        TreeMap<String, CompletableFuture<Table>> idx = new TreeMap<>();
        ExecutorService ex = Threads.daemonPool(threads, "PZButter bootDirs", Thread.MIN_PRIORITY);
        answers.set(0); verified.set(0); differ.set(0);
        Map<String, BootSnapshot.SavedRoot> saved = BootSnapshot.guard.on ? BootSnapshot.load(BootSnapshot.defaultPath()) : Map.of();
        Map<String, BootSnapshot.SavedRoot> toSave = BootSnapshot.guard.on ? new java.util.concurrent.ConcurrentHashMap<>() : null;
        long begun = System.currentTimeMillis() - 2000;   // a folder changed since then may have been listed before the change
        long t0 = System.nanoTime();
        List<String[]> misses = new ArrayList<>();   // {path, key}
        for (File r : rootDirs) {
            String p = abs(r);
            if (p == null) continue;
            String k = key(p);
            if (idx.containsKey(k)) continue;
            BootSnapshot.SavedRoot hit = saved.get(k);
            if (hit != null) {
                idx.put(k, CompletableFuture.supplyAsync(() -> {
                    if (!hit.fingerprint().equals(BootSnapshot.fingerprint(hit.table(), Long.MAX_VALUE))) return walk(p, k);
                    toSave.put(k, hit);
                    return hit.table();
                }, ex));
                continue;
            }
            idx.put(k, null);   // keeps list order and the duplicate check; filled below
            misses.add(new String[] {p, k});
        }
        CompletableFuture<Map<String, Table>> listed = null;
        if (WineList.guard.on && Wine.detected() && !misses.isEmpty()) {   // C-291: only the roots the snapshot did not answer
            List<String> paths = new ArrayList<>();
            for (String[] m : misses) paths.add(m[0]);
            listed = CompletableFuture.supplyAsync(() -> WineList.list(paths), ex);
        }
        for (String[] m : misses) {
            String p = m[0], k = m[1];
            CompletableFuture<Table> f = listed == null ? CompletableFuture.supplyAsync(() -> walk(p, k), ex)
                : listed.thenApplyAsync(l -> { Table t = l == null ? null : l.get(k); return t != null ? t : walk(p, k); }, ex);
            idx.put(k, f);
        }
        if (toSave != null && !idx.isEmpty()) {
            Path snapFile = BootSnapshot.defaultPath();
            var all = new TreeMap<>(idx);
            CompletableFuture.allOf(all.values().toArray(new CompletableFuture<?>[0])).thenRunAsync(() -> {
                int kept = toSave.size();
                long ms = (System.nanoTime() - t0) / 1_000_000;
                all.forEach((k, f) -> {
                    Table t = f.join();
                    String fp = t.tainted || toSave.containsKey(k) ? null : BootSnapshot.fingerprint(t, begun);
                    if (fp != null) toSave.put(k, new BootSnapshot.SavedRoot(k, fp, t));
                });
                if (toSave.size() > kept) BootSnapshot.save(snapFile, toSave);
                Log.say("bootSnapshot: " + kept + " of " + all.size() + " mod folders unchanged since the last start, all listed after " + ms + " ms");
            }, ex);
        }
        @SuppressWarnings("unchecked")
        CompletableFuture<Table>[] futs = new CompletableFuture[idx.size()];
        String[] ks = new String[idx.size()], pfx = new String[idx.size()];
        int ri = 0;
        for (var e : idx.entrySet()) { ks[ri] = e.getKey(); pfx[ri] = e.getKey() + "/"; futs[ri] = e.getValue(); ri++; }
        RootIndex snap = new RootIndex(ks, pfx, futs);
        synchronized (BootDirs.class) { pool = ex; roots = idx; rootIndex = snap; }
    }

    /** Drops the table. With a reason it logs the counts; null drops silently (a restart). */
    public static void end(String why) {
        ExecutorService ex;
        synchronized (BootDirs.class) { ex = pool; pool = null; roots = null; rootIndex = null; }
        if (ex != null) ex.shutdownNow();
        if (why != null && (ex != null || answers.get() > 0)) {
            if (differ.get() > 0 && BootSnapshot.guard.on) BootSnapshot.invalidate();
            try { Log.say("bootDirCache: " + answers.get() + " answers, " + verified.get() + " verified, " + differ.get() + " differ (" + why + ")"); } catch (Throwable ignored) {}
            answers.set(0); verified.set(0); differ.set(0);   // a second end has nothing to report
        }
    }

    /** Tests: true when every walk has finished. */
    static boolean awaitAll(long ms) {
        var idx = roots;
        if (idx == null) return false;
        try { CompletableFuture.allOf(idx.values().toArray(new CompletableFuture<?>[0])).get(ms, TimeUnit.MILLISECONDS); return true; }
        catch (Throwable t) { return false; }
    }

    // ---- the walk ----

    private static Table walk(String rootPath, String rootKey) {
        Table t = new Table();
        try {
            var latch = holdWalk;
            if (latch != null) latch.await();
            ArrayList<Path> todo = new ArrayList<>();
            Path root = Path.of(rootPath);
            BasicFileAttributes ra = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!ra.isDirectory() || ra.isSymbolicLink() || ra.isOther()) { t.tainted = true; return t; }
            todo.add(root);
            for (int i = 0; i < todo.size(); i++) {
                Path dir = todo.get(i);
                String dk = dir.equals(root) ? rootKey : rootKey + "/" + key(root.relativize(dir).toString().replace('\\', '/'));
                ArrayList<Entry> es = new ArrayList<>();
                java.util.HashSet<String> names = new java.util.HashSet<>();
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                    for (Path e : ds) {
                        BasicFileAttributes a = Files.readAttributes(e, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                        if (a.isSymbolicLink() || a.isOther() || !ModScanPatches.okName(e.getFileName())) { t.tainted = true; return t; }
                        if (!names.add(key(e.getFileName().toString()))) { t.tainted = true; return t; }   // two names that fold to one key (Wine: Media beside media): the table cannot tell them apart
                        es.add(new Entry(e.getFileName().toString(), a.isDirectory()));
                        if (a.isDirectory()) todo.add(e);
                    }
                }
                if (t.dirs.put(dk, es.toArray(new Entry[0])) != null) { t.tainted = true; return t; }
            }
        } catch (Throwable x) { t.tainted = true; t.dirs.clear(); }
        return t;
    }

    // ---- lookup ----

    /** The finished, clean table holding this key's root, else null (stock). Never blocks. O(log N), 0 allocations. */
    private static Table tableFor(String k) {
        RootIndex ri = rootIndex;
        if (ri == null || ri.keys.length == 0) return null;
        String[] ks = ri.keys;
        int pos = Arrays.binarySearch(ks, k);
        if (pos >= 0) return finished(ri.futures[pos]);
        int lo = (-pos - 1) - 1;   // largest root key < k
        if (lo < 0) return null;
        String p = ri.prefixes[lo];
        if (k.startsWith(p)) return finished(ri.futures[lo]);
        // Only if roots can be nested (e.g. /a and /a/b), walk back
        for (int i = lo - 1; i >= 0; i--) {
            if (k.startsWith(ri.prefixes[i])) return finished(ri.futures[i]);
            if (ks[i].charAt(0) != k.charAt(0)) break;   // another drive
        }
        return null;
    }

    private static Table finished(CompletableFuture<Table> f) {
        if (!f.isDone() || f.isCompletedExceptionally()) return null;
        Table t = f.getNow(null);
        return t == null || t.tainted ? null : t;
    }

    /** True when the path lies under a root (finished or not). Tests only. */
    static boolean under(File f) {
        String p = abs(f);
        var idx = roots;
        if (p == null || idx == null) return false;
        String k = key(p);
        for (String r : idx.keySet()) if (k.equals(r) || k.startsWith(r + "/")) return true;
        return false;
    }

    private static boolean verifyNow() { return answers.incrementAndGet() % 64 == 0; }

    /** The folder's names in stock order, or null: take stock. */
    @Guarded(value = "guard", orElse = "null")
    public static String[] list(File dir) {
        if (!guard.on) return null;
        String p = abs(dir);
        if (p == null) return null;
        String k = key(p);
        Table t = tableFor(k);
        if (t == null) return null;
        Entry[] es = t.dirs.get(k);
        if (es == null) return null;
        String[] out = new String[es.length];
        for (int i = 0; i < es.length; i++) out[i] = es[i].name();
        if (verifyNow()) {
            verified.incrementAndGet();
            String[] os = dir.list();
            if (!Arrays.equals(os, out)) { differ.incrementAndGet(); return os == null ? null : os; }
        }
        return out;
    }

    /** The name as the listed folder spells it on disk; "" when the folder is listed and holds no such name; null: take stock. */
    @Guarded(value = "guard", orElse = "null")
    public static String diskName(String folderAbs, String name) {
        if (!guard.on || name == null || !isAbsPath(folderAbs)) return null;
        String k = key(folderAbs);
        Table t = tableFor(k);
        if (t == null) return null;
        Entry[] es = t.dirs.get(k);
        if (es == null) return null;
        Entry hit = t.find(k, es, key(name));
        if (hit != null) return hit.name();
        return okNameStr(name) && !name.equals(".") && !name.equals("..") ? "" : null;
    }

    private static boolean okNameStr(String name) { return ModScanPatches.okNameStr(name); }

    /** 1 / 0, or -1: take stock. */
    @Guarded(value = "guard", orElse = "-1")
    public static int isDir(String absPath) {
        if (!guard.on || !isAbsPath(absPath)) return -1;
        String k = key(absPath);
        Table t = tableFor(k);
        if (t == null) return -1;
        int r;
        if (t.dirs.containsKey(k)) r = 1;
        else {
            int slash = k.lastIndexOf('/');
            String pk = slash > 0 ? k.substring(0, slash) : null;
            Entry[] parent = pk != null ? t.dirs.get(pk) : null;
            if (parent == null) return -1;
            String name = k.substring(slash + 1);
            Entry hit = t.find(pk, parent, name);
            r = hit == null ? -1 : hit.dir() ? 1 : 0;
            if (r < 0) {
                if (sep != '\\' || !okNameStr(name)) return -1;   // no exact entry on a case-sensitive system, or a name Windows would strip or resolve: stock
                r = 0;
            }
        }
        if (verifyNow()) {
            verified.incrementAndGet();
            int os = new File(absPath).isDirectory() ? 1 : 0;
            if (os != r) { differ.incrementAndGet(); return os; }
        }
        return r;
    }

    /** The exact string of {@code new File(absPath).toURI()}, or null: take stock. */
    public static String uri(String absPath) {
        try {
            int d = isDir(absPath);
            if (d < 0) return null;
            return uriString(new File(absPath).getPath(), d);
        } catch (Throwable x) { return null; }
    }

    /** File.toURI(): separators to '/', a leading '/', a trailing '/' for a folder, "//" more when the result starts with "//" (UNC). */
    static String uriString(String path, int d) throws java.net.URISyntaxException {
        String p = path;
        if (sep != '/') p = p.replace(sep, '/');
        if (!p.startsWith("/")) p = "/" + p;
        if (!p.endsWith("/") && d == 1) p += "/";
        if (p.startsWith("//")) p = "//" + p;
        return new URI("file", null, p, null).toString();
    }
}
