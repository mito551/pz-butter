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
        differential();
        thresholdCounts();
        System.out.println("ok luaJit");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static void rewritesApply() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] proto = FastTest.bytes(LuaJitRewrite.PROTO + ".class");
        byte[] p = LuaJitRewrite.prototype(proto, l);
        check(p != null && FastTransform.verifyError(p, l) == null, "Prototype verifies with the fields");
        ClassModel pm = ClassFile.of().parse(p);
        check(pm.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$jit") && f.fieldType().equalsString("Ljava/lang/Object;")), "pzb$jit");
        check(pm.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$calls") && f.fieldType().equalsString("I")), "pzb$calls");
        check(LuaJitRewrite.prototype(p, l) == null, "a second pass over its own output changes nothing");

        byte[] stock = FastTest.bytes(LuaJitRewrite.THREAD + ".class");
        byte[] chain = LuaSuperOps.rewrite(LuaErrorThrottle.rewriteThread(LuaLoadGate.rewriteThread(stock, l), l), l);
        byte[] vm = LuaJitRewrite.thread(chain, l);
        check(vm != null, "thread rewrite: " + LuaJitRewrite.note);
        check(FastTransform.verifyError(vm, l) == null, "the interpreter verifies with the bridges and hooks: " + FastTransform.verifyError(vm, l));
        ClassModel vmm = ClassFile.of().parse(vm);
        for (String[] b : LuaJitRewrite.BRIDGED)
            check(vmm.methods().stream().anyMatch(x -> x.methodName().equalsString("pzb$" + b[0])), "bridge " + b[0]);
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

    private static se.krka.kahlua.vm.Prototype compile(String src) throws java.io.IOException {
        java.io.Reader r = new java.io.StringReader(src);
        return org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, "t", "t");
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
        for (String src : LuaSuperOpsTest.CORPUS) {
            int[] c = compileAll(compile(src), src.length() > 40 ? src.substring(0, 40) : src);
            ok += c[0]; declined += c[1];
        }
        check(ok > 0, "something compiled");
        System.out.println("luaJit: " + ok + " corpus prototypes compile and verify, " + declined + " declined");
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
                } else if (name.equals(LuaJitRewrite.PROTO.replace('/', '.'))) b = LuaJitRewrite.prototype(b, ClassLoader.getSystemClassLoader());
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
        java.util.List<String> all = new java.util.ArrayList<>(java.util.Arrays.asList(LuaSuperOpsTest.CORPUS));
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
}
