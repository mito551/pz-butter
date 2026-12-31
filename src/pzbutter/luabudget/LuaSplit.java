package pzbutter;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import pzbutter.horde.Events;
import se.krka.kahlua.integration.LuaCaller;
import zombie.Lua.Event;

/**
 * luajitCoord, F-027: pz-luajit runs all handlers of an event in one native call, so luaBudget, luaZombieLod and the mod event
 * filters never see a handler. Calling them one by one brings those back but costs a crossing per handler. Which one is faster depends on
 * the event, so it is measured: where a rule or filter could skip something, both ways run in turns for a few seconds, the faster one
 * stays, and the choice is checked again later. Every other event goes to pz-luajit untouched. Main thread only.
 */
public final class LuaSplit {
    private LuaSplit() {}

    static final Guard guard = new Guard("luajitCoord");
    /** Repeated per-frame events only: the ones a skip rule or filter may touch. */
    private static final Set<String> EVENTS = Set.of("OnTick", "OnTickEvenPaused", "OnPlayerUpdate", "OnZombieUpdate", "OnCharacterCollide");
    private static final int REFRESH = 600, MIN_REFRESH = 60, DEEP = 64;
    static volatile boolean on;
    /** Cached LuajitCoord.active() value (updated at init): avoids synchronized System.getProperty on every Event.trigger. */
    public static volatile boolean ljActive;
    private static int measuringCount;

    static final class Plan {
        final Event event;
        final Faster faster = new Faster();
        List<LuaBudget.Rule> rules = List.of();
        boolean filtered;
        int handlers = -1;
        long built;
        /** Hybrid contiguous-run plan: Event (native batch of unruled handlers) or LuaClosure (individual ruled/filtered handler). */
        Object[] runs;
        Plan(Event event) { this.event = event; }
    }

    private static final IdentityHashMap<Object, Plan> plans = new IdentityHashMap<>();
    static { WorldExit.join("luajitCoord", () -> { plans.clear(); measuringCount = 0; }).holds(plans::size); }   // the next world's Lua makes new events
    private static final Plan NONE = new Plan(null);
    private static final Plan[] timed = new Plan[DEEP];
    private static final long[] since = new long[DEEP];
    private static int depth;

    static void init() {
        ljActive = LuajitCoord.active();
        on = ljActive && guard.arm();
        plans.clear();
        measuringCount = 0;
    }

    /** Event.trigger entry, after every other hook. Null: pz-luajit runs the event. TRUE: the handlers were called here. */
    static Boolean enter(Event e, LuaCaller caller, Object[] args) {
        boolean force = LuaTiming.guard.on && ljActive;   // luaTiming times each handler, so it needs them one by one
        if (!on && !force || e == null || caller == null || e.callbacks.isEmpty() || !Threads.main()) return null;
        if (!force && !guard.on) return null;   // switched off inside a scene (devToggle)
        boolean one = force;
        Plan p = null;
        if (!force) try {
            p = plan(e);
            if (p == NONE || !wanted(p)) return null;
            boolean was = p.faster.measuring();
            one = p.faster.single(FrameClock.frameNo);
            boolean nowMeas = p.faster.measuring();
            if (!nowMeas) { if (was) { measuringCount = Math.max(0, measuringCount - 1); say(p); } }
            else {
                if (!was) measuringCount++;
                if (depth > 0 && depth <= DEEP) {
                    timed[depth - 1] = p;
                    since[depth - 1] = System.nanoTime();
                }
            }
        } catch (Throwable t) { guard.fail(t); if (!guard.on) on = false; return null; }
        if (!one) return null;
        try {
            if (!force && p != null && p.runs != null && p.handlers == e.callbacks.size() && !(LuaZombie.on && "OnZombieUpdate".equals(e.name))) {
                dispatchHybrid(e, p.runs, caller, args);
            } else {
                Events.each(e, caller, args);
            }
        }
        catch (Throwable t) { guard.fail(t); if (!guard.on) on = false; }
        return Boolean.TRUE;   // some handlers may have run: the event is never run a second time
    }

    /** Runs contiguous unruled runs via pz-luajit native batching and only crosses JNI individually for ruled/filtered handlers. */
    private static void dispatchHybrid(Event e, Object[] runs, LuaCaller caller, Object[] args) {
        var env = zombie.Lua.LuaManager.env;
        for (int i = 0; i < runs.length; i++) {
            Object item = runs[i];
            if (item instanceof Event sub) {
                sub.trigger(env, caller, args);
            } else if (item instanceof se.krka.kahlua.vm.LuaClosure c) {
                Events.callFiltered(e, c, caller, args);
            }
        }
    }

    /** Event.trigger entry and exit: one level per running event, so a measured event inside another one is told apart. */
    static void push() {
        if (!on || (measuringCount == 0 && depth == 0) || !Threads.main()) return;
        if (depth < DEEP) timed[depth] = null;
        depth++;
    }

