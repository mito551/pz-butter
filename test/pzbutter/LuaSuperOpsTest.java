package pzbutter;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Random;
import se.krka.kahlua.vm.Prototype;

/** luaSuperOps: the fuser, the interpreter rewrite and real Lua run fused and plain, which must agree to the character. */
final class LuaSuperOpsTest {
    static void run() throws Exception {
        fuser();
        rewrites();
        wiring();
        differential();
        System.out.println("ok luaSuperOps");
    }

    private static Prototype compile(String src) throws java.io.IOException {
        java.io.Reader r = new java.io.StringReader(src);
        return org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, "t", "t");
    }

    private static int fusedHeads(int[] code) {
        int n = 0;
        for (int w : code) if ((w & 63) >= LuaSuperOps.BASE) n++;
        return n;
    }

    // ---- Task 1.2: the fuser ----

    private static void fuser() throws Exception {
        LuaSuperOps.reset();
        Prototype p = compile("local t = {a=1} if t.a then return 1 end");
        int[] before = p.code.clone();
        LuaSuperOps.fuse(p, LuaSuperOps.ALL);
        int at = -1;
        for (int i = 0; i < p.code.length; i++) if ((p.code[i] & 63) == 38) at = i;
        check(at >= 0 && (p.code[at + 1] & 63) == 26 && p.code[at + 1] == before[at + 1], "GETTABLE_TEST: the GETTABLE word becomes 38, the TEST word is unchanged");

        // every row appears in the check chunk and is fused to its number
        LuaSuperOps.reset();
        Prototype all = compile(selfCheckChunk());
        LuaSuperOps.fuse(all, LuaSuperOps.ALL);
        for (int k = 0; k < LuaSuperOps.N; k++) check(LuaSuperOps.fusedPairs[k] > 0, "row " + LuaSuperOps.NAMES[k] + " is fused in the check chunk");

        // the upvalue words after CLOSURE are data
        LuaSuperOps.reset();
        Prototype up = compile("local a, b = 1, 2 local function f() return a, b end return f");
        int[] upBefore = up.code.clone();
        LuaSuperOps.fuse(up, LuaSuperOps.ALL);
        for (int i = 0; i < upBefore.length; i++) {
            if ((upBefore[i] & 63) != 36) continue;
            int n = up.prototypes[upBefore[i] >>> 14].numUpvalues;
            check(n == 2, "two upvalues");
            for (int j = 1; j <= n; j++) check(up.code[i + j] == upBefore[i + j], "upvalue word " + j + " untouched");
            check((up.code[i] & 63) == 36, "CLOSURE itself untouched");
        }

        // SETLIST with C == 0 is followed by a raw word
        LuaSuperOps.reset();
        StringBuilder big = new StringBuilder("local t = {");
        for (int i = 0; i < 26_000; i++) big.append(i % 7).append(',');
        big.append("} return t");
        Prototype list = compile(big.toString());
        int[] listBefore = list.code.clone();
        LuaSuperOps.fuse(list, LuaSuperOps.ALL);
        boolean sawRaw = false;
        for (int i = 0; i < listBefore.length; i++)
            if ((listBefore[i] & 63) == 34 && ((listBefore[i] >>> 14) & 511) == 0) { sawRaw = true; check(list.code[i + 1] == listBefore[i + 1], "the raw word after SETLIST untouched"); }
        check(sawRaw, "the big constructor has a SETLIST with C == 0");
        for (int i = 0; i < listBefore.length; i++) check(LuaSuperOps.orig(list.code[i]) == listBefore[i], "round trip of the big constructor");

        // idempotent
        LuaSuperOps.reset();
        Prototype twice = compile(selfCheckChunk());
        LuaSuperOps.fuse(twice, LuaSuperOps.ALL);
        int[] once = twice.code.clone();
        LuaSuperOps.fuse(twice, LuaSuperOps.ALL);
        check(Arrays.equals(once, twice.code), "fusing twice gives the same words");

        // the pair mask
        check(LuaSuperOps.mask("GETTABLE_TEST") == 1 && LuaSuperOps.mask("all") == LuaSuperOps.ALL && LuaSuperOps.mask("") == LuaSuperOps.ALL, "pair names");
        check(LuaSuperOps.mask("GETTABLE_TEST, nonsense ,TEST_JMP") == 3, "an unknown name is ignored");
        LuaSuperOps.reset();
        Prototype one = compile(selfCheckChunk());
        LuaSuperOps.fuse(one, LuaSuperOps.mask("GETTABLE_TEST"));
        for (int w : one.code) { int op = w & 63; check(op < LuaSuperOps.BASE || op == 38, "only GETTABLE_TEST is fused, saw " + op); }

        // the vanilla files: every word round-trips
        String g = System.getProperty("pz.game");
        java.io.File lua = g == null ? null : new java.io.File(g, "media/lua");
        if (lua == null || !lua.isDirectory()) { System.out.println("luaSuperOps: game Lua not found, corpus round trip skipped"); }
        else {
            LuaSuperOps.reset();
            long[] words = new long[3];
            java.util.List<java.nio.file.Path> files;
            try (var walk = java.nio.file.Files.walk(lua.toPath())) { files = walk.filter(f -> f.toString().endsWith(".lua")).toList(); }
            for (var f : files) {
                Prototype pr;
                try { pr = compile(java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1)); }
                catch (Throwable t) { words[2]++; continue; }
                int[][] snap = snapshot(pr);
                LuaSuperOps.fuse(pr, LuaSuperOps.ALL);
                words[0] += roundTrip(pr, snap, new int[1]);
                words[1]++;
            }
            check(words[1] > 1000, "most of the vanilla files compile, got " + words[1]);
            long total = 0;
            for (long v : LuaSuperOps.fusedPairs) total += v;
            System.out.println("luaSuperOps corpus: " + words[1] + " files (" + words[2] + " did not compile), " + words[0] + " words, " + total + " pairs fused, "
                + LuaSuperOps.dataSkipped + " data words skipped, " + LuaSuperOps.unfused + " prototypes unfused");
            check(LuaSuperOps.unfused == 0, "no prototype failed the round trip");
        }
        LuaSuperOps.reset();
    }

    private static int[][] snapshot(Prototype p) {
        java.util.ArrayList<int[]> all = new java.util.ArrayList<>();
        collect(p, all);
        return all.toArray(new int[0][]);
    }

    private static void collect(Prototype p, java.util.List<int[]> out) {
        out.add(p.code.clone());
        if (p.prototypes != null) for (Prototype q : p.prototypes) collect(q, out);
    }

    private static long roundTrip(Prototype p, int[][] snap, int[] at) {
        int[] c = p.code, want = snap[at[0]++];
        long n = c.length;
        check(c.length == want.length, "same length");
        for (int i = 0; i < c.length; i++) check(LuaSuperOps.orig(c[i]) == want[i], "word " + i + " round-trips");
        if (p.prototypes != null) for (Prototype q : p.prototypes) n += roundTrip(q, snap, at);
        return n;
    }

    // ---- Task 1.3: the interpreter rewrite ----

    private static byte[] chain(byte[] stock, ClassLoader l) {
        byte[] b = LuaLoadGate.rewriteThread(stock, l);
        b = LuaErrorThrottle.rewriteThread(b, l);
        return LuaSuperOps.rewrite(b, l);
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(LuaSuperOps.THREAD + ".class");
        byte[] vm = LuaSuperOps.rewrite(stock, l);
        check(vm != null && FastTransform.verifyError(vm, l) == null, "the interpreter verifies: " + (vm == null ? "rewrite returned null: " + LuaSuperOps.rewriteNote : FastTransform.verifyError(vm, l)));
        System.out.println("luaSuperOps: " + LuaSuperOps.rewriteNote);
        byte[] full = chain(stock, l);
        check(full != null && FastTransform.verifyError(full, l) == null, "the interpreter verifies after luaLoadPrefilter and luaErrorThrottle");
        System.out.println("luaSuperOps: luaMainloop with the whole chain is " + LuaSuperOps.lastLength + " bytes (limit " + LuaSuperOps.LIMIT + "), "
            + Integer.bitCount(LuaSuperOps.emitted) + " of " + LuaSuperOps.N + " pairs");
        check(LuaSuperOps.lastLength <= LuaSuperOps.LIMIT, "luaMainloop stays under the JIT size limit");
        check(LuaSuperOps.emitted == LuaSuperOps.ALL, "all 14 pairs fit: " + LuaSuperOps.rewriteNote);
        byte[] census = LuaOpCensus.rewrite(LuaErrorThrottle.rewriteThread(LuaLoadGate.rewriteThread(stock, l), l), l);
        check(census != null && LuaSuperOps.rewrite(census, l) != null, "devLuaOpCensus runs before it and still finds the 0..37 switch");
        // the switch: 0..51, stock targets for 0..37
        var m = java.lang.classfile.ClassFile.of().parse(full);
        boolean seen = false;
        for (var mm : m.methods()) {
            if (!mm.methodName().equalsString("luaMainloop")) continue;
            for (var e : mm.code().get().elementList()) {
                if (e instanceof java.lang.classfile.instruction.TableSwitchInstruction t) {
                    seen = true;
                    check(t.lowValue() == 0 && t.highValue() == LuaSuperOps.BASE + LuaSuperOps.N - 1, "the switch is 0.." + (LuaSuperOps.BASE + LuaSuperOps.N - 1));
                }
            }
        }
        check(seen, "a tableswitch is there");
        check(LuaSuperOps.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        LuaSuperOps.guard.on = false;
        LuaSuperOps.reset();
    }

    // ---- Task 1.5: wiring ----

    private static void wiring() throws Exception {
        // the key is on but the interpreter was not rewritten: nothing is fused (a fused word would hit the stock default case and be skipped)
        LuaSuperOps.reset();
        FastTransform.applied.remove("luaSuperOps|" + LuaSuperOps.THREAD);
        boolean was = LuaSuperOps.guard.on;
        LuaSuperOps.guard.on = true;
        Prototype p = compile(selfCheckChunk());
        int[] before = p.code.clone();
        LuaPatches.onCompiled(new se.krka.kahlua.vm.LuaClosure(p, new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.HashMap<>())));
        check(Arrays.equals(before, p.code) && !LuaSuperOps.guard.on, "an interpreter that was not rewritten: nothing fused, guard off");
        // the entry says rewritten, but this JVM runs the stock interpreter: the boot self-check sees fused words skipped and switches off
        LuaSuperOps.reset();
        FastTransform.applied.add("luaSuperOps|" + LuaSuperOps.THREAD);
        LuaSuperOps.emitted = LuaSuperOps.ALL;
        LuaSuperOps.guard.on = true;
        Prototype q = compile(selfCheckChunk());
        int[] beforeQ = q.code.clone();
        LuaSuperOps.fuseTree(q);
        check(Arrays.equals(beforeQ, q.code) && !LuaSuperOps.guard.on && !LuaSuperOps.selfCheckResult.equals("ok"), "the self-check catches an interpreter without the fused cases: " + LuaSuperOps.selfCheckResult);
        // a trip puts every head back
        LuaSuperOps.reset();
        Prototype r = compile(selfCheckChunk());
        int[] beforeR = r.code.clone();
        LuaSuperOps.fuse(r, LuaSuperOps.ALL);
        check(fusedHeads(r.code) > 0, "fused");
        LuaSuperOps.unfuseAll();
        check(Arrays.equals(beforeR, r.code), "unfuseAll restores every word");
        FastTransform.applied.remove("luaSuperOps|" + LuaSuperOps.THREAD);
        LuaSuperOps.guard.on = was;
        LuaSuperOps.reset();
    }

    // ---- Task 1.4: differential execution ----

    /** Everything outside the JDK loads again here, with the interpreter's bytes rewritten the way the game gets them. */
    private static final class Woven extends ClassLoader {
        final boolean rewrite;
        Woven(boolean rewrite) { super(ClassLoader.getPlatformClassLoader()); this.rewrite = rewrite; }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (rewrite && name.equals("se.krka.kahlua.vm.KahluaThread")) b = chain(b, ClassLoader.getSystemClassLoader());
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    private static Method method(Woven w, String name, Class<?>... types) throws Exception { return w.loadClass("pzbutter.LuaSuperOpsProbe").getMethod(name, types); }

    private static final String ITER = "local function iter(s, i) if i < 3 then return i + 1 end end\n";

    private static final String[] CORPUS = {
        // every pair, both outcomes of TEST / EQ / TFORLOOP
        selfCheckChunk(),
        // __index and __eq metamethods (Lua functions: a nested call runs inside a head)
        "local mt = {__index = function(t, k) return k .. '!' end, __eq = function(a, b) return true end} local a, b = setmetatable({}, mt), setmetatable({}, mt)\n"
        + "local r = '' if a.foo == 'foo!' then r = r .. 'i' end if a == b then r = r .. 'q' end if a.bar then r = r .. 'w' end return r",
        // an error inside __index, raised from the head (GETTABLE_TEST)
        "local t = setmetatable({}, {__index = function(self, k) error('boom ' .. k) end})\nlocal ok, e = pcall(function()\n  if t.zip then return 1 end\n  return 2\nend)\nreturn ok, e",
        // nil index in the head, and in the second half
        "local ok, e = pcall(function()\n  local t = nil\n  if t.x then return 1 end\nend) return ok, e",
        "local ok, e = pcall(function()\n  local t = {a = {}}\n  return t.a.b.c\nend) return ok, e",
        "local ok, e = pcall(function()\n  local t = {}\n  local x = t.a\n  return x:foo()\nend) return ok, e",
        // a yield in the CALL of SELF_CALL and MOVE_CALL
        "local t = {f = function(self, x) return coroutine.yield(x) end}\nlocal co = coroutine.wrap(function(a) local v = t:f(a) local w = t:f(v + 1) return w end)\nlocal r1 = co(1) local r2 = co(10) local r3 = co(20) return r1, r2, r3",
        "local y = coroutine.yield local co = coroutine.wrap(function(a) local v = y(a) local w = y(v) return w end)\nreturn co(1), co(2), co(3)",
        // pairs-like loops
        ITER + "local r = 0 for i in iter, nil, 0 do r = r + i end for i in iter, nil, 9 do r = r + 100 end return r",
        // closures made in a loop (CLOSURE pseudo-words)
        "local fs = {} for i = 1, 3 do local a, b = i, i * 2 fs[i] = function() return a, b end end local r = 0 for i = 1, 3 do local x, y = fs[i]() r = r + x + y end return r",
        // loops whose back edge goes to a TEST
        "local t = {a = 1, n = 5} local r = 0 while t.n > 0 do t.n = t.n - 1 if t.a then r = r + 1 end end repeat r = r + 1 until t.a == 1 return r",
        "local t = {a = 3, b = 4} local r = 0 local y0 = t.b repeat local q0 = t.a r = r + 1 until r > 3 return r, y0",
        "local t = {a = 3} local r = 0 while t.a do r = r + 1 t.a = t.a > 1 and t.a - 1 or nil end return r",
    };

    private static void differential() throws Exception {
        Woven plain = new Woven(false), woven = new Woven(true);
        Method runStock = method(plain, "run", String.class, int.class, boolean.class, boolean.class);
        Method runWoven = method(woven, "run", String.class, int.class, boolean.class, boolean.class);
        int mask = LuaSuperOps.ALL;
        for (int i = 0; i < CORPUS.length; i++) {
            String stockRes = (String) runStock.invoke(null, CORPUS[i], 0, false, false);
            String wovenRes = (String) runWoven.invoke(null, CORPUS[i], 0, false, false);
            String fusedRes = (String) runWoven.invoke(null, CORPUS[i], mask, false, false);
            check(stockRes.equals(wovenRes), "program " + i + ": the rewrite alone changes nothing\n  stock " + stockRes + "\n  woven " + wovenRes);
            check(stockRes.equals(fusedRes), "program " + i + ": fused equals stock\n  stock " + stockRes + "\n  fused " + fusedRes);
            if (i == 0) check(!stockRes.contains("false"), "the check chunk runs clean: " + stockRes);
            if (i == 3 || i == 4 || i == 5) check(stockRes.contains("attempted"), "the program raised its error: " + stockRes);
        }
        // guards: the tracer and the debug flag send every step through the stock loop head; same results
        for (boolean tracing : new boolean[]{true, false}) {
            for (boolean debug : new boolean[]{false, true}) {
                if (!tracing && !debug) continue;
                try {
                    String a = (String) runStock.invoke(null, CORPUS[0], 0, tracing, debug);
                    String b = (String) runWoven.invoke(null, CORPUS[0], mask, tracing, debug);
                    check(a.equals(b), "tracing " + tracing + " debug " + debug + ": " + a + " vs " + b);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    if (debug && !(e.getCause() instanceof AssertionError)) System.out.println("luaSuperOps: debug arm skipped here (" + e.getCause() + ")");
                    else throw e;
                }
            }
        }
        // each pair on its own: a head with a mask of one
        for (int k = 0; k < LuaSuperOps.N; k++) {
            String a = (String) runStock.invoke(null, CORPUS[0], 0, false, false);
            String b = (String) runWoven.invoke(null, CORPUS[0], 1 << k, false, false);
            check(a.equals(b), "only " + LuaSuperOps.NAMES[k] + ": " + a + " vs " + b);
        }
        // fuzz: fixed seed, every table pair weighted in
        long seed = 20261203L;
        System.out.println("luaSuperOps fuzz seed " + seed);
        Random rnd = new Random(seed);
        int programs = 2000;
        for (int n = 0; n < programs; n++) {
            String src = program(rnd);
            String a = (String) runStock.invoke(null, src, 0, false, false);
            String b = (String) runWoven.invoke(null, src, mask, false, false);
            if (!a.equals(b)) throw new AssertionError("luaSuperOps: fuzz program " + n + " differs\n" + src + "\n  stock " + a + "\n  fused " + b);
        }
        long[] rows = (long[]) method(woven, "rows").invoke(null);
        long middle = (long) method(woven, "middle").invoke(null);
        for (int k = 0; k < LuaSuperOps.N; k++) check(rows[k] > 0, "the corpus fuses " + LuaSuperOps.NAMES[k]);
        System.out.println("luaSuperOps: " + programs + " fuzz programs equal; fused heads " + Arrays.toString(rows) + "; jumps onto the second word of a pair: " + middle);
        check(middle > 0, "some jump lands on the second word of a fused pair");
    }

    private static final String[] STATEMENTS = {
        "if t.a then r = r + 1 end", "if t.n then r = r + 2 end", "if t.b.c == 2 then r = r + 3 end", "if x == y then r = r + 4 end",
        "r = r + t.b.d.e", "r = r + t.b:m(x)", "local q = t:m(y) r = r + q", "local u, w = x, y x, y = w, u",
        "for i in iter, nil, 0 do r = r + i end", "if t.zz then r = r + 100 end", "r = r + (pcall(function() return t.q.w end) and 1 or 2)",
        "if t.a == 1 and x ~= z then r = r + 5 end", "local function loc(o) return o.b.c end r = r + loc(t)",
        "while x < 3 do x = x + 1 if t.a then r = r + 1 end end", "r = r + K.k", "if t.s == 's' then r = r + 7 end",
        "local v = t.b local v2 = v.d r = r + v2.e", "if not t.n then r = r + 9 end", "r = r + (t.n and 1 or 2)", "local g = t.m r = r + g(t, z)",
        "for i = 1, 3 do if t.a then r = r + i end end", "local y0 = t.b repeat local q0 = t.a r = r + 1 until r > 20", "if t.b.d == t.b.d then r = r + 11 end", "local f = function() return t.a end r = r + f()",
    };

    private static String program(Random rnd) {
        StringBuilder sb = new StringBuilder("K = {k = 4}\n");
        sb.append("local t = {a = 1, b = {c = 2, d = {e = 3}}, n = false, s = 's'}\nt.m = function(self, x) return x end\nt.b.m = t.m\n");
        sb.append(ITER).append("local x, y, z, r = 1, 2, 3, 0\n");
        int n = 8 + rnd.nextInt(20);
        for (int i = 0; i < n; i++) sb.append(STATEMENTS[rnd.nextInt(STATEMENTS.length)]).append('\n');
        return sb.append("return r, x, y, z").toString();
    }

    /** A chunk with every pair of the table in it, both ways of each branch. */
    private static String selfCheckChunk() {
        try {
            var f = LuaSuperOps.class.getDeclaredField("CHECKS");
            f.setAccessible(true);
            return ((String[]) f.get(null))[0];
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("luaSuperOps: " + what); }
}
