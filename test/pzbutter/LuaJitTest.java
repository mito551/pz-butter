package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;

/** luaJit (C-172) Task 1: the Prototype fields, the KahluaThread bridges and the re-entry hooks. */
final class LuaJitTest {
    private LuaJitTest() {}

    static void run() throws Exception {
        rewritesApply();
        everyFunctionCompiles();
        vanillaCompiles();
        selfCheckAgrees();
        notEnteredUnderDebugOrTracer();
        twoThreadsOnePrototype();
        backgroundInstalls();
        internalErrorTrips();
        differential();
        reusedCallRecord();
        javaMethods();
        thresholdCounts();
        keyStable();
        keyIgnoresLineInfo();
        cachedThresholdLoadsEarly();
        saveMergesSessions();
        saveBelowMinNewKeepsJar();
        interruptedSaveKeepsOldCache();
        declinedKeysSurvive();
        cacheRoundTrip();
        cacheFollowsWovenGeneration();
        cacheWithoutWovenJar();
        launcherPath();
        runtimeInWovenJar();
        System.out.println("ok luaJit");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static void rewritesApply() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(LuaJitRewrite.THREAD + ".class");
        byte[] chain = LuaErrorThrottle.rewriteThread(LuaLoadGate.rewriteThread(stock, l), l);
        byte[] vm = LuaJitRewrite.thread(chain, l);
        check(vm != null, "thread rewrite: " + LuaJitRewrite.note);
        check(FastTransform.verifyError(vm, l) == null, "the interpreter verifies with the bridges and hooks: " + FastTransform.verifyError(vm, l));
        ClassModel vmm = ClassFile.of().parse(vm);
        check(vmm.methods().stream().noneMatch(x -> x.methodName().stringValue().startsWith("pzb$")), "no member is added to KahluaThread (it is defined before our transformer runs)");
        check(LuaJitRewrite.thread(vm, l) == null, "a second pass over its own output changes nothing");
        int hooks = 0, size = 0;
        for (MethodModel x : vmm.methods()) {
            if (!x.methodName().equalsString("luaMainloop") || x.code().isEmpty()) continue;
            size = ((java.lang.classfile.attribute.CodeAttribute) x.code().get()).codeLength();
            for (var e : x.code().get())
                if (e instanceof InvokeInstruction ii && ii.owner().asInternalName().equals("pzbutter/LuaJit") && ii.name().equalsString("at")) hooks++;
        }
        check(hooks == LuaJitRewrite.RELOAD_SITES - 1, "one hook per covered reload site: " + hooks);
        check(size <= 7_900, "luaMainloop stays within the JIT size limit: " + size);
        System.out.println("luaJit: " + LuaJitRewrite.note + "; luaMainloop " + size + " bytes with the whole chain");
    }

    static se.krka.kahlua.vm.Prototype compile(String src) throws java.io.IOException {
        java.io.Reader r = new java.io.StringReader(src);
        return GameCompat.compile(r, "t", "t", null);
    }

    private static int[] compileAll(se.krka.kahlua.vm.Prototype p, String what) {
        int[] counts = {0, 0};   // compiled, declined
        byte[] b = LuaJitCompiler.compile(p, LuaJitCompiler.className(LuaJitCompiler.key(p)));
        if (b == null) counts[1]++;
        else {
            counts[0]++;
            var errs = ClassFile.of().verify(b);
            check(errs.isEmpty(), what + " does not verify: " + errs);
        }
        if (p.prototypes != null) for (var q : p.prototypes) { int[] c = compileAll(q, what); counts[0] += c[0]; counts[1] += c[1]; }
        return counts;
    }

    /** Task 2: every prototype of the corpus compiles (or is declined for size) and the class verifies. */
    private static void everyFunctionCompiles() throws Exception {
        int ok = 0, declined = 0;
        for (String src : LuaCorpus.CORPUS) {
            int[] c = compileAll(compile(src), src.length() > 40 ? src.substring(0, 40) : src);
            ok += c[0]; declined += c[1];
        }
        check(ok > 0, "something compiled");
        System.out.println("luaJit: " + ok + " corpus prototypes compile and verify, " + declined + " declined");
    }

