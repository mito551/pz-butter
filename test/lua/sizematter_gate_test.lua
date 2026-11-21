dofile("test/lua/stubs.lua")
local F = "mod/PZButter_SizeMatter/42/media/lua/client/PZB_SM_ZombieGate.lua"
local clock = 1000
function getTimestampMs() return clock end
local function mkEvent()
    local e = { cbs = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f end
    e.Remove = function(f) for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end end
    return e
end
local function fire(e, ...) for _, c in ipairs({ unpack(e.cbs) }) do c(...) end end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local function setup(o)
    o = o or {}
    Events.OnGameStart, Events.OnZombieUpdate, Events.OnTick = mkEvent(), mkEvent(), mkEvent()
    function isClient() return o.mp or false end
    function isServer() return false end
    function getModInfoByID() return { getModVersion = function() return o.version or "0.4.3.4" end } end
    SandboxVars = { ViewpointSizeMatters = { ZombiesEnabled = true, ZombieMaxBodyShape = 3 } }
    local env = { log = {}, prof = false, md = {}, id = 5, female = false }
    env.mutate = nil
    local alife = function(z) env.log[#env.log + 1] = "alife"; if env.mutate then env.mutate(z.md) end end
    local morph = function(z) env.log[#env.log + 1] = "morph" end
    env.alife, env.morph = alife, morph
    Events.OnZombieUpdate.Add(alife); Events.OnZombieUpdate.Add(morph)
    require = function(name) assert(name == "VSMZombieProfession") return { enabled = function() return env.prof end } end
    PZButter = nil
    if not o.noPZB then
        PZButter = { Census = { finish = function() end, route = function(event, match)
            assert(event == "OnZombieUpdate")
            if o.oneMissing and match({ file = "/m/42/media/lua/client/VSMMorphZombies.lua" }) then return nil end
            if match({ file = "/m/42/media/lua/shared/VSMALifeEvents.lua" }) then Events.OnZombieUpdate.Remove(alife) return alife end
            if match({ file = "/m/42/media/lua/client/VSMMorphZombies.lua" }) then Events.OnZombieUpdate.Remove(morph) return morph end
        end } }
    end
    Stubs.prints = {}
    dofile(F)
    fire(Events.OnGameStart)
    env.z = { md = env.md, getModData = function(self) return self.md end,
        getPersistentOutfitID = function() return env.id end, isFemale = function() return env.female end }
    env.call = function() env.log = {}; fire(Events.OnZombieUpdate, env.z); return #env.log end
    return env
end

-- the gate samples the sandbox options every 60th tick
local function sampleTick() for _ = 1, 60 do fire(Events.OnTick) end end

local e = setup()
assert(printed("zombie gate on"))
assert(e.call() == 2 and e.call() == 2 and e.call() == 0, "twoRunsThenSkip")
e.call(); assert(e.log[1] == nil)
setup(); local e2 = setup(); e2.call(); assert(e2.log[1] == "alife" and e2.log[2] == "morph", "orderAlifeThenMorph")

e = setup(); e.call(); e.call(); assert(e.call() == 0)
e.id = 6; assert(e.call() == 2, "idChangeRuns")
e = setup(); e.call(); e.call(); e.female = true; assert(e.call() == 2, "sexChangeRuns")
e = setup(); e.call(); e.call(); e.md.VSM_BodyShape = 2; assert(e.call() == 2, "shapeChangedByOthersRuns")
assert(e.call() == 2 and e.call() == 0, "counter restarts")
e = setup(); e.call(); e.call(); e.md.ProjectALifeOwned = true
assert(e.call() == 2 and e.call() == 2, "alifeFlagNeverSkips")

e = setup(); e.call(); e.call(); assert(e.call() == 0)
SandboxVars.ViewpointSizeMatters.ZombieMaxBodyShape = 4; sampleTick()
assert(e.call() == 2, "sandboxChangeRuns")
e = setup(); e.call(); e.call(); SandboxVars.ViewpointSizeMatters = { ZombiesEnabled = true }; sampleTick()
assert(e.call() == 2, "sandboxTableReplacedRuns")

e = setup(); local k = 0
e.mutate = function(md) if k < 2 then k = k + 1; md.VSM_BodyShape = "s" .. k end end
assert(e.call() == 2 and e.call() == 2 and e.call() == 2 and e.call() == 0, "mutatingOriginalDelaysStamp")

e = setup(); e.prof = true; sampleTick()
e.md.VSM_MorphZombieToken = "5:M"
for _ = 1, 5 do assert(e.call() == 2, "professionWaitingNeverStamps") end
e.md.VSM_ProfessionMorphToken = "5:M"
assert(e.call() == 2 and e.call() == 2 and e.call() == 0, "skip after the token matches")
e = setup(); e.prof = true; sampleTick(); e.md.VSM_ZombieProfile = "1:5:x"
assert(e.call() == 2 and e.call() == 2 and e.call() == 0, "poolModeIgnoresProfession")

e = setup({ version = "0.4.3.5" }); assert(printed("zombie gate off") and #Events.OnZombieUpdate.cbs == 2, "wrongVersionOff")
e = setup({ mp = true }); assert(printed("off (multiplayer)") and #Events.OnZombieUpdate.cbs == 2, "multiplayerOff")
e = setup({ noPZB = true }); assert(#Events.OnZombieUpdate.cbs == 2, "noPZButterOff")
e = setup({ oneMissing = true }); assert(printed("handler not found") and #Events.OnZombieUpdate.cbs == 2, "oneRouteMissingRestores")
assert(Events.OnZombieUpdate.cbs[2] == e.alife or Events.OnZombieUpdate.cbs[1] == e.alife)
Stubs.realPrint("ok")
