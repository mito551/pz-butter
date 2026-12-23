package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * animRecorderIdle: every moving object asks in every update whether the developer animation recorder should record it, which takes up
 * to two locks and a walk over the players. Until something switches the recorder on the answer is no.
 */
@On(Threads.Kind.ANY)
public final class AnimRecorderIdle {
    private AnimRecorderIdle() {}

    public static final Guard guard = new Guard("animRecorderIdle");
    private static volatile boolean used;

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** Something switched a recorder on or off: from here on the game answers. */
    public static void used() { used = true; }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean idle() { return !used; }

    static void resetForTest() { used = false; }

    /** Skipping leaves the method's default answer, false. */
    @Patch(className = "zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder", methodName = "isAnimationRecorderActive")
    @Uses({"animRecorderIdle"})
    public static class Ask {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return idle(); }
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder", methodName = "setAnimationRecorderActiveAll")
    @Uses({"animRecorderIdle"})
    public static class SetAll {
        @Patch.OnEnter
        public static void enter() { used(); }
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder", methodName = "setAnimationRecorderActiveForType")
    @Uses({"animRecorderIdle"})
    public static class SetType {
        @Patch.OnEnter
        public static void enter() { used(); }
    }

    /** Both overloads. */
    @Patch(className = "zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder", methodName = "setAnimationRecorderActiveForTypeWhenWithinRange")
    @Uses({"animRecorderIdle"})
    public static class SetRange {
        @Patch.OnEnter
        public static void enter() { used(); }
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder", methodName = "onTrigger_setAnimationRecorderTriggerFile")
    @Uses({"animRecorderIdle"})
    public static class Trigger {
        @Patch.OnEnter
        public static void enter() { used(); }
    }
}
