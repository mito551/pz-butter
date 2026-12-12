package pzbutter;

import java.util.Arrays;
import java.util.List;

/**
 * C-291 off-game check under Proton's wine (no game launch): WineList's tables against BootDirs.walk's for each folder given.
 * Run with the game's jre64/bin/java.exe, class path = the compiled PZ Butter classes + projectzomboid.jar; args: Windows paths.
 */
public final class WineListCheck {
    public static void main(String[] args) throws Exception {
        var walk = BootDirs.class.getDeclaredMethod("walk", String.class, String.class);
        walk.setAccessible(true);
        System.out.println("wine detected: " + Wine.detected());
        for (String win : args) {
            String k = BootDirs.key(win);
            long t0 = System.nanoTime();
            var m = WineList.list(List.of(win));
            long t1 = System.nanoTime();
            BootDirs.Table j = (BootDirs.Table) walk.invoke(null, win, k);
            long t2 = System.nanoTime();
            BootDirs.Table n = m == null ? null : m.get(k);
            int same = 0, diff = 0;
            String ex = null;
            if (n != null && !n.tainted && !j.tainted) {
                for (var e : j.dirs.entrySet()) {
                    if (Arrays.equals(e.getValue(), n.dirs.get(e.getKey()))) same++;
                    else { diff++; if (ex == null) ex = e.getKey() + " walk=" + Arrays.toString(e.getValue()) + " find=" + Arrays.toString(n.dirs.get(e.getKey())); }
                }
                if (n.dirs.size() != j.dirs.size()) { diff++; ex = "folder count find=" + n.dirs.size() + " walk=" + j.dirs.size(); }
            }
            System.out.printf("%s: find %d ms (%s), java walk %d ms (tainted %b); folders same %d, differ %d%s%n", win, (t1 - t0) / 1_000_000,
                n == null ? "not listed" : "tainted " + n.tainted, (t2 - t1) / 1_000_000, j.tainted, same, diff, ex == null ? "" : " e.g. " + ex.substring(0, Math.min(400, ex.length())));
        }
    }
}
