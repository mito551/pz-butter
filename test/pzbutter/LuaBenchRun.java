package pzbutter;

import java.util.Arrays;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/** Loaded child-first by LuaBench: runs a workload's work(n) on the interpreter its own loader holds (stock, rewritten, or rewritten and JIT-compiled). */
public final class LuaBenchRun {
    private LuaBenchRun() {}

    static final String UI = """
        local Panel = {} Panel.__index = Panel
        function Panel.new(w) local o = setmetatable({}, Panel) o.w = w o.visible = true o.dirty = false o.kids = {} o.opts = {alpha = 1, beam = 2} return o end
        function Panel:isVisible() return self.visible end
        function Panel:update(dt) if self.visible then if self.dirty then self.w = self.w + dt end end return self.w end
        function Panel:prerender() local p = self.parent if p then if p.visible then return p.w + self.opts.alpha end end return self.w end
        function Panel:render(x, y) local a = self.opts.alpha if a then if self:isVisible() then return x + y + a end end return 0 end
        function work(n)
            local ps = {}
            for i = 1, 24 do ps[i] = Panel.new(i) ps[i].parent = ps[1] end
            local s = 0
            for k = 1, n do
                for i = 1, 24 do
                    local p = ps[i]
                    p.dirty = (k + i) % 3 == 0
                    s = s + p:update(1) + p:prerender() + p:render(i, k)
                    if p.visible and p.opts.beam == 2 then s = s + 1 end
                end
            end
            return s
        end
        """;

    static final String WORLD = """
        Cfg = {zombies = {max = 100, speed = {walk = 1, run = 2}}, flags = {night = false, rain = true}}
        function dist(a, b) return a.x - b.x + a.y - b.y end
        function pick(z) if z.state == "idle" then return Cfg.zombies.speed.walk end return Cfg.zombies.speed.run end
        function work(n)
            local zs = {}
            for i = 1, 40 do zs[i] = {x = i, y = i * 2, state = (i % 2 == 0) and "idle" or "chase", target = nil, info = {hp = 10, mod = {a = 1}}} end
            local s = 0
            for k = 1, n do
                for i = 1, 40 do
                    local z = zs[i]
                    local o = zs[(i % 40) + 1]
                    if z.info.hp == 10 then s = s + pick(z) end
                    if z.info.mod.a == 1 and not Cfg.flags.night then s = s + dist(z, o) end
                    if Cfg.flags.rain then s = s + 1 end
                    if z.target then s = s - 1 end
                end
            end
            return s
        end
        """;

    /** Cheat-ladder probe (hunt-luajit): WORLD with pick() and dist() inlined by hand; same result as W2. jit on W2i vs W2 sizes the gain of compiled calls. */
    static final String WORLD_INLINED = """
        Cfg = {zombies = {max = 100, speed = {walk = 1, run = 2}}, flags = {night = false, rain = true}}
        function work(n)
            local zs = {}
            for i = 1, 40 do zs[i] = {x = i, y = i * 2, state = (i % 2 == 0) and "idle" or "chase", target = nil, info = {hp = 10, mod = {a = 1}}} end
            local s = 0
            for k = 1, n do
                for i = 1, 40 do
                    local z = zs[i]
                    local o = zs[(i % 40) + 1]
                    if z.info.hp == 10 then
                        if z.state == "idle" then s = s + Cfg.zombies.speed.walk else s = s + Cfg.zombies.speed.run end
                    end
                    if z.info.mod.a == 1 and not Cfg.flags.night then s = s + (z.x - o.x + z.y - o.y) end
                    if Cfg.flags.rain then s = s + 1 end
                    if z.target then s = s - 1 end
                end
            end
            return s
        end
        """;

    static final String MIX = """
        K = {k = 4}
        local t = {a = 1, b = {c = 2, d = {e = 3}}, n = false, s = 's'}
        t.m = function(self, x) return x end
        t.b.m = t.m
        local function iter(s, i) if i < 3 then return i + 1 end end
        function work(n)
            local x, y, z, r = 1, 2, 3, 0
            for k = 1, n do
                if t.a then r = r + 1 end
                if t.n then r = r + 2 end
                if t.b.c == 2 then r = r + 3 end
                if x == y then r = r + 4 end
                r = r + t.b.d.e
                r = r + t.b:m(x)
                local q = t:m(y) r = r + q
                local u, w = x, y x, y = w, u
                for i in iter, nil, 0 do r = r + i end
                if t.a == 1 and x ~= z then r = r + 5 end
                r = r + K.k
                if not t.n then r = r + 9 end
                local g = t.m r = r + g(t, z)
            end
            return r
        end
        """;

