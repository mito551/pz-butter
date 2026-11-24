package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Dry run of launcher flags before JvmJson writes them: the game's own java starts with just those flags and {@code -version}. An unknown
 * flag or an AOT cache the JVM refuses stops the VM at start, which would keep PZ Butter from ever running to undo it. An AOT output path
 * is swapped for a temp file for the dry run. Anything that cannot be run counts as not ok.
 */
final class JvmPreflight {
    private JvmPreflight() {}

    /** The jar that holds this class: the dry run starts its main, which makes the JVM look at the whole classpath (-version alone never does). Test seam. */
    static Path selfJar;

    public static void main(String[] args) { }

    static boolean ok(List<String> flags, List<String> classpath) {
        Path tmp = null;
        try {
            Path java = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
            if (!Files.isRegularFile(java)) return false;
            List<String> cmd = new ArrayList<>();
            cmd.add(java.toString());
            List<String> cp = new ArrayList<>(classpath);
            for (String f : flags) {
                if (f.startsWith("-Djava.class.path=")) { cp = new ArrayList<>(List.of(f.substring(18).split(Pattern.quote(File.pathSeparator)))); continue; }   // the override replaces the launcher's, as in the real launch
                if (f.startsWith("-XX:AOTCacheOutput=")) { if (tmp == null) tmp = Files.createTempFile("pzbutter-preflight", ".aot"); Files.deleteIfExists(tmp); cmd.add("-XX:AOTCacheOutput=" + tmp); }
                else if (f.startsWith("-XX:AOTCache=")) continue;   // a use launch with a missing file is only a warning; nothing to prove
                else cmd.add(f);
            }
            Path self = selfJar != null ? selfJar : Path.of(JvmPreflight.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            cp.add(self.toString());
            cmd.add("-cp"); cmd.add(String.join(File.pathSeparator, cp));
            cmd.add("pzbutter.JvmPreflight");
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .directory(new File(System.getProperty("user.dir", "."))).start();
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); return false; }
            return p.exitValue() == 0;
        } catch (Throwable t) {
            return false;
        } finally {
            if (tmp != null) { try { Files.deleteIfExists(tmp); Files.deleteIfExists(tmp.resolveSibling(tmp.getFileName() + ".config")); } catch (Exception ignore) { } }
        }
    }
}
