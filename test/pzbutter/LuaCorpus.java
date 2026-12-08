package pzbutter;

/** Lua programs the Lua JIT differential test runs on the stock interpreter and the JIT, which must agree to the character (kept from the deleted luaSuperOps tests). */
final class LuaCorpus {
    private LuaCorpus() {}

    static final String CHUNK =
        "local r = '' local t = {a = 1, n = false, b = {c = 2}} t.f = function(self, x) return x end t.b.f = t.f\n"
        + "if t.a then r = r .. '1' end if t.n then r = r .. '2' end if not t.a then r = r .. '3' end\n"
        + "local flag, nf = true, false if flag then r = r .. 'F' end if nf then r = r .. 'N' end\n"
        + "local x = 5 local c = t.b.c r = r .. c\n"
        + "r = r .. t.b:f(x) r = r .. t:f(6) r = r .. t:f(x)\n"
        + "local function g(o) return o:f(7) end r = r .. g(t)\n"
        + "t.g = function(self) return 8 end r = r .. t:g() local function g2(o) return o:g() end r = r .. g2(t)\n"
        + "local function h0() return 9 end r = r .. h0()\n"
        + "local p, q = x, x if p == q then r = r .. 'e' end if p == 6 then r = r .. 'z' end\n"
        + "if t.a == 1 then r = r .. 'g' end if t.a == 2 then r = r .. 'h' end\n"
        + "local u, w = t.a, x r = r .. u .. w\n"
        + "K = {k = 4} r = r .. K.k\n"
        + "local function iter(s, i) if i < 3 then return i + 1 end end for i in iter, nil, 0 do r = r .. i end\n"
        + "for i in iter, nil, 5 do r = r .. 'never' end\n"
        + "local f2 = function(...) return ... end local a1, a2 = f2(t.a, x) r = r .. a1 .. a2\n"
        + "return r";

    static final String ITER = "local function iter(s, i) if i < 3 then return i + 1 end end\n";

    static final String[] CORPUS = {
        // every pair, both outcomes of TEST / EQ / TFORLOOP
        CHUNK,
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
        // arity: more arguments than parameters, fewer, varargs, and a Lua min/max over them (the game's math.min is a Lua closure called with three arguments)
        "local function mn(a, b) if a < b then return a end return b end return mn(3, 1, 2), mn(5, 6, 7, 8), pcall(mn, 4)",
        "local function mn(a, b, c) local m = a if b < m then m = b end if c < m then m = c end return m end return mn(3, 1, 2), mn(9, 8, 7), pcall(mn, 1, 2)",
        "local function mn(a, ...) local m = a for i = 1, select('#', ...) do local v = select(i, ...) if v < m then m = v end end return m end return mn(3, 1, 2), mn(5), mn(2, 9, 8, 1)",
        "local function mx(...) local t = {...} local m = t[1] for i = 2, #t do if t[i] > m then m = t[i] end end return m end return mx(3, 1, 2), mx(1), mx(1, 5, 3)",
        "local function f(a, b, ...) local n = select('#', ...) return a, b, n, ... end local x, y, z = f(1) local p, q, r, s, u = f(1, 2, 3, 4) return x, y, z, p, q, r, s, u",
        "local function mn(a, b, c) if a < b then if a < c then return a end return c end if b < c then return b end return c end local r = 0 for i = 1, 20 do r = r + mn(i % 7, i % 5, i % 3) end return r",
        "local function mn(a, b, c) return a < b and (a < c and a or c) or (b < c and b or c) end local t = {} for i = 1, 10 do t[i] = mn(i, 11 - i, 5) end return table.concat(t, ',')",
        // pairs-like loops
        ITER + "local r = 0 for i in iter, nil, 0 do r = r + i end for i in iter, nil, 9 do r = r + 100 end return r",
        // closures made in a loop (CLOSURE pseudo-words)
        "local fs = {} for i = 1, 3 do local a, b = i, i * 2 fs[i] = function() return a, b end end local r = 0 for i = 1, 3 do local x, y = fs[i]() r = r + x + y end return r",
        // loops whose back edge goes to a TEST
        "local t = {a = 1, n = 5} local r = 0 while t.n > 0 do t.n = t.n - 1 if t.a then r = r + 1 end end repeat r = r + 1 until t.a == 1 return r",
        "local t = {a = 3, b = 4} local r = 0 local y0 = t.b repeat local q0 = t.a r = r + 1 until r > 3 return r, y0",
        "local t = {a = 3} local r = 0 while t.a do r = r + 1 t.a = t.a > 1 and t.a - 1 or nil end return r",
    };
}
