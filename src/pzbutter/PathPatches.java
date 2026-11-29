package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * spikeSpans: pathfinding is split between the game thread (a behaviour asks for a path) and the native
 * pathfinding thread (the search runs). Both halves get a span so the spike line can name them separately.
 */
@On(Threads.Kind.ANY)
public final class PathPatches {
    private PathPatches() {}

    @Patch(className = "zombie.pathfind.PathFindBehavior2", methodName = "update")
    @Uses("spikeSpans")
    public static class BehaviorUpdate {
        public static long startNs;
        public static int depth;   // both update overloads are hooked and one calls the other: only the outer pair counts

        @Patch.OnEnter
        public static void enter() {
            if (Threads.main() && depth++ == 0) startNs = Spans.guard.on ? System.nanoTime() : 0;
        }

        @Patch.OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() {
            if (!Threads.main() || depth == 0 || --depth > 0 || !Spans.guard.on || startNs == 0) return;
            try {
                Spans.add(Spans.PATHFIND, startNs, System.nanoTime());
            } catch (Throwable t) {
                Spans.guard.fail(t);
            } finally {
                startNs = 0;
            }
        }
    }

    /** updateThread, not runInner: runInner also holds the thread's wait() for the next request, which is idle time. */
    @Patch(className = "zombie.pathfind.nativeCode.PathfindNativeThread", methodName = "updateThread")
    @Uses("spikeSpans")
    public static class NativeSearch {
        public static long startNs;

        @Patch.OnEnter
        public static void enter() {
            if (Spans.guard.on) startNs = System.nanoTime();
        }

        @Patch.OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() {
            if (!Spans.guard.on || startNs == 0) return;
            try {
                Spans.addOff(Spans.PATHFIND, startNs, System.nanoTime());
            } catch (Throwable t) {
                Spans.guard.fail(t);
            } finally {
                startNs = 0;
            }
        }
    }
}
