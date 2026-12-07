package pzbutter;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/** Shared shell for the class rewriters: the target guard, the loader fallback, the state bookkeeping and the error log
 *  are identical; each subclass supplies the rewrite itself, where state/reason live, and what an untouched class says. */
abstract class ClassTransformer implements ClassFileTransformer {
    private final String target, logName;

    ClassTransformer(String target, String logName) {
        this.target = target;
        this.logName = logName;
    }

    @Override public final byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        try {
            // a redefine is transformed again (idempotent); a retransform never reaches a non-retransformable transformer
            if (className == null || !className.equals(target)) return null;
            diag(logName + ": transform called for " + target + (redefining != null ? " (redefine)" : " (first definition)"));
            byte[] out = rewrite(bytes, loader == null ? ClassLoader.getSystemClassLoader() : loader);
            if (out == null) state(false, notFound());
            else state(true, "");
            String line = successLine(out, redefining);
            if (line != null) Log.say(line);
            return out;
        } catch (Throwable t) {
            state(false, String.valueOf(t));
            try { Log.say(logName + " " + t); } catch (Throwable ignored) {}
            return null;
        }
    }

    /** C-195: a line in PZButter/transform-diag.txt (appended, never truncated: preload.log is reopened by every write, so it keeps only the last line). */
    static void diag(String line) {
        try { java.nio.file.Files.writeString(Dirs.state("transform-diag.txt").toPath(), System.currentTimeMillis() + " " + line + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND); } catch (Throwable ignored) {}
    }

    /** The rewrite; returns null when the target method or its expected instruction sites are missing. */
    abstract byte[] rewrite(byte[] bytes, ClassLoader loader);

    /** Where transformState/transformReason live (own statics, or another class's: WakeTransform stores them in StreamWake). */
    abstract void state(boolean ok, String reason);

    /** The reason a rewrite did not apply. Runs after the rewrite returned null, so it may read transformReason
     *  first (TexTransform keeps a specific reason the rewrite set for a sites-count mismatch). */
    abstract String notFound();

    /** The success log line, or null to log nothing (WakeTransform logs only on failure). */
    String successLine(byte[] out, Class<?> redefining) { return null; }
}
