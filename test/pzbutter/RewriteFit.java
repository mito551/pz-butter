package pzbutter;

import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarFile;

/**
 * Which rewrites do not fit a game jar: java -cp test-classes:classes:<game jar>:<ZombieBuddy> pzbutter.RewriteFit <game jar>.
 * One line per rewrite that finds no place in its class, or whose class is not there; tools/compat.sh compares two versions of the game.
 */
public final class RewriteFit {
    private RewriteFit() {}

    public static void main(String[] a) throws Exception {
        var out = System.out;
        System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        var lines = new TreeMap<String, TreeSet<String>>();
        try (JarFile jar = new JarFile(a[0])) {
            for (Rewrites.R r : Rewrites.ALL) {
                var e = jar.getEntry(r.cls() + ".class");
                String bad = null;
                Miss.take(null);
                if (e == null) bad = "no such class";
                else try {
                    if (r.fn().apply(jar.getInputStream(e).readAllBytes(), RewriteFit.class.getClassLoader()) == null) bad = Miss.take("no place found");
                } catch (Throwable t) { bad = "threw " + t; }
                if (bad != null) lines.computeIfAbsent(r.key() + "\t" + r.cls(), k -> new TreeSet<>()).add(bad);
            }
        }
        lines.forEach((k, v) -> out.println(k + "\t" + String.join("; ", v)));
        out.flush();
        System.exit(0);
    }
}
