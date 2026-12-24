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
        protoCodecRoundTripParity();
        bundleCompilesAndSplitsHugeFunctions();
        bundleIndexZeroParseLoadAndBind();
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

    /** LuaProtoCodec round-trips code, constants (nil/bool/double/string), lines, locvars, and nested prototypes identically. */
    private static void protoCodecRoundTripParity() throws Exception {
        String src = "local function inner(a, b)\n  local s = 'hi'\n  if a then return b + 3.5 else return nil end\nend\nreturn inner(true, 10), false, 'ok'";
        Prototype orig = LuaJitTest.compile(src);
        byte[] enc = LuaProtoCodec.encode(orig);
        check(enc != null && enc.length > 20, "encoded non-empty");
        Prototype dec = LuaProtoCodec.decode(enc);
        check(dec != null, "decoded");
        check(LuaJitCompiler.key(orig).equals(LuaJitCompiler.key(dec)), "root key identical");
        check(orig.prototypes.length == dec.prototypes.length && orig.prototypes.length == 1, "nested count matches");
        check(LuaJitCompiler.key(orig.prototypes[0]).equals(LuaJitCompiler.key(dec.prototypes[0])), "nested key identical");
        check(java.util.Arrays.equals(orig.lines, dec.lines), "line table preserved");
        check(java.util.Arrays.equals(orig.locvars, dec.locvars), "locvars preserved");
        // Execute both on fresh KahluaThreads and compare results
        var p = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var env = p.newTable(); se.krka.kahlua.stdlib.BaseLib.register(env);
        var th = new se.krka.kahlua.vm.KahluaThread(p, env);
        String r1 = java.util.Arrays.deepToString(th.pcall(new se.krka.kahlua.vm.LuaClosure(orig, env), new Object[0]));
        String r2 = java.util.Arrays.deepToString(th.pcall(new se.krka.kahlua.vm.LuaClosure(dec, env), new Object[0]));
        check(r1.equals(r2), "execution identical: " + r1 + " vs " + r2);
    }

    /** Per-file LuaBundleCompiler bundles multiple functions into 1 class AND splits >MAX_CODE huge functions into chunk methods. */
    private static void bundleCompilesAndSplitsHugeFunctions() throws Exception {
        StringBuilder src = new StringBuilder();
        src.append("local function helper(x) return x * 2 + 1 end\n");
        src.append("local function big(n)\n  local s = 0\n");
        for (int i = 1; i <= 500; i++) src.append("  if n >= ").append(i).append(" then s = s + ").append(i).append(" end\n");
        src.append("  local res = helper(s)\n  return res\nend\nreturn big, big(400)\n");
        Prototype root = LuaJitTest.compile(src.toString());
        LuaBundleCompiler.CompiledFile cf = LuaBundleCompiler.compileFile(root);
        check(cf != null, "bundle compiled");
        check(cf.compiledFunctions() == 3 && cf.splitFunctions() == 1, "3 functions compiled, 1 split: " + cf);
        var errs = java.lang.classfile.ClassFile.of().verify(cf.classBytes());
        check(errs.isEmpty(), "bundle class verifies: " + errs);
        // Load bundle and verify execution of split function matches stock Kahlua
        Class<?> cls = java.lang.invoke.MethodHandles.lookup().defineClass(cf.classBytes());
        LuaBundle bundle = (LuaBundle) cls.getDeclaredConstructor().newInstance();
        check(bundle.count() == 3 && bundle.hasFn(0) && bundle.hasFn(1) && bundle.hasFn(2), "all 3 functions present in bundle");
        var p = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var env = p.newTable(); se.krka.kahlua.stdlib.BaseLib.register(env);
        var th = new se.krka.kahlua.vm.KahluaThread(p, env);
        Object[] stock = th.pcall(new se.krka.kahlua.vm.LuaClosure(root, env), new Object[0]);
        var bigClosure = (se.krka.kahlua.vm.LuaClosure) stock[1];
        Object expected = stock[2];
        // Bind helper into LuaJit.T so inline CALL inside split big() invokes bundled helper too
        LuaBundle.bindTree(root, bundle);
        var cfFrame = th.currentCoroutine.pushNewCallFrame(bigClosure, null, 0, 0, 1, false, false);
        cfFrame.pc = 0;
        th.currentCoroutine.setTop(bigClosure.prototype.maxStacksize);
        th.currentCoroutine.objectStack[0] = Double.valueOf(400);
        bundle.runFn(2, th, cfFrame);
        int pc = cfFrame.pc;
        check(pc >= 0 && pc < bigClosure.prototype.code.length && (bigClosure.prototype.code[pc] & 63) == 30, "split function reached RETURN at pc=" + pc);
        int ra = (bigClosure.prototype.code[pc] >>> 6) & 255;
        Object got = th.currentCoroutine.objectStack[cfFrame.localBase + ra];
        check(java.util.Objects.equals(expected, got), "split function computed exact stock result: " + got + " vs " + expected);
        th.currentCoroutine.popCallFrame();
        LuaJit.T.reset();
    }

    /** End-to-end zero-parse boot: compileBatch -> jar -> LuaBundle.Index.loadAndBind skips LexState and pre-binds LuaJit.T. */
    private static void bundleIndexZeroParseLoadAndBind() throws Exception {
        String src = "local function add(a, b) return a + b end return add(17, 25)";
        Prototype root = LuaJitTest.compile(src);
        char[] chars = src.toCharArray();
        String preKey = LuaPrecompile.preKey("calc.lua", chars, chars.length);
        LuaBundleCompiler.BatchResult batch = LuaBundleCompiler.compileBatch(java.util.Map.of(preKey, root), "testgen1", 0);
        check(batch.filesCompiled() == 1 && batch.functionsCompiled() == 2, "batch compiled: " + batch);
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("luabundle-idx");
        java.nio.file.Path jar = dir.resolve("bundle.jar");
        try (var out = new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(jar))) {
            for (var e : batch.classes().entrySet()) {
                out.putNextEntry(new java.util.jar.JarEntry(e.getKey() + ".class")); out.write(e.getValue()); out.closeEntry();
            }
            for (var e : batch.resources().entrySet()) {
                out.putNextEntry(new java.util.jar.JarEntry(e.getKey())); out.write(e.getValue()); out.closeEntry();
            }
        }
        LuaBundle.Index.reset();
        LuaJit.T.reset();
        try (var cl = new java.net.URLClassLoader(new java.net.URL[] {jar.toUri().toURL()}, LuaBakeTest.class.getClassLoader())) {
            LuaBundle.Index.testLoader = cl;
            LuaBundle.Index.testGen = "testgen1";
            check(LuaBundle.Index.has(preKey), "index found preKey");
            Prototype loaded = LuaBundle.Index.loadAndBind(preKey, null, true);
            check(loaded != null && LuaBundle.Index.hits() == 1 && LuaBundle.Index.boundFunctions() == 2,
                "zero-parse load + 2 functions bound: hits=" + LuaBundle.Index.hits() + " bound=" + LuaBundle.Index.boundFunctions());
            check(LuaJit.compiledFast(loaded) instanceof LuaBundle.Entry, "root pre-bound in LuaJit.T");
            check(LuaJit.compiledFast(loaded.prototypes[0]) instanceof LuaBundle.Entry, "nested fn pre-bound in LuaJit.T");
        } finally {
            LuaBundle.Index.reset();
            LuaJit.T.reset();
        }
    }
}