    static void pop() {
        if (depth == 0 || !Threads.main()) return;
        Plan p = --depth < DEEP ? timed[depth] : null;
        if (p == null) return;
        timed[depth] = null;
        p.faster.add(System.nanoTime() - since[depth]);
    }

    private static void say(Plan p) {
        Faster f = p.faster;
        Log.say("luajitCoord: " + p.event.name + ": all at once " + Fmt.f1(f.batchNs / 1000) + " us, one by one with skips " + Fmt.f1(f.singleNs / 1000)
            + " us per event: " + (f.winner ? "one by one" : "all at once"));
    }

    private static Plan plan(Event e) {
        Plan p = plans.get(e);
        if (p == null) {
            p = EVENTS.contains(e.name) ? new Plan(e) : NONE;
            plans.put(e, p);
            if (p != NONE) measuringCount++;
        }
        if (p == NONE) return p;
        long now = FrameClock.frameNo;
        int n = e.callbacks.size();
        if (p.handlers < 0 || now - p.built >= (n == p.handlers ? REFRESH : MIN_REFRESH)) {
            p.rules = LuaBudget.rulesFor(e);
            p.filtered = Events.filtered(e);
            p.handlers = n;
            p.built = now;
            p.runs = buildRuns(e, p.filtered);
        }
        return p;
    }

    /** Partitions e.callbacks into contiguous unruled Event batches interleaved with individual ruled/filtered closures. */
    private static Object[] buildRuns(Event e, boolean hasFilters) {
        var cb = e.callbacks;
        int n = cb.size();
        if (n < 3) return null;
        var out = new java.util.ArrayList<Object>();
        Event run = null;
        int batched = 0;
        for (int i = 0; i < n; i++) {
            var c = cb.get(i);
            boolean individual = c == SoundCue.marker || LuaBudget.hasRule(e, c)
                || (LuaHeavyTicks.guard.on && LuaHeavyTicks.isCandidate(e.name, c))
                || (hasFilters && Events.hasFilter(e, i, c));
            if (individual) {
                if (run != null) { out.add(run); run = null; }
                if (c != SoundCue.marker) out.add(c);
            } else {
                if (run == null) run = new Event("", 0);
                run.callbacks.add(c);
                batched++;
            }
        }
        if (run != null) out.add(run);
        return batched >= 2 && out.size() < n ? out.toArray() : null;
    }

    /** Something could skip a handler of this event right now. */
    private static boolean wanted(Plan p) {
        if (p.filtered) return true;
        if (LuaHeavyTicks.guard.on && LuaHeavyTicks.isTargetEvent(p.event.name)) return true;
        for (LuaBudget.Rule r : p.rules) if (!r.off && (r.over || r.intervalMs > 0)) return true;
        return LuaZombie.on && "OnZombieUpdate".equals(p.event.name);
    }

    /** Which of two ways is faster: they take turns in blocks of frames, the middle block of each counts, the winner stays for a while. */
    static final class Faster {
        static final int FRAMES = 30, BLOCKS = 8, FIRST_HOLD = 450, HOLD = 3600;
        private int hold = FIRST_HOLD;   // the first choice falls into the seconds after loading: checked again soon, then ever less often
        /** One by one must be at least this much faster, so a tie leaves the event to pz-luajit. */
        static final double MARGIN = 0.97;
        private final double[] cost = new double[BLOCKS];
        private int block, frames;
        private long lastFrame = -1, ns, calls, until;
        private boolean measuring = true, winner;
        double batchNs, singleNs;

        boolean measuring() { return measuring; }

        /** True: this call goes one by one. */
        boolean single(long frame) {
            if (!measuring) {
                if (frame < until) return winner;
                measuring = true;
                block = frames = 0;
                ns = calls = 0;
                lastFrame = -1;
            }
            if (frame != lastFrame) {
                lastFrame = frame;
                if (frames++ == FRAMES && calls > 0) {
                    cost[block++] = (double) ns / calls;
                    frames = 1;
                    ns = calls = 0;
                    if (block == BLOCKS) { decide(frame); return winner; }
                } else if (frames > FRAMES) frames = FRAMES;   // no call was timed yet: the block goes on
            }
            return (block & 1) == 1;
        }

        void add(long spent) {
            if (measuring && frames > 1) { ns += spent; calls++; }   // drop frame 1 of each block: avoids LuaBudget catch-up burst bias after a batch block
        }

        private void decide(long frame) {
            batchNs = middle(0);
            singleNs = middle(1);
            winner = singleNs < batchNs * MARGIN;
            measuring = false;
            until = frame + hold;
            hold = Math.min(HOLD, 2 * hold);
        }

        private double middle(int first) {
            double[] v = new double[BLOCKS / 2];
            for (int i = 0; i < v.length; i++) v[i] = cost[first + 2 * i];
            Arrays.sort(v);
            return (v[v.length / 2 - 1] + v[v.length / 2]) / 2;
        }
    }
}
