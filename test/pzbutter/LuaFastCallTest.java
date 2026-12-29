package pzbutter;

import java.lang.reflect.Method;
import java.util.HashMap;

import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.expose.LuaJavaClassExposer;
import se.krka.kahlua.integration.expose.LuaJavaInvoker;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;

/** Plan 33 G3: luaJavaFast. Real invokers of the real exposer; the same Lua source runs on a stock environment and on one whose functions go through LuaFastCall. */
public final class LuaFastCallTest {
    private LuaFastCallTest() {}

    public static final class Probe {
        public int total;
        public int bump(int d) { total += d; return total; }
        public void poke() { total++; }
        public static int add(int a, int b) { return a + b; }
        public static double half(double d) { return d / 2; }
        public static String cat(String a, Object o) { return a + "|" + o; }
        public static String none() { return null; }
        public static boolean flag(boolean b) { return !b; }
        public static int boom(int x) { throw new IllegalStateException("boom"); }
        public static String many(String... xs) { return String.valueOf(xs.length); }
    }

    static int hits;

    static final class Env {
        final KahluaTableImpl env = new KahluaTableImpl(new HashMap<>());
        final KahluaThread kt = new KahluaThread(J2SEPlatform.getInstance(), env);
        final KahluaConverterManager converters = new KahluaConverterManager();
        final LuaCaller caller;
        final LuaJavaClassExposer exposer;

        Env(boolean fast) throws Exception {
            zombie.Lua.KahluaNumberConverter.install(converters);   // the game's number rules: a Lua double into an int parameter
            zombie.Lua.LuaManager.thread = kt;                      // stock's error path reads it
            zombie.ui.UIManager.defaultthread = kt;                 // and so does the logging of a thrown Java method
            se.krka.kahlua.stdlib.BaseLib.register(env);            // pcall, tostring, ...: without them a chunk that uses one ends in "error" on both sides and shows nothing
            caller = new LuaCaller(converters);
            exposer = new LuaJavaClassExposer(converters, J2SEPlatform.getInstance(), env);
            kt.debugOwnerThread = Thread.currentThread();
            Probe p = new Probe();
            env.rawset("p", p);
            KahluaTable self = new KahluaTableImpl(new HashMap<>());   // methods with a self argument: S.bump(p, 3)
            env.rawset("S", self);
            method(self, Probe.class, find("bump"));
            method(self, Probe.class, find("poke"));
            KahluaTable t = new KahluaTableImpl(new HashMap<>());
            env.rawset("P", t);
            for (String name : new String[] { "add", "half", "cat", "none", "flag", "boom", "many" })
                exposer.exposeGlobalClassFunction(t, Probe.class, find(name), name);
            KahluaTable arrays = new KahluaTableImpl(new HashMap<>()), lists = new KahluaTableImpl(new HashMap<>());   // A.get(al, 1): ArrayList's own methods; L.get(li, 1): those of List
            env.rawset("A", arrays);
            env.rawset("L", lists);
            for (Method m : new Method[] {java.util.ArrayList.class.getMethod("get", int.class), java.util.ArrayList.class.getMethod("size"), java.util.ArrayList.class.getMethod("isEmpty")}) method(arrays, java.util.ArrayList.class, m);
            for (Method m : new Method[] {java.util.List.class.getMethod("get", int.class), java.util.List.class.getMethod("size"), java.util.List.class.getMethod("isEmpty")}) method(lists, java.util.List.class, m);
            var values = java.util.Arrays.asList("a", 7, null, true, 2.5f, "last");
            env.rawset("al", new java.util.ArrayList<>(values));
            env.rawset("li", new java.util.LinkedList<>(values));
            env.rawset("none", new java.util.ArrayList<>());
            env.rawset("nothing", new java.util.LinkedList<>());
            if (!fast) return;
            for (String name : new String[] { "get", "size", "isEmpty" }) { wrap(arrays, name); wrap(lists, name); }
            for (String name : new String[] { "add", "half", "cat", "none", "flag", "boom", "many" }) wrap(t, name);
            wrap(self, "bump");
            wrap(self, "poke");
        }

        /** Exposes a method as the game does, on its class, and puts what a call with ":" would find into a table of the test. */
        private void method(KahluaTable t, Class<?> c, Method m) {
            exposer.exposeMethod(c, m, new KahluaTableImpl(new HashMap<>()));
            var found = (KahluaTable) ((KahluaTable) se.krka.kahlua.vm.KahluaUtil.getClassMetatables(J2SEPlatform.getInstance(), env).rawget(c)).rawget("__index");
            t.rawset(m.getName(), java.util.Objects.requireNonNull(found.rawget(m.getName()), m.getName()));
        }

        static Method find(String name) {
            for (Method m : Probe.class.getMethods()) if (m.getName().equals(name) && m.getDeclaringClass() == Probe.class) return m;
            throw new AssertionError(name);
        }

