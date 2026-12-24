package pzbutter;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.function.LongSupplier;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.Event;

/**
 * luaMinuteSpread: all handlers of EveryOneMinute and EveryTenMinutes run in the one frame in which the game's clock moves on. They run one
 * after another over the next frames instead, in their order, {@link #BUDGET_NS} a frame and at least one. When the same event comes
 * again, or the game saves, what is left runs first. A single slow handler still takes its time in one frame.
 */
public final class MinuteSpread {
    private MinuteSpread() {}

    static final Guard guard = Guard.auto("luaMinuteSpread");
    static { FrameEnd.join(guard, now -> frameEnd()); }
    static final long BUDGET_NS = 1_500_000L;

    private record Waiting(String event, Runnable run) {}
    private static final ArrayDeque<Waiting> Q = new ArrayDeque<>();
    private static boolean replaying;

    static { WorldExit.join("luaMinuteSpread", MinuteSpread::reset).holds(Q::size).beforeToo(); }

    static boolean spreads(String event) { return "EveryOneMinute".equals(event) || "EveryTenMinutes".equals(event); }

    /** Event.trigger entry (LuaPatches.Trigger): true = the handlers wait, the stock call is left out. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean take(Object event) {
        if (replaying || !(event instanceof Event e)) return false;
        boolean ours = spreads(e.name);
        if (!Q.isEmpty() && Threads.main()) {
            if ("OnSave".equals(e.name)) runAll(null);
            else if (ours) runAll(e.name);
        }
        if (!ours || e.callbacks.size() < 2 || !Threads.main()) return false;
        if (zombie.network.GameServer.server || zombie.characters.IsoPlayer.getInstance() == null) return false;
        for (LuaClosure c : List.copyOf(e.callbacks)) add(e.name, () -> call(e, c));
        return true;
    }

    /** One handler through the game's own trigger, so errors, timing and the other Lua hooks see it as usual. A handler removed meanwhile is left out. */
    private static void call(Event e, LuaClosure c) {
        if (!e.callbacks.contains(c)) return;
        Event one = new Event(e.name, -1);
        one.callbacks.add(c);
        one.trigger(zombie.Lua.LuaManager.env, zombie.Lua.LuaManager.caller, null);
    }

    static void add(String event, Runnable run) { Q.add(new Waiting(event, run)); }

    /** Runs what waits for that event, or everything with null. */
    static void runAll(String event) {
        ArrayDeque<Waiting> now = new ArrayDeque<>();
        for (Iterator<Waiting> it = Q.iterator(); it.hasNext(); ) {
            Waiting w = it.next();
            if (event == null || event.equals(w.event)) { it.remove(); now.add(w); }
        }
        for (Waiting w : now) run(w);
    }

    /** Frame end, game thread. */
    static void frameEnd() {
        if (Q.isEmpty()) return;
        try { frameEnd(guard.on ? BUDGET_NS : Long.MAX_VALUE, System::nanoTime); } catch (Throwable t) { guard.fail(t); }   // switched off: the rest runs at once
    }

    static void frameEnd(long budgetNs, LongSupplier clock) {
        long start = clock.getAsLong();
        do { run(Q.poll()); } while (!Q.isEmpty() && clock.getAsLong() - start < budgetNs);
    }

    private static void run(Waiting w) {
        boolean was = replaying;
        replaying = true;
        try { w.run.run(); } catch (Throwable t) { guard.fail(t); } finally { replaying = was; }
    }

    static int waiting() { return Q.size(); }

    /** The world was left (after its save): its handlers have nothing to act on any more. */
    static void reset() { Q.clear(); replaying = false; }
}
