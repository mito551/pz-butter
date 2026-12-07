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
 * {@code media} folder that differs only in case. Under Proton the JVM reports Windows and Wine folds case: inert there.
 */
public final class PathCase {
    private PathCase() {}

    public static final Guard guard = new Guard("xmlPathCase");
    private static final boolean LINUX = System.getProperty("os.name", "").startsWith("Linux");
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

    /** stock is resolveRelativePath's result; open is what the loader turns it into before opening it. */
    static String fix(String stock, boolean linux, UnaryOperator<String> open) {
        if (stock == null || !linux) return stock;
        if (Files.isRegularFile(Path.of(open.apply(stock)))) return stock;
        Path found = resolve(Path.of(stock));
        return found == null ? stock : found.toString();
    }

    public static String onResolved(String stock) {
        if (!guard.on) return stock;
        try {
            return fix(stock, LINUX, s -> zombie.ZomboidFileSystem.instance.resolveFileOrGUID(s));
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