        void wrap(KahluaTable t, String key) {
            Object f = t.rawget(key);
            if (!(f instanceof LuaJavaInvoker inv)) return;   // an overload set or a vararg stays stock
            t.rawset(key, (JavaFunction) (LuaCallFrame fr, int n) -> {
                int r = LuaFastCall.fast(inv, fr, n);
                if (r >= 0) { hits++; return r; }
                return inv.call(fr, n);
            });
        }

        /** The ok flag and values of a chunk, as one string. */
        String run(String src) throws Exception {
            Object[] r = caller.pcall(kt, LuaCompiler.loadstring(src, "t", env), new Object[0]);
            if (Boolean.FALSE.equals(r[0])) return "error";   // the text of an error names the function (a lambda here) and carries a frame trace
            StringBuilder b = new StringBuilder();
            for (Object o : r) b.append(o).append(';');
            return b.toString();
        }
    }

    private static final String[] LISTS = {
        "local s = ''; for i = 0, 99 do s = s .. tostring(A.get(al, i % 6)) .. ',' end; return s",
        "local s = ''; for i = 0, 99 do s = s .. tostring(L.get(li, i % 6)) .. ',' .. tostring(L.get(al, i % 6)) end; return s",
        "local s = 0; for i = 1, 100 do s = s + (tonumber(A.size(al)) or 1000) + (tonumber(L.size(li)) or 1000) + (tonumber(L.size(al)) or 1000) end; return s, A.size(al), L.size(nothing), A.size(none)",
        "local s = ''; for i = 1, 80 do s = tostring(A.isEmpty(al)) .. tostring(A.isEmpty(none)) .. tostring(L.isEmpty(li)) .. tostring(L.isEmpty(nothing)) .. tostring(L.isEmpty(none)) end; return s, A.isEmpty(al), A.isEmpty(none)",
        "local s = ''; local at = { 0.4, 0.5, 1.5, 1.9, 2.5, -0.4, -0.5, 4.999 } for k = 1, #at do local x = at[k] for i = 1, 20 do s = s .. tostring(A.get(al, x)) .. tostring(L.get(li, x)) end end; return s",   // the game's rule for a number between two
        "local n = 0; for i = 1, 100 do if A.get(al, 6) == nil then n = n + 1 end if A.get(al, -1) == nil then n = n + 1 end if L.get(li, 99) == nil then n = n + 1 end end; return n",   // outside the list: logged, and nothing comes back
        "local n = 0; for i = 1, 100 do if pcall(A.get, al) then n = n + 1 end if pcall(A.get, al, 'x') then n = n + 1 end if pcall(A.get, al, nil) then n = n + 1 end if pcall(A.get, al, 1, 2) then n = n + 1 end end; return n",
        "local n = 0; for i = 1, 100 do if pcall(A.get, li, 1) then n = n + 1 end if pcall(A.size, 'x') then n = n + 1 end if pcall(A.size, nil) then n = n + 1 end if pcall(L.isEmpty, p) then n = n + 1 end if pcall(A.size) then n = n + 1 end end; return n",
        "local s = 0; for i = 1, 150 do s = s + P.add(i, 1) + (tonumber(A.size(al)) or 1000) + #tostring(A.get(al, i % 6)) + P.half(i) + #tostring(L.get(li, i % 6)) end; return s",   // the method called last is remembered: one after the other
        "local function f(...) return select('#', ...), ... end; local a, b, c, d; for i = 1, 100 do a, b, c, d = f(A.get(al, 0), A.get(al, 1), A.size(al)) end; return a, b, c, d",   // results stay at their place on the stack
    };

    private static se.krka.kahlua.converter.JavaToLuaConverter conv(Class<?> c, Object answer) {
        return new se.krka.kahlua.converter.JavaToLuaConverter() {
            @Override public Object fromJavaToLua(Object o) { return answer; }
            @Override public Class getJavaType() { return c; }
        };
    }

