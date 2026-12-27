package pzbutter;

/**
 * C-355 arrival boost (held, hidden switch {@code vp.arrivalBoost}): for 10 s after the player first exists in the world and after a jump of more than
 * 100 tiles (teleport, far respawn), Viewpoint's chunk-build budget is at least 4 ms. Only the number buildBudget returns changes, so nothing has to be put
 * back, and a larger value Viewpoint itself chose stays.
 *
 * The far world has its own switches, one per number, because another mod's author reports a crash of Viewpoint's far thread with more jobs: for 15 s after the same
 * arrival {@code vp.arrivalFarBudget} (3 ms), {@code vp.arrivalShellJobs} (8) and {@code vp.arrivalCellJobs} (8); always {@code vp.farWorkers} (4 threads
 * from 12 CPU threads, 3 from 8). Viewpoint reads all four inside FarWorld.update, on the game thread, so they are raised when it starts and put back when
 * it returns: the options screen, Viewpoint's own save and the player's edits only ever see the player's values.
 */
public final class VpArrival {
    public static final AddonGate gate = Addons.vpGap("arrivalBoost");
    static final long BOOST_NS = 4_000_000L, HOLD_NS = 10_000_000_000L;
    static final float JUMP_TILES = 100f;

    static final long FAR_HOLD_NS = 15_000_000_000L;

    private static long untilNs;
    static long farUntilNs;
    private static float lastX, lastY;
    private static boolean seen;   // buildBudget runs on the game thread only

    static boolean jumped(float px, float py, float x, float y) { return Math.abs(x - px) + Math.abs(y - py) > JUMP_TILES; }

    /** Raise-only: Viewpoint's own budget, or the boost while it lasts. */
    static long boosted(long ns, long nowNs, long untilNs) { return nowNs < untilNs ? Math.max(ns, BOOST_NS) : ns; }

    /** @Patch.OnExit from ChunkBuilds.buildBudget(int, boolean). */
    public static long onBuildBudget(long ret) {
        if (!gate.on) return ret;
        try {
            long now = System.nanoTime();
            look(now);
            return boosted(ret, now, untilNs);
        } catch (Throwable t) { gate.fail(t); return ret; }
    }

    private static void look(long now) {
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[0];
        if (p == null) return;
        float x = p.getX(), y = p.getY();
        if (!seen || jumped(lastX, lastY, x, y)) {
            untilNs = now + HOLD_NS;
            farUntilNs = now + FAR_HOLD_NS;
        }
        seen = true;
        lastX = x;
        lastY = y;
    }

    static int workers(int cpus) { return cpus >= 12 ? 4 : cpus >= 8 ? 3 : 2; }

    /** One of the far world's numbers. */
    static final class Far {
        final AddonGate gate;
        private final String cls, field;
        private final float want;
        private final boolean arrival;
        private Object num;
        private VpTiers.Swap swap;

        Far(String name, String cls, String field, float want, boolean arrival) {
            gate = Addons.vpGap(name);
            this.cls = cls;
            this.field = field;
            this.want = want;
            this.arrival = arrival;
        }

        boolean raise(boolean arrived) {
            if (!gate.on || arrival && !arrived) return false;
            try {
                if (swap == null) {
                    num = VpPacing.number(cls, field);
                    if (num == null) return false;
                    swap = new VpTiers.Swap(VpPacing.numberValue, num);
                }
                return swap.writeIfLess(want);
            } catch (Throwable t) { gate.fail(t); return false; }
        }
    }

    static final Far[] FAR = {
        new Far("arrivalFarBudget", "viewpoint.far.FarWorld", "BUDGET", 3f, true),
        new Far("arrivalShellJobs", "viewpoint.far.FarShell", "JOBS", 8f, true),
        new Far("arrivalCellJobs", "viewpoint.far.FarWorld", "JOBS", 8f, true),
        new Far("farWorkers", "viewpoint.far.FarWorkers", "THREADS", workers(Runtime.getRuntime().availableProcessors()), false),
    };

    private static boolean farActive;

    /** @Patch.OnEnter from FarWorld.update. */
    public static void onFarEnter() {
        boolean any = false, needArrival = false;
        for (int i = 0; i < FAR.length; i++) {
            Far f = FAR[i];
            if (f.gate.on) {
                any = true;
                if (f.arrival) needArrival = true;
            }
        }
        if (!any) return;
        boolean arrived = false;
        if (needArrival) {
            long now = System.nanoTime();
            look(now);
            arrived = now < farUntilNs;
        }
        boolean swapped = false;
        for (int i = 0; i < FAR.length; i++) swapped |= FAR[i].raise(arrived);
        farActive = swapped;
    }

    /** @Patch.OnExit (also on throwable) from FarWorld.update. */
    public static void onFarExit() {
        if (!farActive) return;
        farActive = false;
        for (int i = 0; i < FAR.length; i++) {
            VpTiers.Swap s = FAR[i].swap;
            if (s != null) s.restore();
        }
    }
}
