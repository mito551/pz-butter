package pzbutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Audit aid for entityUpdateParallel (C-191): for each line of instance-scratch-<revision>.txt with the verdict {@code unseen}, the call
 * chain by which the update walk reaches each writer the line names, so the line can be judged (a chain through a path the calm filter or the
 * game thread keeps workers out of is no risk; a chain through ordinary zombie code is).
 * Run: java -cp build/test-classes:<game jars> pzbutter.InstanceChains <jar> <list file>
 */
final class InstanceChains {
    private InstanceChains() {}

    static final List<String> ROOTS = List.of("zombie.characters.IsoZombie.preupdate:()V", "zombie.characters.IsoZombie.update:()V",
        "zombie.characters.ecs.ECSEntity.frameStep:()V");

    /** Root-first chain to a method, at most {@code max} names long (the middle is elided). */
    static List<String> chain(Map<String, String> parents, String method, int max) {
        List<String> c = new ArrayList<>();
        for (String m = method; m != null && !m.isEmpty() && c.size() < 200; m = parents.get(m)) c.add(m.replaceAll(":.*", "").replaceFirst("^zombie\\.", ""));
        Collections.reverse(c);
        if (c.size() > max) { List<String> cut = new ArrayList<>(c.subList(0, max / 2)); cut.add("... " + (c.size() - max) + " more ..."); cut.addAll(c.subList(c.size() - max / 2, c.size())); return cut; }
        return c;
    }

    public static void main(String[] a) throws IOException {
        Map<String, String> parents = ScratchList.reachParents(Path.of(a[0]), ROOTS);
        for (String line : Files.readAllLines(Path.of(a[1]))) {
            String[] cols = line.split(" \\| ", 3);
            if (line.startsWith("#") || cols.length < 3 || !cols[1].equals("unseen")) continue;
            System.out.println(cols[0].substring(0, Math.min(cols[0].length(), 110)) + "\n   writers: " + cols[2]);
            for (String w : cols[2].split(" ")) {
                String name = w.replaceAll("\\(.*", "");
                String hit = null;
                for (String m : parents.keySet()) if (m.replaceAll(":.*", "").endsWith("." + name) || m.replaceAll(":.*", "").endsWith("/" + name)) { hit = m; break; }
                if (hit == null) { System.out.println("   " + name + ": not found in the walk"); continue; }
                System.out.println("   " + name + " <- " + String.join(" > ", chain(parents, hit, 8)));
            }
        }
    }
}
