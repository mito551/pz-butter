package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * devVboRunCensus (audit R-03, C-424, measurement only): how many runs VBORenderer.flush draws. renderNextRun takes each off the front of
 * an ArrayList, so the cost grows with the square of this number; vboQueueFast is worth it only if it is large. Render thread only.
 */
@On(Threads.Kind.ANY)
public final class VboRunCensus {
    private VboRunCensus() {}

    public static final Guard guard = new Guard("devVboRunCensus");
    private static final VarHandle RUNS = Game.field(zombie.core.opengl.VBORenderer.class, "runs", ArrayList.class);

    static long flushes, runs, over16;
    static int max;

    static void init() { guard.on = Settings.enabled && Settings.flag("devVboRunCensus") && RUNS != null; }

    @Guarded(value = "guard", check = true)
    public static void flush(Object renderer) {
        Threads.assertRender("devVboRunCensus flush");
        note(((ArrayList<?>) RUNS.get((zombie.core.opengl.VBORenderer) renderer)).size());
    }

    static void note(int size) {
        flushes++;
        runs += size;
        if (size > 16) over16++;
        if (size > max) max = size;
        if (flushes % 5000 == 0) Log.say(line());
    }

    static String line() {
        return "devVboRunCensus: " + flushes + " flushes, " + runs + " runs, most " + max + " in one, " + over16 + " flushes over 16";
    }

    @Patch(className = "zombie.core.opengl.VBORenderer", methodName = "flush")
    @Uses({"devVboRunCensus"})
    @On(Threads.Kind.RENDER)
    public static class Flush {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { VboRunCensus.flush(self); }
    }
}
