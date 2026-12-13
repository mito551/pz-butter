package pzbutter;

import java.util.List;
import se.krka.kahlua.vm.Prototype;

final class LuaBakeTest {
    private LuaBakeTest() {}

    static void run() throws Exception {
        collectKeepsEachRootOnce();
        bakeCompilesEveryFunctionOnce();
        System.out.println("ok luaBake");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static void collectKeepsEachRootOnce() throws Exception {
        LuaBake.reset();
        LuaBake.forceWanted = true;
        Prototype root = LuaJitTest.compile("local function a(x) return x + 1 end local function b(x) return x + 2 end return a, b");
        var closure = new se.krka.kahlua.vm.LuaClosure(root, null);
        LuaBake.collect(closure);
        LuaBake.collect(closure);
        check(LuaBake.roots().size() == 1, "one root: " + LuaBake.roots().size());
        check(LuaBake.flatten(LuaBake.roots().get(0)).size() == 3, "root plus two functions");
        LuaBake.reset();
    }

    private static void bakeCompilesEveryFunctionOnce() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("luabake");
        LuaJitCache.reset();
        LuaJitCache.dir = dir;
        LuaJit.T.reset();
        LuaBake.reset();
        StringBuilder src = new StringBuilder();
        for (int i = 0; i < 4; i++) src.append("local function f").append(i).append("(x) return x + ").append(3000 + i).append(" end ");
        src.append("local function big(x) local t = {} ");
        for (int i = 0; i < 4000; i++) src.append("t[").append(i).append("] = x + ").append(i).append(" ");   // over MAX_CODE
        src.append("return t end return f0");
        Prototype root = LuaJitTest.compile(src.toString());
        List<Prototype> all = LuaBake.flatten(root);
        int made = LuaBake.run(all, 100);
        check(made == 5, "the main chunk and four small functions compile, got " + made);
        check(LuaBake.run(all, 100) == 0, "a second pass compiles nothing");
        check(LuaJitCache.wasDeclined(LuaJitCompiler.key(all.get(5))), "the big function is recorded as declined");
        LuaJitCache.reset();
        LuaJit.T.reset();
    }
}
