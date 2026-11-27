package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** luaErrorThrottle: one instruction's error is formatted 3 times, then once per 100 counted; the game's counters see every one. */
final class LuaErrorThrottleTest {
    static void run() {
        cadence();
        repeatsStillReachTheList();
        rewrites();
        LuaErrorThrottle.guard.on = false;
        LuaErrorThrottle.reset();
        check(!LuaErrorThrottle.suppressed() && !LuaErrorThrottle.skipJava() && !LuaErrorThrottle.skipTrace(), "off: all of the game's formatting runs");
    }

    private static void cadence() {
        LuaErrorThrottle.reset();
        Object proto = new Object(), other = new Object();
        int formatted = 0, lines = 0;
        for (int i = 0; i < 303; i++) {
            var s = LuaErrorThrottle.count(proto, 12);
            if (s.n <= LuaErrorThrottle.SHOWN) formatted++;
            if (LuaErrorThrottle.due(s)) lines++;
        }
        check(formatted == 3 && lines == 3, "3 formatted and a line per 100: " + formatted + " " + lines);
        check(LuaErrorThrottle.count(proto, 13).n == 1 && LuaErrorThrottle.count(other, 12).n == 1, "another instruction or function starts again");
    }

    private static void repeatsStillReachTheList() {
        LuaErrorThrottle.reset();
        var list = se.krka.kahlua.vm.KahluaThread.m_errors_list;
        var kept = new java.util.ArrayList<>(list);
        int count = se.krka.kahlua.vm.KahluaThread.errorCount;
        try {
            list.clear();
            var s = LuaErrorThrottle.count(new Object(), 1);
            s.java = "java trace"; s.lua = "lua trace";
            LuaErrorThrottle.arm(s);
            check(LuaErrorThrottle.suppressed() && LuaErrorThrottle.skipJava() && LuaErrorThrottle.skipTrace(), "a repeat skips each formatting step");
            check(!LuaErrorThrottle.suppressed(), "and is over after the trace");
            check(list.equals(java.util.List.of("java trace", "lua trace")) && se.krka.kahlua.vm.KahluaThread.errorCount == count + 2, "as stock: two entries, two counts");
            for (int i = 0; i < 60; i++) { LuaErrorThrottle.arm(s); LuaErrorThrottle.skipTrace(); }
            check(list.size() <= 40, "the game's cap: " + list.size());
        } finally {
            list.clear(); list.addAll(kept);
            se.krka.kahlua.vm.KahluaThread.errorCount = count;
        }
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] vm = LuaErrorThrottle.rewriteThread(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l);
        check(vm != null && FastTransform.verifyError(vm, l) == null, "the interpreter verifies");
        check(gates(vm, "begin") == 1 && gates(vm, "end") == 1 && gates(vm, "skipTrace") == 1 && gates(vm, "skipJava") == 1, "one gate each");
        byte[] log = LuaErrorThrottle.rewriteLogger(FastTest.bytes("zombie/core/logger/ExceptionLogger.class"), l);
        check(log != null && FastTransform.verifyError(log, l) == null && gates(log, "suppressed") == 1 && gates(log, "print") == 1, "the logger verifies");
        check(LuaErrorThrottle.rewriteThread(FastTest.bytes("zombie/GameWindow.class"), l) == null
            && LuaErrorThrottle.rewriteLogger(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static int gates(byte[] cf, String name) {
        int n = 0;
        for (var m : ClassFile.of().parse(cf).methods())
            if (m.code().isPresent())
                for (var e : m.code().get().elementList())
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/LuaErrorThrottle") && i.name().equalsString(name)) n++;
        return n;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("LuaErrorThrottleTest: " + what); }
}
