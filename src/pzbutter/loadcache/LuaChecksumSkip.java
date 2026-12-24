package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * luaChecksumSkip (O1): a client joining a server with DoLuaChecksum=false still reads every Lua and script file to make a
 * checksum nobody asks for (IsoWorld compares only when the option is on). Skipped in exactly that case.
 */
public final class LuaChecksumSkip {
    private LuaChecksumSkip() {}

    public static final Guard guard = Guard.auto("luaChecksumSkip");
    private static final java.util.concurrent.atomic.AtomicBoolean said = new java.util.concurrent.atomic.AtomicBoolean();

    static boolean decide(boolean on, boolean client, boolean serverChecks) { return on && client && !serverChecks; }

    public static boolean skip() {
        if (!guard.on) return false;
        try {
            if (!decide(true, zombie.network.GameClient.client, zombie.network.ServerOptions.instance.doLuaChecksum.getValue())) return false;
            if (said.compareAndSet(false, true)) Log.say("luaChecksumSkip: the server does not check Lua, so no client checksum is made");
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    @Patch(className = "zombie.network.NetChecksum$Checksummer", methodName = "addFile", strictMatch = true)
    @Uses({"luaChecksumSkip"})
    @On(Threads.Kind.ANY)
    public static class AddFile {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String relPath, @Patch.Argument(1) String absPath) {
            try { return LuaChecksumSkip.skip(); } catch (Throwable t) { LuaChecksumSkip.guard.fail(t); return false; }
        }
    }
}
