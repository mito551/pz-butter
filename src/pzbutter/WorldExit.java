package pzbutter;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntSupplier;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * World Exit: what PZ Butter does when the player leaves a world, in one place. The game's own exit (IngameState.exit) first draws the world until
 * the screen is black and then takes it apart, so whatever is emptied before it can fill up again. Hence the order:
 * <ol>
 * <li>before it: the reports, the settings put back, and the features with work still waiting ({@link Joined#beforeToo});
 * <li>after it: every feature that joined, so nothing of the old world stays reachable or shows up in the next one.
 * </ol>
 * A feature that keeps anything of the world joins in its init. If its emptying throws, the log names it and it stays off until the game is started
 * again; the others go on.
 */
@On(Threads.Kind.MAIN)
public final class WorldExit {
    private WorldExit() {}

    private static final List<Joined> ALL = new CopyOnWriteArrayList<>();

    /** A feature's part in the World Exit. */
    public static final class Joined {
        private final String key;
        private final Runnable empty;
        private Runnable off = () -> { };
        private IntSupplier holds = () -> 0;
        private boolean beforeToo;

        private Joined(String key, Runnable empty) { this.key = key; this.empty = empty; }

        /** How much it still keeps, for the log line. */
        public Joined holds(IntSupplier n) { holds = n; return this; }

        /** For a feature that reads its Key once at start: what else stops it. Its Key and the Guard of that name are switched off anyway. */
        public Joined off(Runnable r) { off = r; return this; }

        /** Work waits in it that must not run while the world is taken apart: empty it before the game's exit as well. */
        public Joined beforeToo() { beforeToo = true; return this; }

        /** Returns how much it kept. */
        private int empty() {
            int n = 0;
            try {
                n = holds.getAsInt();
                empty.run();
            } catch (Throwable t) {
                Log.say(key + " off until the next start: it could not let go of the world: " + t);
                Settings.force(List.of(key));
                for (Guard g : Guard.ALL) if (g.name.equals(key)) g.off();
                attempt(key, off);
            }
            return n;
        }
    }

    /** The feature with this Key keeps something of the world, and {@code empty} lets go of it. */
    public static Joined join(String key, Runnable empty) {
        assert Keys.BY_NAME.containsKey(key) : key + " is not a settings key";
        Joined j = new Joined(key, empty);
        ALL.add(j);
        return j;
    }

    /** How many slots of these arrays are in use: for {@link Joined#holds}. */
    static int filled(Object[]... arrays) {
        int n = 0;
        for (Object[] a : arrays) for (Object o : a) if (o != null) n++;
        return n;
    }

    private static void attempt(String what, Runnable r) {
        try { r.run(); } catch (Throwable t) { Log.say("world exit: " + what + ": " + t); }
    }

    /** IngameState.exit, before the game's own. */
    public static void leaving() {
        Threads.assertMain("world exit");
        for (Runnable report : List.<Runnable>of(/*@dev*/ DrawRecorder::report, /*@end*/ FramePacer::reportInputLatch, HordeBatch::report, LuaZombie::reportReadSkip,
                ChunkSave::report, PathCase::report, MeshFree::report, LoaderMips::report, TexDiskCache::report)) attempt("a report", report);
        attempt("reflexBoost", ReflexBoost::exitWorld);
        attempt("qualityGovernor", Quality::onMainMenu);
        attempt("memory", MemoryCare::onWorldExit);
        for (Joined j : ALL) if (j.beforeToo) j.empty();
    }

    /** IngameState.exit, after the game's own. */
    public static void left() {
        StringBuilder kept = new StringBuilder();
        for (Joined j : ALL) {
            int n = j.empty();
            if (n > 0) kept.append(kept.isEmpty() ? " " : ", ").append(j.key).append(' ').append(n);
        }
        Log.say("world exit: still kept after the game's own exit, now let go:" + (kept.isEmpty() ? " nothing" : kept));
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "exit")
    @Uses({"present", "qualityGovernor", "slackWork", "memory", "launch", "horde", "worldExitCleanupFix"})
    public static class Exit {
        @Patch.OnEnter
        public static void enter() { try { leaving(); } catch (Throwable t) { Log.say("world exit: " + t); } }

        @Patch.OnExit
        public static void exit() { try { left(); } catch (Throwable t) { Log.say("world exit: " + t); } }
    }

    /** Runs {@code r} with only what it joins, then puts the real features back. */
    static void only(Runnable r) {
        List<Joined> was = List.copyOf(ALL);
        ALL.clear();
        try { r.run(); } finally { ALL.clear(); ALL.addAll(was); }
    }
}
