package pzbutter;

import java.io.File;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * aotUnsigned: a copy of the game jar without its signature files. The JVM never puts a class of a signed jar into an AOT cache, so the
 * signed game jar leaves the whole game out of it; the copy lets the cache hold them. The copy is rebuilt when the game jar changes, but
 * never under a JVM that runs from it (that session keeps the old classes; see {@link #usable}).
 */
final class UnsignedJar {
    private UnsignedJar() {}

    static boolean isSignatureFile(String entry) {
        String e = entry.toUpperCase(Locale.ROOT);
        return e.startsWith("META-INF/") && e.indexOf('/', 9) < 0 && (e.endsWith(".SF") || e.endsWith(".EC") || e.endsWith(".RSA") || e.endsWith(".DSA"));
    }

    /** The classpath with the game jar entry (the stock relative name) replaced by the copy. */
    static String swap(String cp, String gameJarName, Path copy) {
        List<String> out = new ArrayList<>();
        for (String v : cp.split(java.util.regex.Pattern.quote(File.pathSeparator))) out.add(v.equals(gameJarName) ? copy.toString() : v);
        return String.join(File.pathSeparator, out);
    }

    private static Path stamp(Path copy) { return copy.resolveSibling(copy.getFileName() + ".src"); }

    private static boolean built(Path src, Path copy) throws java.io.IOException {
        return Files.isRegularFile(copy) && Files.isRegularFile(stamp(copy)) && Files.readString(stamp(copy)).equals(JvmFlags.fingerprint(src));
    }

    /**
     * True when the copy matches the game jar now. runningCp is this JVM's java.class.path: when it already runs from the copy a stale copy
     * is not replaced (the JVM holds it) and the answer is false, which sends the launcher json back to the stock form for the next launch.
     * Otherwise a missing or stale copy is built (copy, drop the signature files, rename), which takes a few seconds on the json thread.
     */
    static boolean usable(Path src, Path copy, String runningCp) {
        try {
            if (built(src, copy)) return true;
            if (runningCp != null && runningCp.contains(copy.toString())) {
                Log.say("aotCache: the game jar changed since the unsigned copy was made; this session runs the old copy, the next launch rebuilds it");
                return false;
            }
            Files.createDirectories(copy.getParent());
            Path tmp = copy.resolveSibling(copy.getFileName() + ".tmp");
            Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING);
            try (var fs = FileSystems.newFileSystem(tmp, Map.<String, Object>of())) {
                List<Path> sig = new ArrayList<>();
                try (var s = Files.list(fs.getPath("META-INF"))) { s.filter(p -> isSignatureFile("META-INF/" + p.getFileName())).forEach(sig::add); }
                for (Path p : sig) Files.delete(p);
            }
            Files.move(tmp, copy, StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(stamp(copy), JvmFlags.fingerprint(src));
            Log.say("aotCache: unsigned copy of the game jar made");
            return true;
        } catch (Throwable t) {
            Log.say("aotCache: unsigned copy failed: " + t);
            return false;
        }
    }
}
