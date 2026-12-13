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

    /** Why the last dry run said no (exit code, timeout, or the child's first output lines); JvmJson logs it. Written on the jvmJson thread. */
    static volatile String why = "";

    private static String text(Path out) {
        try { return Files.readString(out); } catch (Throwable t) { return ""; }
    }

    /** Output of a JVM that stopped at its flags: an error line (a warning, such as the Wine affinity one, is not a refusal). */
    static boolean looksRefused(String o) {
        String l = o.toLowerCase(java.util.Locale.ROOT);
        return l.contains("error") || l.contains("unrecognized") || l.contains("invalid") || l.contains("could not") || l.contains("unable to");
    }

    /** The child's first 300 characters of output, for the log. */
    private static String head(Path out) {
        try { String t = Files.readString(out).strip(); return t.isEmpty() ? "" : ": " + t.substring(0, Math.min(300, t.length())).replace('\n', ' '); }
        catch (Throwable t) { return ""; }
    }

    static boolean ok(List<String> flags, List<String> classpath) {
        Path tmp = null, out = null;
        why = "";
        try {
            Path java = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
            if (!Files.isRegularFile(java)) { why = "no java at " + java; return false; }
            List<String> cmd = new ArrayList<>();
            cmd.add(java.toString());
            List<String> cp = new ArrayList<>(classpath);
            for (String f : flags) {
                if (f.startsWith("-Djava.class.path=")) { cp = new ArrayList<>(List.of(f.substring(18).split(Pattern.quote(File.pathSeparator)))); continue; }   // the override replaces the launcher's, as in the real launch
                if (f.startsWith("-XX:AOTCacheOutput=")) { if (tmp == null) tmp = Files.createTempFile("pzbutter-preflight", ".aot"); Files.deleteIfExists(tmp); cmd.add("-XX:AOTCacheOutput=" + tmp); }
                else if (f.startsWith("-XX:AOTConfiguration=")) { if (tmp == null) tmp = Files.createTempFile("pzbutter-preflight", ".aot"); cmd.add("-XX:AOTConfiguration=" + tmp + ".config"); }
                else if (f.startsWith("-XX:AOTCache=")) continue;   // a use launch with a missing file is only a warning; nothing to prove
                else cmd.add(f);
            }
            Path self = selfJar != null ? selfJar : Path.of(JvmPreflight.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            cp.add(self.toString());
            cmd.add("-cp"); cmd.add(String.join(File.pathSeparator, cp));
            cmd.add("pzbutter.JvmPreflight");
            out = Files.createTempFile("pzbutter-preflight", ".out");
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(out.toFile())
                .directory(new File(System.getProperty("user.dir", "."))).start();
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                // A JVM that refuses a flag stops within a second. One still alive after 15 s got through flag parsing and is writing its AOT cache at exit
                // (under Wine that child can hang: R-212, "no exit after 60 s" with only affinity warnings), so it counts as accepted unless it printed an error.
                p.destroyForcibly();
                String o = text(out);
                boolean ok = !looksRefused(o);
                if (!ok) why = "no exit after 15 s" + head(out);
                return ok;
            }
            int code = p.exitValue();
            if (code != 0) why = "exit " + code + head(out);
            return code == 0;
        } catch (Throwable t) {
            why = "could not run: " + t;
            return false;
        } finally {
            if (out != null) { try { Files.deleteIfExists(out); } catch (Exception ignore) { } }
            if (tmp != null) { try { Files.deleteIfExists(tmp); Files.deleteIfExists(tmp.resolveSibling(tmp.getFileName() + ".config")); } catch (Exception ignore) { } }
        }
    }
}