    /** Every prototype of every vanilla Lua file compiles and verifies, or is declined for size; the ledger numbers are printed (C-172 Task 3). */
    private static void vanillaCompiles() throws Exception {
        String g = System.getProperty("pz.game");
        java.io.File lua = g == null ? null : new java.io.File(g, "media/lua");
        if (lua == null || !lua.isDirectory()) { System.out.println("luaJit: game Lua not found, vanilla corpus skipped"); return; }
        java.util.List<java.nio.file.Path> files;
        try (var walk = java.nio.file.Files.walk(lua.toPath())) { files = walk.filter(f -> f.toString().endsWith(".lua")).toList(); }
        int[] n = new int[3];   // files compiled, prototypes compiled, prototypes declined
        long[] bytes = {0};
        java.util.List<int[]> big = new java.util.ArrayList<>();   // instruction counts of the declined
        for (var f : files) {
            se.krka.kahlua.vm.Prototype pr;
            try { pr = compile(java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1)); } catch (Throwable t) { continue; }
            n[0]++;
            vanillaWalk(pr, f.getFileName().toString(), n, bytes, big);
        }
        check(n[0] > 1000, "most of the vanilla files compile, got " + n[0]);
        big.sort((a, b) -> b[0] - a[0]);
        StringBuilder top = new StringBuilder();
        for (int i = 0; i < Math.min(5, big.size()); i++) top.append(i == 0 ? "" : ", ").append(big.get(i)[0]);
        System.out.println("luaJit vanilla: " + n[0] + " files, " + n[1] + " prototypes compiled (" + bytes[0] + " class bytes), " + n[2] + " over MAX_CODE; five largest declined, in instructions: " + top);
    }

    private static void vanillaWalk(se.krka.kahlua.vm.Prototype p, String what, int[] n, long[] bytes, java.util.List<int[]> big) {
        byte[] b = LuaJitCompiler.compile(p, LuaJitCompiler.className(LuaJitCompiler.key(p)));
        if (b == null) { n[2]++; big.add(new int[]{p.code.length}); }
        else {
            n[1]++; bytes[0] += b.length;
            var errs = ClassFile.of().verify(b);
            check(errs.isEmpty(), what + " does not verify: " + errs);
        }
        if (p.prototypes != null) for (var q : p.prototypes) vanillaWalk(q, what, n, bytes, big);
    }

    private static Class<?> probe() throws Exception { return new Woven().loadClass("pzbutter.LuaJitProbe"); }

    private static void notEnteredUnderDebugOrTracer() throws Exception {
        String src = "local function f(x) return x + 1 end local r = 0 for i = 1, 20 do r = f(r) end return r";
        for (String mode : new String[]{"debug", "tracing"}) {
            Class<?> p = probe();   // a fresh loader: its class map starts empty
            String stock = (String) p.getMethod("run", String.class, boolean.class).invoke(null, src, false);
            String got = (String) p.getMethod("observed", String.class, String.class).invoke(null, src, mode);
            check(stock.equals(got), mode + ": " + got + " vs stock " + stock);
            check((int) p.getMethod("compiled").invoke(null) == 0, mode + ": nothing compiled");
        }
        System.out.println("luaJit: debugger and tracer keep it out");
    }

    private static void twoThreadsOnePrototype() throws Exception {
        Class<?> p = probe();
        String a = (String) p.getMethod("twoThreads", boolean.class).invoke(null, false);
        String b = (String) p.getMethod("twoThreads", boolean.class).invoke(null, true);
        check(a.equals(b), "two threads, one prototype: results equal stock");
        System.out.println("luaJit: two threads on one prototype equal stock");
    }

    private static void backgroundInstalls() throws Exception {
        String r = (String) probe().getMethod("background").invoke(null);
        check(r.equals("installed"), "background compile: " + r);
        System.out.println("luaJit: background compile installs");
    }

    private static void internalErrorTrips() throws Exception {
        String r = (String) probe().getMethod("internalErrors").invoke(null);
        check(r.startsWith("5 raised, guard off, sixth"), "internal errors: " + r);
        System.out.println("luaJit: five internal errors trip the guard (" + r + ")");
    }

    /** The runtime self-check runs its three chunks interpreted and compiled and finds no difference. */
    private static void selfCheckAgrees() throws Exception {
        Woven w = new Woven();
        Class<?> probe = w.loadClass("pzbutter.LuaJitProbe");
        String res = (String) probe.getMethod("selfCheck").invoke(null);
        check(res.equals("ok"), "self-check: " + res);
        System.out.println("luaJit: self-check ok");
    }

    /** Everything outside the JDK loads again here; the interpreter's bytes are rewritten the way the game gets them, with the JIT hooks when asked. */
    private static final class Woven extends ClassLoader {
        Woven() { super(ClassLoader.getPlatformClassLoader()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (java.io.InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (name.equals("se.krka.kahlua.vm.KahluaThread")) {
                    ClassLoader l = ClassLoader.getSystemClassLoader();
                    b = LuaErrorThrottle.rewriteThread(LuaLoadGate.rewriteThread(b, l), l);
                    b = LuaJitRewrite.thread(b, l);
                }
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    private static final String[] STATEMENTS = {
        "r = r + x * y - z", "r = r + x / y + z % 2", "r = r + 2 ^ x", "r = -r + 1", "if x < y then r = r + 1 end", "if x <= z and y ~= z then r = r + 2 end",
        "if x == 1 then r = r + 3 end", "if not (x > y) then r = r + 4 end", "local s = 'a' .. x if s < 'b' then r = r + 5 end", "for i = 1, 5 do r = r + i end",
        "for i = 10, 1, -3 do r = r + i end", "for i = 1, 3 do for j = i, 3 do r = r + j end end", "G = (G or 0) + 1 r = r + G", "local a, b = x, y x, y = b, a",
        "local n = nil if n == nil then r = r + 6 end", "local b = x > 0 r = r + (b and 1 or 2)", "r = r + (x and y or z)", "local t = {} t.a = x r = r + t.a",
        "local u = 1 local function f() u = u + 1 return u end r = r + f() + f() + u", "r = r + (pcall(function() return nil + 1 end) and 1 or 2)",
        "local k = 0 while k < 4 do k = k + 1 if k == 2 then r = r + 10 end end", "local k = 0 repeat k = k + 2 until k > 5 r = r + k",
        "local mt = {__add = function(a, b) return 7 end, __lt = function(a, b) return true end} local o = setmetatable({}, mt) r = r + (o + 1) if o < o then r = r + 1 end",
        // a call whose arguments are all results of another call (CALL with B = 0 after CALL with C = 0)
        "local function g(v) return v end r = r + select('#', g(x))", "local function g(v) return v end local function h(...) return select('#', ...) end r = r + h(g(x))",
        "local function g(v) return ((v - 1) / 2) * 100 end local function h(a) r = r + select('#', g(a)) end h(x) h(y)",
        "local function g(v) return v, v end local function h(a) r = r + select('#', 1, g(a)) end h(x)",
        "local t = {} function t:set(...) r = r + select('#', ...) end local function g(v) return v end local function h(a) t:set(g(a)) end h(x) h(y)",
        "r = r + (\"10\" + 1)", "local ok, e = pcall(function() local q = {} return q < 1 end) if not ok then r = r + 1 end",
        "local ok, e = pcall(function() return {} + 1 end) if not ok then r = r + 1 end", "r = r + #\"abc\"", "local v = x == y if v then r = r + 1 end",
    };

    private static String program(java.util.Random rnd) {
        StringBuilder sb = new StringBuilder("local x, y, z, r = 1, 2, 3, 0\n");
        int n = 8 + rnd.nextInt(20);
        for (int i = 0; i < n; i++) sb.append(STATEMENTS[rnd.nextInt(STATEMENTS.length)]).append('\n');
        return sb.append("return r, x, y, z").toString();
    }

    private static void differential() throws Exception {
        Woven w = new Woven();
        java.lang.reflect.Method run = w.loadClass("pzbutter.LuaJitProbe").getMethod("run", String.class, boolean.class);
        java.lang.reflect.Method compiled = w.loadClass("pzbutter.LuaJitProbe").getMethod("compiled");
        int programs = 0;
        java.util.List<String> all = new java.util.ArrayList<>(java.util.Arrays.asList(LuaCorpus.CORPUS));
        // A compiled caller enters a compiled callee inline; the callee leaves to the interpreter at a call that takes all results
        // of the call before it (B = 0 after C = 0). The argument count comes from the stack top.
        String g = "local function g(v) return ((v - 1) / 2) * 100 end local function count(...) return select('#', ...) end ";
        all.add(g + "local function h(a) local n = count(g(a)) return n end local function top(a) local n = h(a) return n end local r = 0 for i = 1, 20 do r = r + top(i) end return r");
        all.add(g + "local function h(a) local n = select('#', g(a)) return n end local function top(a) local n = h(a) return n end local r = 0 for i = 1, 20 do r = r + top(i) end return r");
        all.add(g + "local function h(a) local n = count(1, 2, g(a)) return n end local function top(a) local n = h(a) return n end local r = 0 for i = 1, 20 do r = r + top(i) end return r");
        all.add(g + "local t = { n = 0 } function t:set(...) self.n = self.n + select('#', ...) end local function h(a) t:set(g(a)) end local function top(a) h(a) end for i = 1, 20 do top(i) end return t.n");
        // entered afresh each round from the interpreter, so the compiled chain is used once every level is compiled
        for (String call : new String[]{"count(g(a))", "select('#', g(a))", "count(1, 2, g(a))"}) {
            all.add(g + "local function h(a) local n = " + call + " return n end local function top(a) local n = h(a) return n end local function drive(a) local n = top(a) return n end "
                    + "local r = 0 local i = 0 while i < 20 do i = i + 1 local n = drive(i) r = r + n end return r");
        }
        all.add(g + "local t = { n = 0 } function t:set(...) self.n = self.n + select('#', ...) end local function h(a) t:set(g(a)) end local function top(a) h(a) end local function drive(a) top(a) end "
                + "local i = 0 while i < 20 do i = i + 1 drive(i) end return t.n");
        // the shape that failed in the game (PZB_Revival_Health.applyEffective): an upvalue function's result passed straight to a method in a loop
        all.add("""
            local cfg = { low = 10 } local seen = 0
            local body = {} function body:get() return 50 end function body:set(...) seen = seen * 10 + select('#', ...) end
            local player = {} function player:isLocal() return true end function player:body() return body end function player:remote() return body end function player:isDead() return false end
            local list = {} function list:size() return 2 end function list:get(i) return player end
            local listCache local function players() if not listCache then listCache = list end return listCache end
            local actual = {}
            local function effective(v) local low = cfg.low return ((v - low) / (100 - low)) * 100 end
            local H = {}
            H.apply = function(value)
                if value then actual = {} end
                local l = players() if not l then return end
                for i = 0, l:size() - 1 do
                    local p = l:get(i)
                    if p then
                        local b = p:isLocal() and p:body() or p:remote()
                        if value then
                            actual[i] = b:get()
                            if not p:isDead() then b:set(effective(actual[i])) end
                        else
                            b:set(actual[i])
                        end
                    end
                end
            end
            local function draw(v) H.apply(v) end
            local function drive(v) draw(v) end
            local k = 0 while k < 12 do k = k + 1 seen = 0 drive(true) drive(false) end
            return seen""");
        java.util.Random rnd = new java.util.Random(20261207L);
        for (int i = 0; i < 2000; i++) all.add(program(rnd));
        for (String src : all) {
            String a = (String) run.invoke(null, src, false), b = (String) run.invoke(null, src, true);
            check(a.equals(b), "luaJit differs\n" + src + "\n  stock " + a + "\n  jit   " + b);
            programs++;
        }
        check((int) compiled.invoke(null) > 0, "the JIT compiled something during the differential run");
        System.out.println("luaJit: " + programs + " programs equal, " + compiled.invoke(null) + " classes compiled");
    }

    /** The menu errors of 2026-12-26: an interpreted function (dirty) leaves its call record marked, then compiled code enters h inline on the same record. */
    private static void reusedCallRecord() throws Exception {
        java.lang.reflect.Method run = new Woven().loadClass("pzbutter.LuaJitProbe").getMethod("run", String.class, boolean.class, int.class);
        String src = """
            local function g(v) return v end
            local function h(a) local n = select('#', g(a)) return n end
            local function top(a) local n = h(a) return n end
            local function dirty(a) local s = tostring(a) return s end
            local function deep(a) local s = dirty(a) return s end
            local i = 0 while i < 20 do i = i + 1 local n = top(i) end
            deep(1)
            return top(1)""";
        String stock = (String) run.invoke(null, src, false, 5), jit = (String) run.invoke(null, src, true, 5);   // 5: dirty and deep stay interpreted
        check(stock.contains("1.0") && stock.equals(jit), "a counted call after a reused record: stock " + stock + ", jit " + jit);
    }

    /** Methods of a Java object called from compiled code: the same answers, argument counts and errors as in the interpreter. */
    private static void javaMethods() throws Exception {
        java.lang.reflect.Method run = new Woven().loadClass("pzbutter.LuaJitProbe").getMethod("run", String.class, boolean.class, int.class);
        String loop = " local i = 0 while i < 20 do i = i + 1 top(i) end ";
        String[] programs = {
            // a result passed straight on, on a call record an interpreted function used before (expected 1 argument, got 2)
            "local function g(v) return v end local function h(a) body:set(g(a)) return body:get() end local function top(a) local n = h(a) return n end local function dirty(a) local s = tostring(a) return s end"
                + " local function deep(a) local s = dirty(a) return s end" + loop + "deep(1) return top(1), body:get()",
            "local function h(a) body:set(body:get() + a) if body:isDead() then return 1 end return body:name('n') end local function top(a) local n = h(a) return n end" + loop + "return top(3), body:get()",
            "local function h(a) return select('#', body:get()), select('#', body:set(a)), (body:name('x')) end local function top(a) local a1, b1, c1 = h(a) return a1, b1, c1 end" + loop + "return top(4)",
            "local function h(a) local ok, e = pcall(function() body:fail(a) end) return ok end local function top(a) local n = h(a) return n end" + loop + "body:set(7) return top(1), body:get()",
            "local function h(a) local ok = pcall(function() body:set() end) return ok end local function top(a) local n = h(a) return n end" + loop + "return top(1), body:get()",
            "local t = {} local function h(a) t[a] = body:get() body:set(t[a] + 1) for k = 1, 3 do body:set(body:get() + k) end return t[a] end local function top(a) local n = h(a) return n end" + loop + "return top(5), body:get()",
        };
        for (String src : programs)
            for (int threshold : new int[] {1, 5}) {
                String stock = (String) run.invoke(null, src, false, threshold), jit = (String) run.invoke(null, src, true, threshold);
                check(stock.startsWith("[true") && stock.equals(jit), "Java methods, threshold " + threshold + "\n" + src + "\n  stock " + stock + "\n  jit   " + jit);
            }
    }

    /** A function called 999 times is not compiled; the 1000th call compiles it; the result is stock's. */
    private static void thresholdCounts() throws Exception {
        String src = "local function f(x) return x + 1 end local r = 0 for i = 1, %d do r = f(r) end return r";
        for (int n : new int[]{999, 1000}) {
            Woven w = new Woven();   // a fresh loader: the class cache starts empty
            Class<?> probe = w.loadClass("pzbutter.LuaJitProbe");
            String res = (String) probe.getMethod("run", String.class, boolean.class, int.class).invoke(null, src.formatted(n), true, 1000);
            int compiled = (int) probe.getMethod("compiled").invoke(null);
            check(res.equals("[" + n + ".0]") || res.contains(n + ""), "result " + res);
            check(compiled == (n == 1000 ? 1 : 0), n + " calls: " + compiled + " compiled");
        }
        System.out.println("luaJit: threshold 1000 counts calls");
    }

    // ---- Task 6 and 7: the compiled-Lua cache and the woven jar ----

    private static se.krka.kahlua.vm.Prototype fn(int k) throws java.io.IOException {
        return compile("local function f(a) return a + " + k + " end return f").prototypes[0];
    }

    private static java.nio.file.Path temp(String name) throws java.io.IOException { return java.nio.file.Files.createTempDirectory(name); }

    /** The same source compiled twice gives the same key; a one-character change in a constant gives another. */
    private static void keyStable() throws Exception {
        check(LuaJitCompiler.key(fn(7)).equals(LuaJitCompiler.key(fn(7))), "same source, same key");
        check(!LuaJitCompiler.key(fn(7)).equals(LuaJitCompiler.key(fn(8))), "a changed constant, another key");
    }

    /** Plan lua-bake-cache task 1: two functions that differ only in line numbers share a key, and then the compiler must give the same class bytes. */
    private static void keyIgnoresLineInfo() throws Exception {
        var a = compile("local function f(a) return a + 1 end return f").prototypes[0];
        var b = compile("\n\n\nlocal function f(a)\n\n return a + 1\n end return f").prototypes[0];
        check(LuaJitCompiler.key(a).equals(LuaJitCompiler.key(b)), "line numbers are not in the key");
        check(java.util.Arrays.equals(LuaJitCompiler.compile(a, "pzbutter/LuaJitLx"), LuaJitCompiler.compile(b, "pzbutter/LuaJitLx")),
            "equal keys give equal class bytes, so the class never reads line info");
    }

    /** Plan lua-bake-cache task 5: a listed class installs at the cached threshold; an unlisted one waits for 1,000 entries. */
    private static void cachedThresholdLoadsEarly() throws Exception {
        for (boolean listed : new boolean[] {true, false}) {
            Woven w = new Woven();
            Class<?> probe = w.loadClass("pzbutter.LuaJitProbe");
            int n = (int) probe.getMethod("cachedEarly", boolean.class, int.class).invoke(null, listed, 5);
            check(listed ? n >= 1 : n == 0, "listed=" + listed + ": " + n + " compiled");
        }
        System.out.println("luaJit: cached threshold installs a listed class early");
    }

    private static String addClass(int k) throws Exception {
        var p = fn(k);
        String name = LuaJitCompiler.className(LuaJitCompiler.key(p));
        LuaJitCache.compiled(name, LuaJitCompiler.compile(p, name));
        return name;
    }

    private static java.util.Set<String> jarClasses(java.nio.file.Path jar) throws Exception {
        java.util.Set<String> out = new java.util.TreeSet<>();
        try (var jf = new java.util.jar.JarFile(jar.toFile())) {
            for (var e = jf.entries(); e.hasMoreElements();) { String n = e.nextElement().getName(); if (n.endsWith(".class")) out.add(n.substring(0, n.length() - 6)); }
        }
        return out;
    }

    /** Plan lua-bake-cache task 3: a second session with other functions adds to the jar of the first. */
    private static void saveMergesSessions() throws Exception {
        java.nio.file.Path dir = temp("luajit-merge");
        LuaJitCache.reset(); LuaJitCache.keep = true; LuaJitCache.minToSave = 1;
        String a = addClass(2001), b = addClass(2002);
        check(LuaJitCache.save(dir, "g"), "first save");
        LuaJitCache.reset(); LuaJitCache.keep = true; LuaJitCache.minNew = 1;
        String b2 = addClass(2002), c = addClass(2003);
        check(LuaJitCache.save(dir, "g"), "second save adds one new class");
        check(jarClasses(LuaJitCache.jarOf(dir)).equals(new java.util.TreeSet<>(java.util.List.of(a, b2, c))), "the jar holds the union");
        check(java.nio.file.Files.readAllLines(dir.resolve("luajit.list")).contains("class\t" + a), "the list names the first session's class");
    }

    private static void saveBelowMinNewKeepsJar() throws Exception {
        java.nio.file.Path dir = temp("luajit-minnew");
        LuaJitCache.reset(); LuaJitCache.keep = true; LuaJitCache.minToSave = 1;
        addClass(2011);
        check(LuaJitCache.save(dir, "g"), "first save");
        byte[] before = java.nio.file.Files.readAllBytes(LuaJitCache.jarOf(dir));
        LuaJitCache.reset(); LuaJitCache.keep = true;   // minNew 20
        addClass(2012);
        check(!LuaJitCache.save(dir, "g"), "one new class is below minNew");
        check(java.util.Arrays.equals(before, java.nio.file.Files.readAllBytes(LuaJitCache.jarOf(dir))), "the jar is unchanged");
    }

    private static void interruptedSaveKeepsOldCache() throws Exception {
        java.nio.file.Path dir = temp("luajit-cut");
        LuaJitCache.reset(); LuaJitCache.keep = true; LuaJitCache.minToSave = 1;
        String a = addClass(2021);
        check(LuaJitCache.save(dir, "g"), "first save");
        LuaJitCache.reset(); LuaJitCache.keep = true; LuaJitCache.minNew = 1;
        addClass(2022);
        java.nio.file.Files.createDirectory(dir.resolve((LuaJitCache.jarOf(dir).getFileName().toString().equals("luajit.jar") ? "luajit-2.jar" : "luajit.jar") + ".part"));   // the new jar cannot be written
        check(!LuaJitCache.save(dir, "g"), "the cut-short save reports false");
        check(LuaJitCache.usable(dir) && jarClasses(LuaJitCache.jarOf(dir)).equals(java.util.Set.of(a)), "the old pair still stands");
    }

    private static void declinedKeysSurvive() throws Exception {
        java.nio.file.Path dir = temp("luajit-declined");
        LuaJitCache.reset(); LuaJitCache.keep = true; LuaJitCache.minToSave = 1;
        addClass(2031);
        LuaJitCache.declined("k1");
        check(LuaJitCache.save(dir, "g"), "saved");
        LuaJitCache.reset();
        check(!LuaJitCache.wasDeclined("k1"), "reset forgets it");
        LuaJitCache.open(dir, "g");
        check(LuaJitCache.wasDeclined("k1"), "the list brings it back");
    }

    /** 60 compiled functions are written to luajit.jar, read back through a loader that has it, and every key is found with its KEY field equal. */
    private static void cacheRoundTrip() throws Exception {
        java.nio.file.Path dir = temp("luajit-cache");
        LuaJitCache.reset();
        LuaJitCache.keep = true;
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) {
            var p = fn(1000 + i);
            String key = LuaJitCompiler.key(p), name = LuaJitCompiler.className(key);
            byte[] b = LuaJitCompiler.compile(p, name);
            check(b != null, "compiles");
            LuaJitCache.compiled(name, b);
            keys.add(key);
        }
        check(LuaJitCache.save(dir, "abc"), "saved with 60 classes");
        check(java.nio.file.Files.isRegularFile(LuaJitCache.jarOf(dir)) && java.nio.file.Files.isRegularFile(dir.resolve("luajit.list")), "both files exist");
        check(java.nio.file.Files.readAllLines(dir.resolve("luajit.list")).get(0).equals("gen\tabc"), "line 1 names the generation");
        check(!LuaJitCache.save(dir, "abc"), "written once: the jar is frozen");
        LuaJitCache.reset();
        try (var cl = new java.net.URLClassLoader(new java.net.URL[] {LuaJitCache.jarOf(dir).toUri().toURL()}, LuaJitTest.class.getClassLoader())) {
            LuaJitCache.loader = cl;
            LuaJitCache.open(dir, "abc");
            for (String k : keys) check(LuaJitCache.lookup(k) != null, "cache hit for " + k);
            check(LuaJitCache.hits.get() == 60, "60 hits: " + LuaJitCache.hits.get());
            check(LuaJitCache.lookup(LuaJitCompiler.key(fn(5))) == null, "a function that was not cached misses");
        } finally { LuaJitCache.reset(); }
        // fewer than the minimum is not written
        LuaJitCache.keep = true;
        LuaJitCache.compiled("pzbutter/LuaJitLx", new byte[] {1});
        java.nio.file.Path small = temp("luajit-small");
        check(!LuaJitCache.save(small, "abc") && !java.nio.file.Files.exists(LuaJitCache.jarOf(small)), "under 50 classes: nothing written");
        LuaJitCache.reset();
    }

    /** C-261: with no woven jar served the cache still records into its own folder, keyed by a generation. */
    private static void cacheWithoutWovenJar() throws Exception {
        LuaJitCache.reset();
        WovenJar.reset();   // mode OFF: nothing served
        java.nio.file.Path dir = temp("luajit-nowoven");
        LuaJitCache.dir = dir;
        check(LuaJitCache.generation().length() == 64, "a generation without woven.txt");
        LuaJitCache.ensure();
        check(LuaJitCache.keep, "no woven jar: compiled classes are kept for the save at exit");
        LuaJitCache.reset();
    }

    /** A cache of another generation is deleted when it is opened, and then misses. */
    private static void cacheFollowsWovenGeneration() throws Exception {
        java.nio.file.Path dir = temp("luajit-gen");
        LuaJitCache.reset();
        LuaJitCache.keep = true;
        LuaJitCache.minToSave = 1;
        var p = fn(77);
        String key = LuaJitCompiler.key(p), name = LuaJitCompiler.className(key);
        LuaJitCache.compiled(name, LuaJitCompiler.compile(p, name));
        check(LuaJitCache.save(dir, "gen1"), "saved");
        LuaJitCache.reset();
        LuaJitCache.open(dir, "gen2");
        check(!java.nio.file.Files.exists(LuaJitCache.jarOf(dir)) && !java.nio.file.Files.exists(dir.resolve("luajit.list")), "files of another generation are deleted");
        check(LuaJitCache.lookup(key) == null, "and lookup misses");
        LuaJitCache.reset();
    }

    /** The launcher puts luajit.jar on the class path only when both of its files exist. */
    private static void launcherPath() throws Exception {
        java.nio.file.Path dir = temp("luajit-launch");
        check(JvmFlags.luaJitJarFor(dir) == null, "nothing there");
        java.nio.file.Files.writeString(dir.resolve("luajit.jar"), "x");
        check(JvmFlags.luaJitJarFor(dir) == null, "no list: left out");
        java.nio.file.Files.writeString(dir.resolve("luajit.list"), "woven\tx\n");
        check(dir.resolve("luajit.jar").equals(JvmFlags.luaJitJarFor(dir)), "both files: on the class path");
    }

    /** The runtime classes (and nested ones) go into the woven jar; the compiler and the rewrite do not. */
    private static void runtimeInWovenJar() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of(LuaJit.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.nio.file.Path tmp = temp("luajit-woven"), own = tmp.resolve("own.jar");
        try (var out = new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(own));
             var files = java.nio.file.Files.list(root.resolve("pzbutter"))) {
            for (java.nio.file.Path f : (Iterable<java.nio.file.Path>) files::iterator)
                if (f.getFileName().toString().startsWith("LuaJit") && f.toString().endsWith(".class")) {
                    out.putNextEntry(new java.util.jar.JarEntry("pzbutter/" + f.getFileName()));
                    out.write(java.nio.file.Files.readAllBytes(f));
                    out.closeEntry();
                }
        }
        var classes = WovenJar.jitRuntime(own);
        for (String n : new String[] {"pzbutter/LuaJit", "pzbutter/LuaJitCompiled", "pzbutter/LuaJitOps", "pzbutter/LuaJitCache", "pzbutter/LuaJit$F"})
            check(classes.containsKey(n), "in the woven jar: " + n + " " + classes.keySet());
        check(!classes.containsKey("pzbutter/LuaJitCompiler") && !classes.containsKey("pzbutter/LuaJitRewrite"), "the compiler and the rewrite stay out");
        java.nio.file.Path jar = tmp.resolve("woven.jar"), list = tmp.resolve("woven.txt"), input = tmp.resolve("input.txt");
        java.nio.file.Files.writeString(input, "x");
        WovenManifest.write(jar, list, classes, java.util.List.of(), java.util.List.of(input), null, input, null);
        check(WovenManifest.read(list).classes().containsAll(classes.keySet()), "the list names them");
    }
}
