package viewpoint.render;

import java.util.ArrayList;
import java.util.List;

/** Test fake: PackModels.publish records. */
public final class PackModels {
    public static final List<Long> publishes = new ArrayList<>();

    private PackModels() {}

    public static void publish() { publishes.add(System.nanoTime()); }
}
