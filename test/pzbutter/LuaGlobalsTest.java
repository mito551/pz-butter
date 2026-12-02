package pzbutter;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.expose.LuaJavaClassExposer;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;

/** Plan 29 Task 2: luaFastGlobals. A Lua environment with the real exposer, so the stock functions are real LuaJavaInvokers. */
final class LuaGlobalsTest {
    private LuaGlobalsTest() {}

    static void run() throws Exception {
        Env e;
        try { e = new Env(); }
        catch (Throwable t) { System.out.println("[test] LuaGlobals: game class init failed, skipped: " + t); if (System.getProperty("pzb.trace") != null) t.printStackTrace(); return; }
        sameObjectAsStock(e);
        followsSetInstance();
        argsGoToStock(e);
        offIsStock();
        laterAssignmentWins();
        installTwiceKeepsStock();
        wantedYieldsToUiRetain();
        readFailureFallsBackToStock();
    }

    /** Env with the stock invokers of every row of GLOBALS and CLASS_STATICS, exposed the way the game's exposer does. */
    static final class Env {
        final KahluaTableImpl env = new KahluaTableImpl(new HashMap<>());
        final KahluaThread kt = new KahluaThread(J2SEPlatform.getInstance(), env);
        final LuaCaller caller = new LuaCaller(new KahluaConverterManager());
        final LuaJavaClassExposer exposer = new LuaJavaClassExposer(new KahluaConverterManager(), J2SEPlatform.getInstance(), env);
        final Map<String, JavaFunction> stock = new HashMap<>();

        Env() throws Exception {
            kt.debugOwnerThread = Thread.currentThread();
            Class<?> go = Class.forName("zombie.Lua.LuaManager$GlobalObject");
            for (String name : LuaGlobals.GLOBALS.keySet()) {
                exposer.exposeGlobalObjectFunction(env, go.getDeclaredConstructor().newInstance(), go.getMethod(name), name);
                stock.put(name, (JavaFunction) env.rawget(name));
            }
            for (Map.Entry<String, LuaGlobals.Static> s : LuaGlobals.CLASS_STATICS.entrySet()) {
                String[] k = s.getKey().split("\\.");
                KahluaTable t = (KahluaTable) env.rawget(k[0]);
                if (t == null) { t = new KahluaTableImpl(new HashMap<>()); t.rawset("class", s.getValue().cls()); env.rawset(k[0], t); }
                exposer.exposeGlobalClassFunction(t, s.getValue().cls(), s.getValue().cls().getMethod(k[1]), k[1]);
                stock.put(s.getKey(), (JavaFunction) t.rawget(k[1]));
            }
        }

        Object call(String src) throws Exception {
            Object[] r = caller.pcall(kt, LuaCompiler.loadstring(src, "t", env), new Object[0]);
            assert r != null && r.length > 0 && Boolean.TRUE.equals(r[0]) : "Lua error: " + (r == null ? null : java.util.Arrays.toString(r));
            return r.length > 1 ? r[1] : null;
        }

        /** Lua source reaching an entry: "getGameTime()" or "GameTime.getInstance()". */
        static String src(String key) { return "return " + key + "()"; }
    }

    static final Object SKIP = new Object();

    /** The stock method's answer, or SKIP when the game class cannot initialise in the test JVM. */
    static Object stockRead(String name, Method m) throws Exception {
        try { return m.invoke(null); }
        catch (LinkageError x) { System.out.println("[test] " + name + ": game class init failed, skipped"); return SKIP; }
        catch (java.lang.reflect.InvocationTargetException x) {
            if (x.getCause() instanceof Error || x.getCause() instanceof NullPointerException) {
                System.out.println("[test] " + name + ": game class init failed, skipped");
                return SKIP;
            }
            throw x;
        }
    }

    static void sameObjectAsStock(Env e) throws Exception {
        LuaGlobals.install(e.env, true);
        Class<?> go = Class.forName("zombie.Lua.LuaManager$GlobalObject");
        int checked = 0;
        for (String name : LuaGlobals.GLOBALS.keySet()) {
            assert e.env.rawget(name) instanceof LuaGlobals.Getter : name + " is replaced";
            Object want = stockRead(name, go.getMethod(name));
            if (want == SKIP) continue;
            assert e.call(Env.src(name)) == want : name + " returns the stock object";
            checked++;
        }
        for (Map.Entry<String, LuaGlobals.Static> s : LuaGlobals.CLASS_STATICS.entrySet()) {
            Object want = stockRead(s.getKey(), s.getValue().cls().getMethod(s.getKey().split("\\.")[1]));
            if (want == SKIP) continue;
            assert e.call(Env.src(s.getKey())) == want : s.getKey() + " returns the stock object";
            checked++;
        }
        assert checked > 0 : "at least one entry could be compared";
    }

