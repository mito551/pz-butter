package pzbutter;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;

/** C-157 diagnostic, temporary: depth of nested FastTransform calls per thread, every zombie/ class defined while premain runs, and which zombie classes got loaded during our own transform of IsoMovingObject. Written to a file in the temp dir because the game log is not ready that early. Remove before any merge. */
final class C157Trace {
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    private static final Path FILE = Path.of(System.getProperty("java.io.tmpdir"), "pzb-c157-defs.txt");
    private static int lines;
    private static Set<String> before;

    private C157Trace() {}

    static void write(String s) {
        try { if (lines++ < 6000) Files.writeString(FILE, s + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND); } catch (Throwable ignored) {}
    }

    private static Set<String> zombieClasses() {
        Set<String> out = new HashSet<>();
        try {
            Instrumentation inst = ZbAccess.instrumentation();
            if (inst != null) for (Class<?> c : inst.getAllLoadedClasses()) if (c.getName().startsWith("zombie.")) out.add(c.getName());
        } catch (Throwable t) { out.add("snapshot failed: " + t); }
        return out;
    }

    static void enter(String name, Class<?> redefining) {
        int d = DEPTH.get()[0]++;
        if (redefining == null && name != null && name.startsWith("zombie/"))
            write("def " + name + " thread=" + Thread.currentThread().getName() + " depth=" + d + " t=" + System.currentTimeMillis());
        if (redefining == null && "zombie/iso/IsoMovingObject".equals(name)) before = zombieClasses();
    }

    static void exit(String name, Class<?> redefining) {
        DEPTH.get()[0]--;
        if (redefining == null && "zombie/iso/IsoMovingObject".equals(name) && before != null) {
            Set<String> after = zombieClasses();
            after.removeAll(before);
            write("loaded during our transform of IsoMovingObject (" + after.size() + "): " + after);
            before = null;
        }
    }
}
