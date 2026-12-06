dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/shared/PZButter/Mods/Revival/PZB_Revival_Zombies.lua"
local clock = 0
function getTimestampMs() return clock end
local function mkEvent()
    local e = { cbs = {}, added = {}, removed = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f; e.added[#e.added + 1] = f end
    e.Remove = function(f) e.removed[#e.removed + 1] = f
        for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end end
    return e
end
local function fire(e, ...) for _, c in ipairs({ unpack(e.cbs) }) do c(...) end end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local function setup(o)
    o = o or {}
    Events.OnGameStart, Events.OnZombieUpdate, Events.OnTick = mkEvent(), mkEvent(), mkEvent()
    function isServer() return o.server or false end
    local env = { routed = 0, marks = {}, broken = false }
    env.orig = function() end
    Events.OnZombieUpdate.Add(env.orig)
    PZButter = nil; pzbRevivalZombieUpdate = nil; pzbRevivalBroken = nil
    if not o.noPZB then
        PZButter = { smooth = { revival = true }, Census = { finish = function() end, route = function(event, match)
            env.routed = env.routed + 1
            assert(event == "OnZombieUpdate")
            if o.routeFails then return nil end
            assert(match({ file = "/mods/JaxeRevival/42/media/lua/shared/JaxeRevival/State.lua" }))
            assert(not match({ file = "/mods/Other/shared/x.lua" }))
            Events.OnZombieUpdate.Remove(env.orig)
            return env.orig
        end } }
    end
    if not o.noJar then
        pzbRevivalZombieUpdate = function(z) env.marks[#env.marks + 1] = z end
        pzbRevivalBroken = function() return env.broken end
    end
    Stubs.prints = {}
    dofile(F)
    fire(Events.OnGameStart)
    return env
end

local e = setup()
assert(e.routed == 1 and #Events.OnZombieUpdate.cbs == 1 and Events.OnZombieUpdate.cbs[1] ~= e.orig, "swapsHandler")
assert(Events.OnZombieUpdate.cbs[1] ~= pzbRevivalZombieUpdate, "never adds the Java function itself")
fire(Events.OnZombieUpdate, "Z"); assert(e.marks[1] == "Z" and #e.marks == 1, "calls the marker with the zombie")
assert(printed("zombie handler on (java)"))

e = setup({ noJar = true }); assert(e.routed == 0 and printed("off (jar not loaded)"), "noJarOff")
e = setup({ noPZB = true }); assert(#Events.OnZombieUpdate.cbs == 1 and Events.OnZombieUpdate.cbs[1] == e.orig, "noPZButterOff")
e = setup({ routeFails = true }); assert(printed("off (original handler not found)") and Events.OnZombieUpdate.cbs[1] == e.orig, "routeFailsOff")
e = setup({ server = true }); assert(e.routed == 0 and #Events.OnTick.cbs == 0, "dedicatedServerOff")

e = setup()
clock = 5000; fire(Events.OnTick); assert(Events.OnZombieUpdate.cbs[1] ~= e.orig, "no restore while healthy")
e.broken = true
clock = 5500; fire(Events.OnTick); assert(Events.OnZombieUpdate.cbs[1] ~= e.orig, "check is once per second")
clock = 6100; fire(Events.OnTick)
assert(#Events.OnZombieUpdate.cbs == 1 and Events.OnZombieUpdate.cbs[1] == e.orig, "brokenRestores")
assert(printed("off (java handler failed, original restored)"))
Stubs.realPrint("ok")
