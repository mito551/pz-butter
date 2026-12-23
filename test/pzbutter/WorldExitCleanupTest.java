package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;

/** worldExitCleanupFix: oracle (listed statics emptied, others untouched). */
public final class WorldExitCleanupTest {
    static final ArrayList<Object> LIST = new ArrayList<>();
    static final HashMap<Object, Object> MAP = new HashMap<>();
    static Object nullable = new Object();
    static ArrayList<Object> unset;
    final ArrayList<Object> instanceField = new ArrayList<>();

    static void run() throws Exception {
        clearsOnlyWithTheKeyOn();
        nullAndMissingTargetsAreSafe();
        clearsPopulatedStaticCollections();
        targetsExistInGame();
        System.out.println("WorldExitCleanupTest ok");
    }

    static final String ME = "pzbutter.WorldExitCleanupTest";

    /** At the World Exit, and with its Key off the game's statics stay. */
    static void clearsOnlyWithTheKeyOn() {
        boolean was = WorldExitCleanup.guard.on;
        WorldExit.only(() -> {
            WorldExitCleanup.init();
            for (boolean on : new boolean[]{false, true}) {
                WorldExitCleanup.guard.on = on;
                WorldExitCleanup.cleared = 0;
                WorldExit.left();
                assert WorldExitCleanup.cleared > 0 == on : on + ": " + WorldExitCleanup.cleared;
            }
        });
        WorldExitCleanup.resetForTest(); WorldExitCleanup.guard.on = was;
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