    /** Call-shape check and bench (hunt-luacall): missing/extra args, varargs, multiple returns, tail calls, recursion, closures, __call, methods, pcall error. Reference (luajit): work(20000) = 306567. */
    static final String CALLS = """
        local function two(a, b) return a, b end
        local function opt(a, b, c) if c == nil then return a + (b or 0) end return a + b + c end
        local function va(...) local n = select('#', ...) local a = ... return n + (a or 0) end
        local function tail(k, acc) if k == 0 then return acc end return tail(k - 1, acc + k) end
        local function fib(k) if k < 2 then return k end return fib(k - 1) + fib(k - 2) end
        local function mk(i) local u = i return function(d) u = u + d return u end end
        local Callable = setmetatable({}, {__call = function(self, x) return x * 2 end})
        local Obj = {} Obj.__index = Obj
        function Obj:get(x) return self.v + x end
        local o = setmetatable({v = 3}, Obj)
        local function bad(x) if x % 7 == 0 then error("seven") end return x end
        function work(n)
            local s = 0
            for k = 1, n do
                local a, b = two(k, 1) s = s + a - b
                s = s + opt(k) + opt(k, 2) + opt(k, 2, 3) + opt(1, 2, 3, 4)
                s = s + va() + va(k) + va(k, nil, 3) + va(two(k, 2))
                s = s + tail(10, 0) + fib(6)
                local f = mk(k) s = s + f(1) + f(2)
                s = s + Callable(k) + o:get(k)
                local ok, v = pcall(bad, k) if ok then s = s + v else s = s + 1 end
                s = s % 1000003
            end
            return s
        end
        """;

    /** Methods of a Java object, as the game's handlers call them on players and zombies. */
    static final String JAVA = """
        local cfg = {low = 10}
        local function effective(v) return ((v - cfg.low) / (100 - cfg.low)) * 100 end
        local function one(b, k)
            if b:isDead() then return 0 end
            local v = b:get()
            if v > 60 then b:set(50) else b:set(v + k % 3) end
            return effective(v)
        end
        function work(n)
            local s = 0
            for k = 1, n do for i = 1, 20 do s = s + one(body, k + i) end end
            return s
        end
        """;

    /** Median ns of one work(n) round, after warming for warmMs; also returns every round. */
    public static long[] run(String workload, int warmMs, int rounds, int n) throws Exception {
        String src = switch (workload) { case "W1" -> UI; case "W2" -> WORLD; case "W3" -> MIX; case "W2i" -> WORLD_INLINED; case "WC" -> CALLS; case "WJ" -> JAVA; default -> throw new IllegalArgumentException(workload); };
        if (Boolean.getBoolean("pzb.jit")) { LuaJit.testSync = true; LuaJit.threshold = 100; LuaJit.guard.on = true; }
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        LuaJitProbe.exposeBody(platform, env);
        java.io.Reader r = new java.io.StringReader(src);
        Prototype p = GameCompat.compile(r, "bench", "bench", null);
        KahluaThread th = new KahluaThread(platform, env);
        th.debugOwnerThread = Thread.currentThread();
        Object[] ok = th.pcall(new LuaClosure(p, env), new Object[0]);
        if (!Boolean.TRUE.equals(ok[0])) throw new AssertionError(Arrays.toString(ok));
        Object work = env.rawget("work");
        Object[] args = {Double.valueOf(n)};
        long end = System.nanoTime() + warmMs * 1_000_000L;
        Object last = null;
        while (System.nanoTime() < end) last = th.pcall(work, args)[1];
        long[] out = new long[rounds + 1];
        for (int i = 0; i < rounds; i++) {
            long t0 = System.nanoTime();
            last = th.pcall(work, args)[1];
            out[i] = System.nanoTime() - t0;
        }
        out[rounds] = last instanceof Double d ? d.longValue() : -1;   // the result, so arms can be compared
        return out;
    }
}