    static void run() throws Exception {
        Env stock, fast;
        try { stock = new Env(false); fast = new Env(true); }
        catch (Throwable t) { System.out.println("[test] LuaFastCall: game class init failed, skipped: " + t); if (System.getProperty("pzb.trace") != null) t.printStackTrace(); return; }
        boolean was = LuaFastCall.guard.on;
        LuaFastCall.guard.on = true;
        LuaFastCall.reset();
        try {
            String[] chunks = {
                "local s = 0; for i = 1, 200 do s = s + P.add(i, 2) end; return s",
                "local s = 0; for i = 1, 200 do s = s + P.half(i) end; return s",
                "local s = ''; for i = 1, 100 do s = P.cat('a', i) end; return s",
                "local s = ''; for i = 1, 100 do s = P.cat('a', nil) end; return s",
                "local s = ''; for i = 1, 100 do s = P.cat('a', 2.5) end; return s",
                "local x; for i = 1, 100 do x = P.none() end; return x",
                "local x; for i = 1, 100 do x = P.flag(i % 2 == 0) end; return x",
                "local x; for i = 1, 100 do x = P.boom(i) end; return 'survived'",
                "local x; for i = 1, 100 do x = S.bump(p, 3) end; return x, S.bump(p, 0)",
                "for i = 1, 100 do S.poke(p) end; return S.bump(p, 0)",
                "local x; for i = 1, 100 do x = P.add(i, 2.7) end; return x",
                "local ok = 0; for i = 1, 100 do if pcall(P.add, 1) then ok = ok + 1 end end; return ok",
                "local ok = 0; for i = 1, 100 do if pcall(P.add, 1, 2, 3) then ok = ok + 1 end end; return ok",
                "local ok = 0; for i = 1, 100 do if pcall(P.add, 'x', 2) then ok = ok + 1 end end; return ok",
                "local ok = 0; for i = 1, 100 do if pcall(P.add, nil, 2) then ok = ok + 1 end end; return ok",
                "local ok = 0; for i = 1, 100 do if pcall(S.bump, 1, 2) then ok = ok + 1 end end; return ok",
                "local ok = 0; for i = 1, 100 do if pcall(S.bump, nil, 2) then ok = ok + 1 end end; return ok",
                "local ok = 0; for i = 1, 100 do if pcall(S.bump, p) then ok = ok + 1 end end; return ok",
                "return P.many('a', 'b')",
                "local x; for i = 1, 100 do x = P.add(-2.5, 3) end; return x",
                "local x; for i = 1, 100 do x = P.add(1e10, 1) end; return x",
                "local x; for i = 1, 100 do x = P.add(0/0, 1) end; return x",
                "local x; for i = 1, 100 do x = P.add(2.5, 0.5) end; return x",
                "local x; for i = 1, 100 do x = P.half(-3) end; return x",
                "local x; for i = 1, 100 do x = P.half(1/0) end; return x",
                "local x; for i = 1, 100 do x = P.flag(true) end; return x",
                "local x; for i = 1, 100 do x = P.flag(1) end; return x",
            };
            for (int mode = 0; mode < 3; mode++) {
                boolean numbers = mode >= 1;
                LuaFastCall.inlineNumbers = numbers;
                LuaFastCall.stubs = mode == 2;
                LuaFastCall.reset();
                Env f2 = new Env(true), st2 = new Env(false);   // fresh environments: some chunks change the probe object
                for (String c : chunks) {
                    String want = st2.run(c);
                    String got = f2.run(c);
                    assert !want.equals("error") || c.contains("P.add(0/0") || c.contains("P.flag(1)") : "the chunk runs in the game's interpreter: " + c;
                    assert want.equals(got) : "differs from stock (inline numbers " + numbers + ", stubs " + (mode == 2) + ") for [" + c + "]: stock " + want + " fast " + got;
                }
                int before = hits;
                for (String c : LISTS) {
                    String want = st2.run(c), got = f2.run(c);
                    assert !want.equals("error") : "the chunk runs in the game's interpreter: " + c;
                    assert want.equals(got) : "differs from stock (inline numbers " + numbers + ", stubs " + (mode == 2) + ") for [" + c + "]: stock " + want + " fast " + got;
                }
                assert hits - before > 300 : "lists took the fast path: " + (hits - before);
                for (Env e : new Env[] {st2, f2}) { e.converters.addJavaConverter(conv(Integer.class, "changed")); e.converters.addJavaConverter(conv(Boolean.class, "changed too")); }
                LuaConvert.bump();   // what the rewritten addJavaConverter does: size and isEmpty must not answer by the old rules
                for (String c : LISTS) {
                    String want = st2.run(c), got = f2.run(c);
                    assert want.equals(got) : "after a mod added converters, mode " + mode + " [" + c + "]: stock " + want + " fast " + got;
                }
                if (mode == 2) assert LuaFastCall.stubbed > 0 : "a generated stub took calls";
                if (numbers) {
                    fast = f2;
                    assert LuaFastCall.probeNumber(f2.converters, int.class) != null : "the game's int rule matches a candidate";
                    assert LuaFastCall.probeNumber(f2.converters, double.class) != null : "the double rule matches a candidate";
                    assert LuaFastCall.probeBoolean(f2.converters, boolean.class) : "the boolean rule is the value itself";
                }
            }
            LuaFastCall.inlineNumbers = false;
            LuaFastCall.stubs = false;
            assert hits > 300 : "the covered shapes took the fast path: " + hits;
            // off: every call is stock's
            LuaFastCall.guard.on = false;
            int before = hits;
            fast.run("local s = 0; for i = 1, 200 do s = s + P.add(i, 2) end; return s");
            assert hits == before : "off is stock";
            // a diagnostic or a zombie handler that notes what Lua reads sees every call: its hook sits on the game's own path
            LuaFastCall.guard.on = true;
            boolean noting = LuaBoundary.guard.on;
            try {
                LuaBoundary.guard.on = true;
                fast.run("local s = 0; for i = 1, 200 do s = s + P.add(i, 2) end; return s");
                assert hits == before : "watched calls go the long way: " + (hits - before);
            } finally { LuaBoundary.guard.on = noting; }
            fast.run("local s = 0; for i = 1, 200 do s = s + P.add(i, 2) end; return s");
            assert hits > before : "and the short way again afterwards";
        } finally { LuaFastCall.guard.on = was; LuaFastCall.reset(); }
    }
}
