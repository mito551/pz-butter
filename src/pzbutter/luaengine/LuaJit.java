package pzbutter;

import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;

/** luaJit (C-172): hot Kahlua functions compiled to JVM bytecode. Task 1: the hook exists and does nothing yet. */
public final class LuaJit {
    private LuaJit() {}

    static final Guard guard = new Guard("luaJit", () -> {});

    /** The luaMainloop hook, after a frame switch reloaded the code array. Never throws. */
    public static void at(KahluaThread t, LuaCallFrame f) {}
}
