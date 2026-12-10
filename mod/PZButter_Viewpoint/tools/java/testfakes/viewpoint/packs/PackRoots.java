package viewpoint.packs;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Test fake: PackRoots.add records. */
public final class PackRoots {
    public static final List<Path> roots = new ArrayList<>();

    private PackRoots() {}

    public static synchronized void add(Path root) { roots.add(root); }
}
