-- Butter Smooth Mods: DamnLib module. Each case runs in its own Lua env (a table with setfenv), like a ResetLua.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/damn_module_test.lua$", "")
if root == "" then root = "." end
dofile(root .. "/test/lua/stubs.lua")
local unpack = unpack or table.unpack

local MODULE = root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/DamnLib/DamnLib.lua"
local FIX = root .. "/mod/PZButter/42/media/lua/shared/PZButter/Fix.lua"

local function newEnv(flag)
    local env = setmetatable({}, { __index = _G })
    env._G = env
    env.PZButter = { smooth = { damnlib = flag } }
    env.Events = { OnGameBoot = { fns = {} }, OnGameStart = { fns = {} } }
    for _, e in pairs(env.Events) do e.Add = function(f) e.fns[#e.fns + 1] = f end end
    return env
end
local function run(env, path)
    local f = assert(loadfile(path)); setfenv(f, env); f()
end
local function fire(env, name) for _, f in ipairs(env.Events[name].fns) do f() end end

-- A damnlib stand-in: counts calls to the original checkSquare / addInternal.
local function makeDamn(env, src)
    local d = { checks = 0, adds = 0 }
    local spawns = { byLocation = { ["10_20"] = {} } }
    spawns.checkSquare = function(self, square) d.checks = d.checks + 1; return false end
    spawns.addInternal = function(self, _, x, y) d.adds = d.adds + 1; self.byLocation[x .. "_" .. y] = {} end
    Stubs.setSource(spawns.checkSquare, src or "/mods/damnlib/DAMN_Spawns.lua", 12)
    Stubs.setSource(spawns.addInternal, src or "/mods/damnlib/DAMN_Spawns.lua", 30)
    d.spawns = spawns
    env.DAMN = { Spawns = spawns }
    return d
end
local function sq(x, y) return { getX = function() return x end, getY = function() return y end } end

-- flagOffNoWrap
do
    local env = newEnv(false)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env); local c, a = d.spawns.checkSquare, d.spawns.addInternal
    fire(env, "OnGameBoot"); fire(env, "OnGameStart")
    assert(#env.Events.OnGameStart.fns == 0 and env.PZButterDamnLib == nil, "flag off: the module registers nothing")
    assert(d.spawns.checkSquare == c and d.spawns.addInternal == a, "flag off: no wrap")
end

-- bootWithoutDamnThenStart: damnlib's server/ file defines DAMN after OnGameBoot; installs once.
do
    local env = newEnv(true)
    run(env, FIX); run(env, MODULE)
    fire(env, "OnGameBoot")   -- no DAMN yet: prints off, harmless
    local d = makeDamn(env); local c = d.spawns.checkSquare
    fire(env, "OnGameStart")
    assert(d.spawns.checkSquare ~= c, "wrapped at OnGameStart")
    local wrapper = d.spawns.checkSquare
    fire(env, "OnGameStart")
    assert(d.spawns.checkSquare == wrapper, "second start: still one wrapper")
    assert(wrapper(d.spawns, sq(1, 2)) == true and d.checks == 0, "miss: the original is not called")
    assert(wrapper(d.spawns, sq(10, 20)) == false and d.checks == 1, "hit: the original is called once")
    d.spawns:addInternal("s", 30, 40)
    assert(wrapper(d.spawns, sq(30, 40)) == false and d.checks == 2, "an added location is a hit")
end

-- wrap_identity: damnlib redefines checkSquare after we wrapped it; wrap again around the new one, never our own wrapper
do
    local env = newEnv(true)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env)
    fire(env, "OnGameStart")
    local ours = d.spawns.checkSquare
    local calls = 0
    local fresh = function(self, square) calls = calls + 1; return false end
    Stubs.setSource(fresh, "/mods/damnlib/DAMN_Spawns.lua", 12)
    d.spawns.checkSquare = fresh
    fire(env, "OnGameStart")
    assert(d.spawns.checkSquare == env.PZButterDamnLib.check and d.spawns.checkSquare == ours, "wrapped again")
    d.spawns.checkSquare(d.spawns, sq(10, 20))
    assert(calls == 1 and d.checks == 0, "the chain is wrapper -> new function; the old function is gone")
end

-- foreign source and bad key: refuse, leave both alone
do
    local env = newEnv(true)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env, "/mods/other/other.lua"); local c, a = d.spawns.checkSquare, d.spawns.addInternal
    assert(env.PZButterDamnLib.install() == false and d.spawns.checkSquare == c and d.spawns.addInternal == a, "foreign source")
    local env2 = newEnv(true)
    run(env2, FIX); run(env2, MODULE)
    local d2 = makeDamn(env2); d2.spawns.byLocation = { nope = {} }; local c2 = d2.spawns.checkSquare
    assert(env2.PZButterDamnLib.install() == false and d2.spawns.checkSquare == c2, "bad key")
