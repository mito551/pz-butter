package pzbutter;

import java.util.ArrayList;
import java.util.List;

import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.expose.LuaJavaClassExposer;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;

/** Loaded child-first by LuaLoadGateTest, so it, Kahlua and LuaLoadGate are one loader's classes. */
public final class LuaLoadProbe {
    /** A square: its objects are names; x is something the signature does not hold. */
    public static final class Square {
        final ArrayList<String> objects = new ArrayList<>();
        int acted;
        Square(String... names) { objects.addAll(List.of(names)); }
        public ArrayList<String> getObjects() { return objects; }
        public int getX() { return 7; }
        public void act() { acted++; }
    }

    private static J2SEPlatform platform;
    private static KahluaTable env;
    private static KahluaThread thread;
    private static LuaCaller caller;

    public static void run() throws Exception {
        platform = J2SEPlatform.getInstance();
        env = platform.newTable();
        thread = new KahluaThread(platform, env);
        thread.debugOwnerThread = Thread.currentThread();
        var converters = new KahluaConverterManager();
        zombie.Lua.KahluaNumberConverter.install(converters);
        caller = new LuaCaller(converters);
        var exposer = new LuaJavaClassExposer(converters, platform, env) {
            @Override public boolean shouldExpose(Class<?> c) { return c == Square.class || c == ArrayList.class; }
        };
        exposer.exposeLikeJava(Square.class, env);
        exposer.exposeLikeJava(ArrayList.class, env);
        env.rawset("instanceof", (JavaFunction) (f, n) -> { f.push(Boolean.FALSE); return 1; });
        FrameClock.mainThread = Thread.currentThread();
        LuaLoadGate.guard.on = true;
        LuaLoadGate.world = new LuaLoadGate.World() {
            @Override public List<Object> signature(Object a) { return a instanceof Square s ? new ArrayList<>(s.objects) : null; }
            @Override public boolean getter(Object self, boolean isSquare, String name) {
                return isSquare ? name.equals("getObjects") : self instanceof ArrayList<?> && (name.equals("size") || name.equals("get"));
            }
        };

        String finder = "WANT = 'door' hits = 0 return function(sq) local o = sq:getObjects() for i = 0, o:size() - 1 do if o:get(i) == WANT then sq:act() end end end";
        Object h = handler(finder);
        Square a = new Square("wall"), b = new Square("wall"), door = new Square("door"), door2 = new Square("door");
        fire(h, a);
        check(LuaLoadGate.ran == 1 && LuaLoadGate.skipped == 0, "first square is traced");
        fire(h, b);
        check(LuaLoadGate.skipped == 1, "same signature, same reads: skipped");
        fire(h, door);
        fire(h, door2);
        check(door.acted == 1 && door2.acted == 1, "an effect is never skipped");
        env.rawset("WANT", "wall");
        Square c = new Square("wall");
        fire(h, c);
        check(c.acted == 1, "a changed global runs the handler again");

        neverSkipped("local t = {} return function(sq) t.last = 1 end", "a table store");
        neverSkipped("return function(sq) COUNT = 1 end", "a global store");
        neverSkipped("local n = 0 return function(sq) n = n + 1 end", "an upvalue store");
        neverSkipped("return function(sq) local x = sq:getX() end", "a getter the signature does not hold");
        neverSkipped("return function(sq) local x = sq:getObjects(1) end", "a listed name with another argument count");
        env.rawset("getObjects", (JavaFunction) (f, n) -> 0);
        neverSkipped("return function(sq) local x = getObjects(sq) end", "a global function with a listed name");
        neverSkipped("local t = {} return function(sq) local n = #t end", "a table length");
        neverSkipped("return function(sq) local a = nil a.b() end", "an error");

        neverSkipped("local done = {} return function(sq) if done[sq] then return end end", "a table entry under the square itself");
        neverSkipped("local last = {} return function(sq) if sq == last then return end end", "an identity comparison");
        neverSkipped("local cur = {} return function(sq) cur.v = nil end", "a store of nil");
        neverSkipped("return function(sq) CUR = CUR or sq if CUR then local o = CUR:getObjects() end end", "a global holding a square");
        neverSkipped("local m = setmetatable and {} or {} return function(sq) local x = m == m end", "two tables compared");
        // a handler that raises another event while traced: the inner call must not end or break the outer trace
        Object inner = handler("return function(sq) end");
        env.rawset("fireInner", (JavaFunction) (f, n) -> { fire(inner, new Square()); return 0; });
        long bad = LuaLoadGate.wrong;
        neverSkipped("return function(sq) fireInner() end", "a nested event");
        check(LuaLoadGate.guard.on && !LuaLoadGate.tracing && LuaLoadGate.wrong == bad, "the nested event left the gate whole");

        // an upvalue and a nested table entry are re-read
        Object cfg = handler("local on = false local cfg = {deep = {want = false}} SET = function(u, d) on = u cfg.deep.want = d end return function(sq) if on or cfg.deep.want then sq:act() end end");
        fire(cfg, new Square());
        fire(cfg, new Square());
        for (Object[] set : new Object[][] {{true, false}, {false, true}}) {
            caller.pcall(thread, env.rawget("SET"), set);
            Square s = new Square();
            fire(cfg, s);
            check(s.acted == 1, "changed upvalue or nested entry: " + set[0] + " " + set[1]);
            caller.pcall(thread, env.rawget("SET"), new Object[] {false, false});
            fire(cfg, new Square());
        }

        // audit: an effect the trace cannot see in the reads (a Lua-invisible Java static) is caught within 64 skips
        int[] flag = {0};
        env.rawset("instanceof", (JavaFunction) (f, n) -> { f.push(flag[0] == 1); return 1; });
        Object hidden = handler("return function(sq) if instanceof(sq, 'x') then sq:act() end end");
        fire(hidden, new Square());
        flag[0] = 1;
        long before = LuaLoadGate.wrong;
        int acted = 0;
        for (int i = 0; i < 2 * LuaLoadGate.AUDIT; i++) { Square s = new Square(); fire(hidden, s); acted += s.acted; }
        check(LuaLoadGate.wrong == before + 1 && acted > LuaLoadGate.AUDIT, "audit drops the learned squares: " + acted);
    }

    private static void neverSkipped(String source, String what) throws Exception {
        Object h = handler(source);
        long before = LuaLoadGate.skipped;
        for (int i = 0; i < 4; i++) fire(h, new Square("wall"));
        check(LuaLoadGate.skipped == before, "never skipped: " + what);
    }

    private static Object handler(String source) throws Exception {
        Object[] r = caller.pcall(thread, LuaCompiler.loadstring(source, "t", env), new Object[0]);
        check(Boolean.TRUE.equals(r[0]), java.util.Arrays.toString(r));
        return r[1];
    }

    private static void fire(Object handler, Square s) { LuaLoadGate.call(caller, thread, handler, new Object[] {s}); }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
