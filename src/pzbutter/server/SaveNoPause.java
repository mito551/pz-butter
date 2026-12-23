package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * serverSaveNoPause: when a save takes longer than 600 ms the server freezes every player until it ends. Skipping the check is enough:
 * the "players are paused" flag then stays false, and the save's end sends the unpause packet only when it is true.
 */
@On(Threads.Kind.ANY)
public final class SaveNoPause {
    private SaveNoPause() {}

    public static final Guard guard = new Guard("serverSaveNoPause");

    @Guarded("guard")
    static void init() { guard.arm(); }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip() { return true; }

    @Patch(className = "zombie.network.ServerMap", methodName = "checkClientPause", strictMatch = true)
    @Uses({"serverSaveNoPause"})
    public static class Check {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return skip(); }
    }
}