end

-- freshEnv: a new env (ResetLua) with the flag off wraps nothing; the next one with it on wraps
do
    local off = newEnv(false); run(off, FIX); run(off, MODULE)
    local d = makeDamn(off); local c = d.spawns.checkSquare
    fire(off, "OnGameStart")
    assert(d.spawns.checkSquare == c)
    local on = newEnv(true); run(on, FIX); run(on, MODULE)
    local d2 = makeDamn(on); local c2 = d2.spawns.checkSquare
    fire(on, "OnGameStart")
    assert(d2.spawns.checkSquare ~= c2)
end

-- the same file twice in one env: one install
do
    local env = newEnv(true)
    run(env, FIX); run(env, MODULE); run(env, MODULE)
    assert(#env.Events.OnGameStart.fns == 1, "double dofile registers once")
end

-- KP-5 Tier B: the Java index is fed and bound through the PZButter.damn* globals (fakes here)
local function fakeJava(env, bindOk)
    local rec = { fed = {}, clears = 0, binds = 0 }
    env.PZButter.damnClear = function() rec.fed = {} ; rec.clears = rec.clears + 1 end
    env.PZButter.damnAdd = function(x, y) rec.fed[#rec.fed + 1] = x .. "," .. y end
    env.PZButter.damnBind = function() rec.binds = rec.binds + 1; return bindOk, bindOk and "bound" or "no handler" end
    return rec
end

-- a successful install feeds every location and binds
do
    local env = newEnv(true)
    local rec = fakeJava(env, true)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env)
    fire(env, "OnGameStart")
    assert(d.spawns.checkSquare == env.PZButterDamnLib.check, "wrapped")
    assert(#rec.fed == 1 and rec.fed[1] == "10,20", "the Java index holds byLocation")
    assert(rec.binds >= 1, "damnBind was called")
    local onLine
    for _, l in ipairs(Stubs.prints) do if l:find("native square skip on", 1, true) then onLine = true end end
    assert(onLine, "a print says the native square skip is on")
end

-- a location added at run time reaches the Java index at once
do
    local env = newEnv(true)
    local rec = fakeJava(env, true)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env)
    fire(env, "OnGameStart")
    d.spawns:addInternal("s", 30, 40)
    local has
    for _, s in ipairs(rec.fed) do if s == "30,40" then has = true end end
    assert(has, "a runtime add feeds the Java index")
    assert(d.spawns.checkSquare(d.spawns, sq(30, 40)) == false and d.checks == 1, "Tier A still answers the new location")
end

-- Java declines the bind: one line says why, Tier A behaves as before
do
    local env = newEnv(true)
    local rec = fakeJava(env, false)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env)
    fire(env, "OnGameStart")
    local offLine
    for _, l in ipairs(Stubs.prints) do if l:find("native square skip off (no handler)", 1, true) then offLine = true end end
    assert(offLine, "a print says why the native square skip is off")
    local wrapper = d.spawns.checkSquare
    assert(wrapper(d.spawns, sq(1, 2)) == true and d.checks == 0, "Tier A: a miss does not reach the original")
    assert(wrapper(d.spawns, sq(10, 20)) == false and d.checks == 1, "Tier A: a hit still reaches the original")
end

-- a byLocation key that is not x_y: the index is cleared and nothing is fed after that clear
do
    local env = newEnv(true)
    local rec = fakeJava(env, true)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env)
    fire(env, "OnGameStart")
    assert(#rec.fed == 1, "fed before the bad key")
    d.spawns.byLocation["10_20"] = nil
    d.spawns.byLocation["1.5_2"] = {}
    env.PZButterDamnLib.feed()
    assert(rec.clears >= 2, "the bad key cleared the Java index")
    assert(#rec.fed == 0, "no square was fed after that clear")
end

-- Java absent (the PZButter.damn* globals nil): install still succeeds and nothing errors
do
    local env = newEnv(true)
    run(env, FIX); run(env, MODULE)
    local d = makeDamn(env); local c = d.spawns.checkSquare
    fire(env, "OnGameStart")
    assert(d.spawns.checkSquare ~= c and d.spawns.checkSquare == env.PZButterDamnLib.check, "install succeeds with Java absent")
    assert(env.PZButterDamnLib.feed() == nil, "feed without Java returns at once")
end
Stubs.realPrint("damn_module_test: ok")
