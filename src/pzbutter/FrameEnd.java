package pzbutter;

/**
 * The end of a game frame (GameWindow.frameStep exit, game thread, the frame clock already stopped). A feature signs its step up from its own
 * file, below its guard: {@code static { FrameEnd.join(guard, now -> tick()); }}. The step asks its switch itself, because some finish waiting work
 * after they were switched off. A throw counts against that step's guard and never reaches the other steps or the game.
 * <p>When another mod replaces the frame step, ModCompat switches off the guards handed to join: {@link HolderKeys#frameEnd} finds them in the
 * bytecode, so no list names them.
 */
public final class FrameEnd {
    private FrameEnd() {}

    public interface Step { void run(long nowNs) throws Throwable; }

    record Joined(Guard guard, Step step) {}

    static volatile Joined[] steps = {};

    /** The order among joined steps is not promised. {@code needs}: other guards whose feature does not work without this step. */
    public static void join(Guard guard, Step step, Guard... needs) { put(guard, step, true); }

    /** Runs after every step of {@link #join}: for the one that measures what the frame cost. */
    static void joinLast(Guard guard, Step step) { put(guard, step, false); }

    private static synchronized void put(Guard guard, Step step, boolean front) {
        var list = new java.util.ArrayList<>(java.util.List.of(steps));
        list.add(front ? 0 : list.size(), new Joined(guard, step));
        steps = list.toArray(Joined[]::new);
    }

    /** Called from the hook, which is copied into a game class: public. */
    public static void run() {
        try {
            Threads.assertMain("frame end");
            long now = System.nanoTime();
            for (Joined j : steps) {
                try { j.step.run(now); } catch (Throwable t) { j.guard.fail(t); }
            }
        } catch (Throwable t) { Log.say("frame end: " + t); }
    }
}
