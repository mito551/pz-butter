package pzbutter;

import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * glRestoreBatch (audit R-08): while a character is rendered, Model.DrawChar re-applies 13 cached GL states after every clothing or
 * attachment sub-model, and performRenderCharacter does it once more at the end. With the key on the re-applications inside
 * performRenderCharacter after the first are skipped and one runs when it returns. A sub-model that changes GL state behind the cache would now leak it
 * to the next sub-model, so this stays off until a pixel check says otherwise. Render thread only.
 */
@On(Threads.Kind.ANY)
public final class GlRestoreBatch {
    private GlRestoreBatch() {}

    public static final Guard guard = new Guard("glRestoreBatch");
    private static final LongAdder WORK = Work.counter("glRestoreBatch");
    private static boolean inChar;
    private static boolean skipped;
    private static boolean first;

    @Guarded("guard")
    public static void init() { guard.arm(); }

    @Guarded(value = "guard", check = true)
    public static void begin() { inChar = true; skipped = false; first = true; }

    /** Leaves the character; true when a restore was held back and the caller has to run one now. */
    @Guarded(value = "guard", orElse = "false")
    public static boolean end() {
        boolean owed = inChar && skipped;
        inChar = false;
        skipped = false;
        return owed;
    }

    /** performRenderCharacter returned: run the one restore that was held back. */
    @Guarded("guard")
    public static void leave() {
        if (end()) zombie.core.opengl.GLStateRenderThread.restore();
    }

    /** True: hold this restore back. No key check of its own: only {@link #begin}, which has one, arms it. */
    @Guarded(value = "guard", orElse = "false")
    public static boolean skip() {
        if (!inChar) return false;
        // the first one runs: it takes the character's draws from performRenderCharacter's raw state to the cached one, as stock
        if (first) { first = false; return false; }
        skipped = true;
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.core.skinnedmodel.model.ModelSlotRenderData", methodName = "performRenderCharacter")
    @Uses({"glRestoreBatch"})
    public static class Character {
        @Patch.OnEnter
        public static void enter() { GlRestoreBatch.begin(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { GlRestoreBatch.leave(); }
    }

    @Patch(className = "zombie.core.opengl.GLStateRenderThread", methodName = "restore")
    @Uses({"glRestoreBatch"})
    public static class Restore {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return GlRestoreBatch.skip(); }
    }
}
