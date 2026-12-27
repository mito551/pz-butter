package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * modReadAhead (Plan 11b). The game reads each active mod's files twice on the join path: once as plain OS reads during
 * boot and the join's animation checksum and script load. From the first {@code ZomboidFileSystem.searchFolders} inside
 * the mod load (the first place the game has resolved a mod root), one daemon thread per root reads, and discards, the
 * four subtrees the checksum and script load read (media/animation, media/AnimSets, media/lua, media/script), so the OS
 * file cache is warm when the game reads them for real. Threads run at minimum priority and stop at the shared size
 * budget. {@link #preMenu} does the same for the mods of {@code mods/default.txt} at the first logo, ahead of the mod load
 * (O8); a folder warmed there is not read again.
 */
public final class ModReadAhead {
    private ModReadAhead() {}

    public static final Guard guard = Guard.auto("modReadAhead");

    /** Mod roots handed to the warm pass: proof that the searchFolders advice runs beside another mod's patch of the same method. */
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("modReadAhead");

    /** SPEC 1026: 1.5 GB. Volatile so the test can pin the gate; every read re-reads it. */
    public static volatile long BUDGET = 1_500_000_000L;

    /** Shared cross-thread budget: bytes read so far. */
    public static final AtomicLong budget = new AtomicLong();

    /** Test seam: when null (default), submits to the bounded Threads.bootPool() instead of spawning 1 thread per mod (328+ threads!). */
    public static volatile Consumer<Thread> LAUNCH = null;

    static final Set<String> warmed = Collections.synchronizedSet(new HashSet<>());

    /** Order small latency-bound script/lua files ahead of large binary animation trees so the 1.5 GB budget is spent on the bottleneck. */
    static final String[] SUBTREES = {"media/script", "media/lua", "media/AnimSets", "media/animation"};

    /** Two reader threads of their own at MIN_PRIORITY, so readahead never saturates Threads.bootPool() or contends with the main boot thread (F-008). */
    private static volatile java.util.concurrent.ExecutorService ioPool;
    private static volatile boolean warmCache;
    private static final java.util.concurrent.atomic.AtomicLong probeStartNs = new java.util.concurrent.atomic.AtomicLong(), probeBytes = new java.util.concurrent.atomic.AtomicLong();
    private static final ThreadLocal<java.nio.ByteBuffer> DIRECT_BUF = ThreadLocal.withInitial(() -> java.nio.ByteBuffer.allocateDirect(64 * 1024));

    private static java.util.concurrent.ExecutorService pool() {
        var ex = ioPool;
        if (ex == null) synchronized (ModReadAhead.class) {
            ex = ioPool;
            if (ex == null) ioPool = ex = Threads.daemonPool(2, "pzbutter-modReadAhead", Thread.MIN_PRIORITY);
        }
        return ex;
    }

    /** loadMod entry: the same two roots the game is about to search. */
    public static void warmMod(Object fileSystem, String modId) {
        if (!guard.on || modId == null) return;
        try {
            var fs = (zombie.ZomboidFileSystem) fileSystem;
            String dir = fs.getModDir(modId);
            if (dir == null) return;
            var mod = fs.getModInfoForDir(dir);
            warm(new File(mod.getCommonDir()));
            warm(new File(mod.getVersionDir()));
        } catch (Throwable t) { guard.fail(t); }
    }

    private static final java.util.regex.Pattern ENABLED = java.util.regex.Pattern.compile("(?m)^\\s*mod\\s*=\\s*\\\\?(.*?),?\\s*$");
    private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("(?m)^\\s*id\\s*=\\s*(.*?)\\s*$");
    private static final java.util.concurrent.atomic.AtomicBoolean preMenuDone = new java.util.concurrent.atomic.AtomicBoolean();

    /** The logo state's exit (O8): once, on the boot pool, so the menu does not wait. */
    public static void preMenu() {
        if (!guard.on || !preMenuDone.compareAndSet(false, true)) return;
        try {
            Threads.bootPool().execute(() -> {
                try {
                    List<File> roots = new ArrayList<>();
                    roots.add(new File(Dirs.zomboid(), "mods"));
                    for (File at = new File(System.getProperty("user.dir", ".")).getAbsoluteFile(); at != null; at = at.getParentFile()) {
                        File[] items = new File(at, "workshop/content/108600").listFiles();
                        if (items == null) continue;
                        for (File item : items) roots.add(new File(item, "mods"));
                        break;
                    }
                    for (File dir : modDirs(new File(Dirs.zomboid(), "mods/default.txt"), roots)) warm(dir);
                } catch (Throwable t) { guard.fail(t); }
            });
        } catch (Throwable t) { guard.fail(t); }
    }

    static Set<String> enabledIds(String defaultTxt) {
        Set<String> ids = new HashSet<>();
        for (var m = ENABLED.matcher(defaultTxt); m.find(); ) ids.add(m.group(1));
        return ids;
    }

    /** For every enabled mod under one of the roots: its common folder and its newest 42 folder. */
    static List<File> modDirs(File defaultTxt, List<File> roots) throws java.io.IOException {
        List<File> out = new ArrayList<>();
        if (!defaultTxt.isFile()) return out;
        Set<String> ids = enabledIds(Files.readString(defaultTxt.toPath()));
        for (File root : roots) {
            File[] mods = root.listFiles(File::isDirectory);
            if (mods == null) continue;
            for (File mod : mods) {
                File common = new File(mod, "common");
                File newest = null;
                File[] versions = mod.listFiles(v -> v.isDirectory() && v.getName().startsWith("42"));
                if (versions != null) for (File v : versions) if (newest == null || v.getName().compareTo(newest.getName()) > 0) newest = v;
                File info = newest != null && new File(newest, "mod.info").isFile() ? new File(newest, "mod.info") : new File(common, "mod.info");
                if (!info.isFile()) continue;
                String id = readModId(info.toPath());
                if (id == null || !ids.contains(id)) continue;
                if (common.isDirectory()) out.add(common);
                if (newest != null) out.add(newest);
            }
        }
        return out;
    }

    /** Fast line-by-line id= extraction from mod.info (stops at first match; no regex, no whole-file read). */
    private static String readModId(java.nio.file.Path info) throws java.io.IOException {
        try (var br = Files.newBufferedReader(info, java.nio.charset.StandardCharsets.ISO_8859_1)) {
            for (String line; (line = br.readLine()) != null; ) {
                int len = line.length(), i = 0;
                while (i < len && line.charAt(i) <= ' ') i++;
                if (i + 3 <= len && line.charAt(i) == 'i' && line.charAt(i + 1) == 'd') {
                    int j = i + 2;
                    while (j < len && line.charAt(j) <= ' ') j++;
                    if (j < len && line.charAt(j) == '=') {
                        j++;
                        while (j < len && line.charAt(j) <= ' ') j++;
                        int end = len;
                        while (end > j && line.charAt(end - 1) <= ' ') end--;
                        return line.substring(j, end);
                    }
                }
            }
        }
        return null;
    }

    public static void warm(File dir) {
        if (!guard.on || dir == null) return;
        try {
            if (budget.get() >= BUDGET || warmCache) return;
            if (!warmed.add(dir.toPath().toAbsolutePath().normalize().toString())) return;
            WORK.increment();
            Consumer<Thread> custom = LAUNCH;
            if (custom != null) {
                Thread t = Threads.daemon(() -> warmDir(dir), "pzbutter-modReadAhead");
                t.setPriority(Thread.MIN_PRIORITY);
                custom.accept(t);
            } else {
                pool().execute(() -> warmDir(dir));
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    @Guarded("guard")
    static void warmDir(File root) {
        for (String sub : SUBTREES) {
            File d = new File(root, sub);
            if (d.isDirectory()) readTree(d);
        }
    }

    static void readTree(File dir) {
        if (budget.get() >= BUDGET || warmCache) return;
        try {
            Files.walkFileTree(dir.toPath(), java.util.EnumSet.of(java.nio.file.FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE, new java.nio.file.SimpleFileVisitor<>() {
                @Override public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path d, java.nio.file.attribute.BasicFileAttributes attrs) {
                    return (budget.get() >= BUDGET || warmCache) ? java.nio.file.FileVisitResult.TERMINATE : java.nio.file.FileVisitResult.CONTINUE;
                }
                @Override public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                    if (budget.get() >= BUDGET || warmCache) return java.nio.file.FileVisitResult.TERMINATE;
                    if (attrs.isRegularFile()) readPath(file);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
                @Override public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path file, java.io.IOException exc) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } catch (java.io.IOException ignored) { }
    }

    static void readFile(File f) { readPath(f.toPath()); }

    private static void readPath(java.nio.file.Path p) {
        if (warmCache) return;
        java.nio.ByteBuffer buf = DIRECT_BUF.get();
        long fileBytes = 0;
        long t0 = LAUNCH == null && probeBytes.get() < 4_000_000L ? System.nanoTime() : 0L;
        try (var ch = java.nio.channels.FileChannel.open(p, java.nio.file.StandardOpenOption.READ)) {
            for (;;) {
                buf.clear();
                int n = ch.read(buf);
                if (n <= 0) break;
                fileBytes += n;
                if (budget.get() + fileBytes >= BUDGET) break;
            }
        } catch (java.io.IOException e) {
            // unreadable file: skip; the warm pass never holds the game back
        }
        if (fileBytes > 0) {
            budget.addAndGet(fileBytes);
            // Warm OS page-cache detector: if first 4 MB read at > 2 GB/s, files are already in RAM — stop copying kernel->user bytes
            if (t0 != 0L) {
                long dt = System.nanoTime() - t0;
                long ns = probeStartNs.addAndGet(dt);
                long bs = probeBytes.addAndGet(fileBytes);
                if (bs >= 4_000_000L && ns > 0 && (bs * 1000L) / ns > 2000L) {
                    warmCache = true;
                }
            }
        }
    }
}
