package pzbutter;

import java.util.List;
import se.krka.kahlua.vm.Prototype;

final class LuaBakeTest {
    private LuaBakeTest() {}

    static void run() throws Exception {
        saveAlternatesTheJar();
        collectKeepsEachRootOnce();
        bakeCompilesEveryFunctionOnce();
        bakeKeepsToTheCapAndTheEnteredFirst();
        System.out.println("ok luaBake");
    }

    /** Windows will not replace the jar a launch holds open: every save writes the other name and the list names it. */
    private static void saveAlternatesTheJar() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("luabake-alt");
        LuaJitCache.reset();
        LuaJitCache.dir = dir;
        for (int i = 0; i < 3; i++) LuaJitCache.kept.put("pzbutter/luaengine/Fake" + i, new byte[] {1});
        LuaJitCache.minToSave = 1;
        check(LuaJitCache.save(dir, "g1"), "first save");
        check(LuaJitCache.jarOf(dir).getFileName().toString().equals(LuaJitCache.JAR2), "the first save of a fresh folder writes luajit-2.jar: " + LuaJitCache.jarOf(dir));
        try (var hold = new java.util.zip.ZipFile(LuaJitCache.jarOf(dir).toFile())) {   // open, as a running launch has it
            LuaJitCache.minNew = 1;
            LuaJitCache.kept.put("pzbutter/luaengine/Fake9", new byte[] {2});
            check(LuaJitCache.save(dir, "g1"), "second save while the jar is open");
        }
        check(LuaJitCache.jarOf(dir).getFileName().toString().equals(LuaJitCache.JAR), "the second save goes back to luajit.jar");
        check(LuaJitCache.usable(dir), "the pair is usable");
        LuaJitCache.reset();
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
        int made = LuaBake.run(all, 100, Long.MAX_VALUE, 0);
        check(made == 5, "the main chunk and four small functions compile, got " + made);
        check(LuaBake.run(all, 100, Long.MAX_VALUE, 0) == 0, "a second pass compiles nothing");
        check(LuaJitCache.wasDeclined(LuaJitCompiler.key(all.get(5))), "the big function is recorded as declined");
        LuaJitCache.reset();
        LuaJit.T.reset();
    }

    /** Only entered functions, most entered first, and no more classes once the byte cap is passed. */
    private static void bakeKeepsToTheCapAndTheEnteredFirst() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("luabake-cap");
        LuaJitCache.reset();
        LuaJitCache.dir = dir;
        LuaJit.T.reset();
        LuaBake.reset();
        Prototype root = LuaJitTest.compile("local function a(x) return x + 4001 end local function b(x) return x + 4002 end local function c(x) return x + 4003 end return a");
        List<Prototype> all = LuaBake.flatten(root);   // root, a, b, c
        LuaJit.T.CALLS[LuaJit.T.slot(all.get(2), true)] = 50;   // b is the most entered
        LuaJit.T.CALLS[LuaJit.T.slot(all.get(1), true)] = 5;    // a next; c never
        check(LuaBake.run(all, 100, Long.MAX_VALUE, 1) == 2, "only the two entered functions compile");
        check(LuaJit.jit(all.get(3)) == null, "c, never entered, stays interpreted");
        LuaJitCache.reset();
        LuaJit.T.reset();
        LuaJitCache.dir = dir;
        Prototype root2 = LuaJitTest.compile("local function a(x) return x + 5001 end local function b(x) return x + 5002 end local function c(x) return x + 5003 end return a");
        List<Prototype> all2 = LuaBake.flatten(root2);
        for (int i = 1; i <= 3; i++) LuaJit.T.CALLS[LuaJit.T.slot(all2.get(i), true)] = 10 * i;
        check(LuaBake.run(all2, 100, 1, 1) == 1, "a cap of one byte stops after the first class: " + LuaJitCache.keptBytes.get());
        check(LuaJit.jit(all2.get(3)) != null && LuaJit.jit(all2.get(1)) == null, "the most entered function (c) went first");
        LuaJitCache.reset();
        LuaJit.T.reset();
    }
}
