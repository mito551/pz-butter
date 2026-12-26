package pzbutter;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

/**
 * xmlPathCase (Plan 35 Task 4): an XML file that names another one (x_extends, x_include) in the wrong letter case loads on
 * Windows and fails on native Linux. When the game's resolved path is not a file, this looks for the one file below the same
 * {@code media} folder that differs only in case. A Linux server has its Workshop mods inside the game folder, and the game then
 * writes the whole path in lower case, mod folder included: every such file failed there (881 on one server, 2026-12-26), so the
 * search starts from the path as the XML file has it. Where the file system folds case the wrong name is already a file, so
 * nothing is looked up. Paths of the mods in {@link #BLOCKED}, which ship names differing only in case, stay as the game resolved them.
 */
public final class PathCase {
    private PathCase() {}

    public static final Guard guard = Guard.auto("xmlPathCase");
    static final java.util.Set<String> BLOCKED = java.util.Set.of("gunsofmarz", "marzguns", "hbammocraft", "hbtacreload", "hbvcefb42", "zhbvcef");
    private static final AtomicLong exact = new AtomicLong(), caseless = new AtomicLong(), unresolved = new AtomicLong();

    /** The regular file that missing names below its nearest {@code media} folder, ignoring case where that is unambiguous; or null. */
    static Path resolve(Path missing) {
        Path path = missing.toAbsolutePath().normalize(), root = path.getParent();
        while (root != null && (root.getFileName() == null || !root.getFileName().toString().equals("media"))) root = root.getParent();
        if (root != null && Files.isRegularFile(path)) { exact.incrementAndGet(); return path; }
        Path at = root;
        if (at != null) for (Path name : root.relativize(path)) {
            Path next = at.resolve(name);
            at = Files.exists(next) ? next : onlyMatch(at, name.toString());
            if (at == null) break;
        }
        if (at == null || !Files.isRegularFile(at)) { unresolved.incrementAndGet(); return null; }
        caseless.incrementAndGet();
        return at;
    }

    private static Path onlyMatch(Path dir, String name) {
        Path found = null;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path e : entries) {
                if (!e.getFileName().toString().equalsIgnoreCase(name)) continue;
                if (found != null) return null;
                found = e;
            }
        } catch (IOException e) {
            return null;
        }
        return found;
    }

    static boolean blocked(Path path) {
        for (Path name : path) if (BLOCKED.contains(name.toString().toLowerCase(java.util.Locale.ROOT))) return true;
        return false;
    }

    /** stock is resolveRelativePath's result for the name rel in the file src; open is what the loader turns it into before opening it. */
    static String fix(String src, String rel, String stock, UnaryOperator<String> open) {
        if (stock == null) return stock;
        if (Files.isRegularFile(Path.of(open.apply(stock))) || blocked(Path.of(stock))) return stock;
        Path found = resolve(Path.of(src).resolveSibling(rel));
        return found == null ? stock : found.toString();
    }

    public static String onResolved(String src, String rel, String stock) {
        if (!guard.on) return stock;
        try {
            return fix(src, rel, stock, s -> zombie.ZomboidFileSystem.instance.resolveFileOrGUID(s));
        } catch (Throwable t) {
            guard.fail(t);
            return stock;
        }
    }

    static String stats() {
        return "xmlPathCase: exact " + exact.get() + ", case-insensitive " + caseless.get() + ", unresolved " + unresolved.get();
    }

    /** At world exit: the applied line, once a miss was looked up. */
    static void report() {
        if (exact.get() + caseless.get() + unresolved.get() > 0) Log.say(stats());
    }
}