    static void followsSetInstance() throws Exception {
        Env e = new Env();
        zombie.GameTime keep = zombie.GameTime.instance;
        try {
            LuaGlobals.install(e.env, true);
            zombie.GameTime other = new zombie.GameTime();
            zombie.GameTime.setInstance(other);
            assert e.call("return getGameTime()") == other : "getGameTime follows setInstance";
            assert e.call("return GameTime.getInstance()") == other : "GameTime.getInstance follows setInstance";
        } finally { zombie.GameTime.setInstance(keep); }
    }

    static void argsGoToStock(Env e0) throws Exception {
        Env e = new Env();
        LuaGlobals.install(e.env, true);
        Env stock = new Env();   // untouched stock invokers
        Object a, b;
        String ra, rb;
        try { a = e.call("return getGameTime(1)"); ra = "ok " + (a == null ? "nil" : a.getClass().getName()); }
        catch (AssertionError x) { ra = "err"; }
        try { b = stock.call("return getGameTime(1)"); rb = "ok " + (b == null ? "nil" : b.getClass().getName()); }
        catch (AssertionError x) { rb = "err"; }
        assert ra.equals(rb) : "a call with arguments behaves as stock: " + ra + " vs " + rb;
        // the colon form passes self
        try { ra = String.valueOf(e.call("return GameTime:getInstance()") != null); } catch (AssertionError x) { ra = "err"; }
        try { rb = String.valueOf(stock.call("return GameTime:getInstance()") != null); } catch (AssertionError x) { rb = "err"; }
        assert ra.equals(rb) : "the colon form behaves as stock: " + ra + " vs " + rb;
    }

    static void offIsStock() throws Exception {
        Env e = new Env();
        Object before = e.env.rawget("getGameTime");
        LuaGlobals.install(e.env, false);
        assert e.env.rawget("getGameTime") == before : "key off: the stock function object stays";
    }

    static void laterAssignmentWins() throws Exception {
        Env e = new Env();
        LuaGlobals.install(e.env, true);
        e.call("getGameTime = function() return 5 end");
        LuaGlobals.install(e.env, true);   // the game runs LoadDirBase more than once
        Object r = e.call("return getGameTime()");
        assert r instanceof Double d && d == 5.0 : "a mod's own getGameTime wins, also after a second install: " + r;
    }

    static void installTwiceKeepsStock() throws Exception {
        Env e = new Env();
        Object stock = e.env.rawget("getGameTime");
        LuaGlobals.install(e.env, true);
        Object first = e.env.rawget("getGameTime");
        LuaGlobals.install(e.env, true);
        assert e.env.rawget("getGameTime") == first : "a second install changes nothing";
        assert first instanceof LuaGlobals.Getter g && g.stock() == stock : "the Getter keeps the stock function";
        assert first.toString().equals(stock.toString()) : "the Getter prints like the stock function";
    }

    /** UiRetain and UiCensus record each Lua-to-Java call through the invoker: with either on, the Getters stay out of the way. */
    static void wantedYieldsToUiRetain() {
        try {
            Settings.load(SelfTest.write("enabled=true\nluaFastGlobals=true\n"));
            LuaGlobals.guard.arm();
            assert LuaGlobals.wanted() : "key on, no ui recording: wanted";
            Settings.load(SelfTest.write("enabled=true\nluaFastGlobals=true\nuiRetained=true\n"));
            LuaGlobals.guard.arm();
            assert !LuaGlobals.wanted() : "uiRetained on: not wanted";
            Settings.load(SelfTest.write("enabled=true\nluaFastGlobals=true\nuiCensus=true\n"));
            LuaGlobals.guard.arm();
            assert !LuaGlobals.wanted() : "uiCensus on: not wanted";
        } finally { Settings.load(SelfTest.write("enabled=true\n")); LuaGlobals.guard.arm(); }
    }

    /** A read that throws (a game class that cannot initialise) goes to the stock function, which logs and answers like stock. */
    static void readFailureFallsBackToStock() throws Exception {
        Env e = new Env();
        JavaFunction stock = (frame, n) -> { frame.push(7.0); return 1; };
        e.env.rawset("probe", new LuaGlobals.Getter(stock, () -> { throw new IllegalStateException("class init"); }));
        Object r = e.call("return probe()");
        assert r instanceof Double d && d == 7.0 : "stock answer after a failed read: " + r;
    }
}
