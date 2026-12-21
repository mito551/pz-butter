package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;

/** worldExitCleanupFix: oracle (listed statics emptied, others untouched) and probe (hooks run once each, errors isolated). */
public final class WorldExitCleanupTest {
    static final ArrayList<Object> LIST = new ArrayList<>();
    static final HashMap<Object, Object> MAP = new HashMap<>();
    static Object nullable = new Object();
    static ArrayList<Object> unset;
    final ArrayList<Object> instanceField = new ArrayList<>();

    static void run() throws Exception {
        clearsRegisteredHooksAndIsolatesErrors();
        nullAndMissingTargetsAreSafe();
        clearsPopulatedStaticCollections();
        targetsExistInGame();
        System.out.println("WorldExitCleanupTest ok");
    }

    static final String ME = "pzbutter.WorldExitCleanupTest";

    static void clearsRegisteredHooksAndIsolatesErrors() {
        int[] ran = {0, 0};
        boolean was = WorldExitCleanup.guard.on;
        try {
            WorldExitCleanup.register(() -> { ran[0]++; throw new IllegalStateException("boom"); });
            WorldExitCleanup.register(() -> ran[1]++);
            WorldExitCleanup.register(null);
            WorldExitCleanup.guard.on = false;   // key off (enabled=false): the game's statics stay, other features' own clears still run
            WorldExitCleanup.cleared = 0;
            WorldExitCleanup.onWorldExit();
            assert ran[0] == 1 && ran[1] == 1 && WorldExitCleanup.cleared == 0 : ran[0] + "/" + ran[1] + "/" + WorldExitCleanup.cleared;
        } finally { WorldExitCleanup.resetForTest(); WorldExitCleanup.guard.on = was; }
    }

    static void nullAndMissingTargetsAreSafe() {
        WorldExitCleanup.clear(new WorldExitCleanup.Target(ME, "unset"));              // null collection
        WorldExitCleanup.clear(new WorldExitCleanup.Target(ME, "noSuchField"));
        WorldExitCleanup.clear(new WorldExitCleanup.Target("zombie.NoSuchClass", "x"));
        WorldExitCleanup.clear(new WorldExitCleanup.Target(ME, "instanceField"));      // not static: left alone
    }

    static void clearsPopulatedStaticCollections() {
        LIST.add(1); MAP.put(1, 2);
        WorldExitCleanup.clear(new WorldExitCleanup.Target(ME, "LIST"));
        WorldExitCleanup.clear(new WorldExitCleanup.Target(ME, "MAP"));
        assert LIST.isEmpty() && MAP.isEmpty();
        WorldExitCleanup.clear(new WorldExitCleanup.Target(ME, "nullable", true));
        assert nullable == null;
    }

    /** A typo in TARGETS would silently skip a target: every one must name a static field the game has (class not initialised). */
    static void targetsExistInGame() throws Exception {
        for (var t : WorldExitCleanup.TARGETS) {
            var f = Class.forName(t.cls(), false, WorldExitCleanup.class.getClassLoader()).getDeclaredField(t.field());
            assert java.lang.reflect.Modifier.isStatic(f.getModifiers()) : t;
        }
    }
}
