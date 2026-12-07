package pzbutter;

import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;

/** The one interface every JIT-compiled Lua function class implements (luaJit, C-172). */
public interface LuaJitCompiled {
    void run(KahluaThread t, LuaCallFrame f);
}
