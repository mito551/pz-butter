dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/SizeMatter/ZombieGate.lua"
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
    function getModInfoByID() return { getModVersion = function() return o.version or "0.4.4.1" end } end
    SandboxVars = { ViewpointSizeMatters = { ZombiesEnabled = true, ZombieMaxBodyShape = 3 } }
    local env = { log = {}, prof = false, md = {}, id = 5, female = false }
    env.mutate = nil
    -- the two modules whose field the mod's callers look up at call time; the handlers go through the field like the real ones
    local Morph = { assignZombie = function(z) env.log[#env.log + 1] = "body"; if env.mutate then env.mutate(z.md) end end }
    local Height = { assignZombie = function(z) env.log[#env.log + 1] = "height"; return env.cm end }
    env.Height, env.Morph, env.cm = Height, Morph, 180
    local alife = function(z) env.log[#env.log + 1] = "alife" end
    local morph = function(z) env.log[#env.log + 1] = "morph"; Morph.assignZombie(z) end
    env.alife, env.morph = alife, morph
    env.opts = { ZombieTombBodies = false }
    VSMZombieModelState = o.state or { enabled = false, tomb = false }
    env.models = function(z) env.log[#env.log + 1] = "models" end
    if o.models then Events.OnZombieUpdate.Add(env.models) end
    env.vsmRuns = 0
    env.vsm = function() env.vsmRuns = env.vsmRuns + 1 end
    if o.vsm then Events.OnTick.Add(env.vsm) end
    Events.OnZombieUpdate.Add(alife); Events.OnZombieUpdate.Add(morph)
    require = function(name)
        if name == "VSMPolicy" then return not o.noModule and Height or nil end
        if name == "VSMMorphPolicy" then return Morph end
        if name == "VSMControls" then return { options = function() return env.opts end } end
        assert(name == "VSMZombieProfession") return { enabled = function() return env.prof end }
    end
    PZButter = nil
    if not o.noPZB then
        PZButter = { smooth = { sizematter = true }, smGateStride = o.stride or 1, Census = { finish = function() end, route = function(event, match)
            if event == "OnTick" then
                if o.vsm and match({ file = "/m/42/media/lua/server/VSMServer.lua" }) then Events.OnTick.Remove(env.vsm) return env.vsm end
                return nil
            end
            assert(event == "OnZombieUpdate")
            if o.oneMissing and match({ file = "/m/42/media/lua/client/VSMMorphZombies.lua" }) then return nil end
            if match({ file = "/m/42/media/lua/shared/VSMALifeEvents.lua" }) then Events.OnZombieUpdate.Remove(alife) return alife end
            if match({ file = "/m/42/media/lua/client/VSMMorphZombies.lua" }) then Events.OnZombieUpdate.Remove(morph) return morph end
            if o.models and match({ file = "/m/42/media/lua/client/VSMZombieModels.lua" }) then Events.OnZombieUpdate.Remove(env.models) return env.models end
        end } }
    end
    Stubs.prints = {}
    dofile(F)
    fire(Events.OnGameStart)
    env.z = { md = env.md, getModData = function(self) return self.md end,
        getPersistentOutfitID = function() env.ids = (env.ids or 0) + 1; return env.id end, isFemale = function() return env.female end }
    env.scan = function() env.log = {}; local cm = Height.assignZombie(env.z); local n = #env.log; Morph.assignZombie(env.z); return n, #env.log - n, cm end
    env.call = function() env.log = {}; fire(Events.OnZombieUpdate, env.z); return #env.log end
    return env
end

-- the gate samples the sandbox options every 60th tick
local function sampleTick() for _ = 1, 60 do fire(Events.OnTick) end end

local e = setup()
assert(printed("zombie gate on"))
assert(e.call() == 1 and e.log[1] == "body" and e.call() == 1 and e.call() == 0, "twoRunsThenSkip")
e.ids = 0; e.call(); assert(e.ids == 1, "outfitIdOncePerCheck")

e = setup(); local h, b1 = e.scan(); local h2, b2 = e.scan()
assert(h == 1 and b1 == 1 and h2 == 1 and b2 == 1)
local h3, b3, cm = e.scan(); assert(h3 == 0 and b3 == 0 and cm == 180, "scanUsesMemoAndReturnsTheHeight")
e.md.ZomboidTest1_HeightCm_v1 = 170
h3, b3 = e.scan(); assert(h3 == 1 and b3 == 0, "heightAndBodySeparate")
e = setup(); e.cm = nil; e.scan(); e.scan(); h3, b3, cm = e.scan(); assert(h3 == 0 and cm == nil, "nilReturnIsRemembered")
e = setup(); e.scan(); e.cm = 190; e.scan(); h3 = e.scan(); assert(h3 == 1, "changedReturnCountsAsAChange")

e = setup(); e.call(); e.call(); assert(e.call() == 0)
e.id = 6; assert(e.call() == 1, "idChangeRuns")
e = setup(); e.call(); e.call(); e.female = true; assert(e.call() == 1, "sexChangeRuns")
e = setup(); e.call(); e.call(); e.md.VSM_BodyShape = 2; assert(e.call() == 1, "foreignWriteReRuns")
assert(e.call() == 1 and e.call() == 0, "counter restarts")

-- pool mode: both originals write every field, so a foreign height write re-runs the body one too
e = setup(); e.md.VSM_ZombieProfile = "1:5:x"; e.scan(); e.scan()
h3, b3 = e.scan(); assert(h3 == 0 and b3 == 0)
e.md.ZomboidTest1_HeightCm_v1 = 160; h3, b3 = e.scan(); assert(h3 == 1 and b3 == 1, "poolHeightWriteReRunsBoth")
e = setup(); e.call(); e.call(); e.md.VSM_ZombieProfile = "1:5:x"; assert(e.call() == 1, "enteringPoolModeReRuns")

e = setup(); e.call(); e.call(); e.md.ProjectALifeOwned = true
assert(e.call() == 3 and e.call() == 3, "alifeNeverMemoized")
assert(e.log[1] == "alife" and e.log[2] == "morph" and e.log[3] == "body", "orderAlifeThenMorph")
h3, b3 = e.scan(); local h4, b4 = e.scan(); assert(h3 == 1 and b3 == 1 and h4 == 1 and b4 == 1, "alifeScanNeverMemoized")

e = setup(); e.call(); e.call(); assert(e.call() == 0)
SandboxVars.ViewpointSizeMatters.ZombieMaxBodyShape = 4; sampleTick()
assert(e.call() == 1, "sandboxChangeRuns")
e = setup(); e.call(); e.call(); SandboxVars.ViewpointSizeMatters = { ZombiesEnabled = true }; sampleTick()
assert(e.call() == 1, "sandboxTableReplacedRuns")

e = setup(); local k = 0
e.mutate = function(md) if k < 2 then k = k + 1; md.VSM_BodyShape = "s" .. k end end
assert(e.call() == 1 and e.call() == 1 and e.call() == 1 and e.call() == 0, "mutatingOriginalDelaysStamp")

e = setup(); e.prof = true; sampleTick()
e.md.VSM_MorphZombieToken = "5:M"
for _ = 1, 5 do assert(e.call() == 1, "professionWaitingNeverStamps") end
e.scan(); e.scan(); h3, b3 = e.scan(); assert(h3 == 0 and b3 == 1, "waitingStopsOnlyTheBodyMemo")
e.md.VSM_ProfessionMorphToken = "5:M"
assert(e.call() == 1 and e.call() == 1 and e.call() == 0, "skip after the token matches")
e = setup(); e.prof = true; sampleTick(); e.md.VSM_ZombieProfile = "1:5:x"
assert(e.call() == 1 and e.call() == 1 and e.call() == 0, "poolModeIgnoresProfession")

-- a stamp saved by another session does not count: gen starts at the install time
e = setup(); e.call(); e.call(); local saved = e.md; clock = clock + 5000
e = setup(); for key, v in pairs(saved) do e.md[key] = v end
assert(e.call() == 1, "stampFromAnEarlierSessionRuns")

-- SM-3: the model handler is skipped while Size Matters' model state is off and its Tomb option matches the state
e = setup({ models = true }); e.call(); e.call()
for _ = 1, 3 do assert(e.call() == 0, "modelsSkippedWhileDisabled") end
e.md.ProjectALifeOwned = true; assert(e.call() == 3 and e.log[3] == "body", "alifeZombieAlsoSkipsModels")
e = setup({ models = true, state = { enabled = true, tomb = false } }); e.call(); e.call()
assert(e.call() == 1 and e.log[1] == "models", "modelsRunWhileEnabled")
e = setup({ models = true }); e.call(); e.call(); assert(e.call() == 0)
VSMZombieModelState.enabled = true; sampleTick(); assert(e.call() == 1 and e.log[1] == "models", "enabledLaterRuns")
e = setup({ models = true }); e.call(); e.call(); e.opts.ZombieTombBodies = true; sampleTick()
assert(e.call() == 1 and e.log[1] == "models", "optionMismatchRuns")
VSMZombieModelState.tomb = true; sampleTick(); assert(e.call() == 0, "optionMatchesAgainSkips")
e = setup({ models = true, state = false }); VSMZombieModelState = nil; sampleTick(); e.call(); e.call()
assert(e.call() == 1 and e.log[1] == "models", "noStateRuns")
e = setup(); assert(#Events.OnZombieUpdate.cbs == 1, "noModelsRouteGateOnly")

-- SM-4: VSMServer's per-tick scan is called every 20th tick, the first one on the first tick
e = setup({ vsm = true }); assert(#Events.OnTick.cbs == 1, "scanRoutedOut")
fire(Events.OnTick); assert(e.vsmRuns == 1, "scanOnFirstTick")
for _ = 1, 19 do fire(Events.OnTick) end; assert(e.vsmRuns == 1, "scanSkipsBetween")
fire(Events.OnTick); assert(e.vsmRuns == 2, "scanEvery20th")
e = setup(); fire(Events.OnTick); assert(e.vsmRuns == 0 and #Events.OnTick.cbs == 1, "noScanHandlerNoCall")

e = setup({ noModule = true }); assert(printed("module not found") and #Events.OnZombieUpdate.cbs == 2, "moduleMissingOff")
e = setup({ version = "0.4.5" }); assert(printed("zombie gate off") and #Events.OnZombieUpdate.cbs == 2, "wrongVersionOff")
e = setup({ mp = true }); assert(printed("off (multiplayer)") and #Events.OnZombieUpdate.cbs == 2, "multiplayerOff")
e = setup({ noPZB = true }); assert(#Events.OnZombieUpdate.cbs == 2, "noPZButterOff")
e = setup({ oneMissing = true }); assert(printed("handler not found") and #Events.OnZombieUpdate.cbs == 2, "oneRouteMissingRestores")
assert(Events.OnZombieUpdate.cbs[2] == e.alife or Events.OnZombieUpdate.cbs[1] == e.alife)
Stubs.realPrint("ok")

-- stride: a zombie whose memo held twice is looked at once in STRIDE updates; a change shows at the next look
e = setup({ stride = 3 }); e.call(); e.call()
e.ids = 0
assert(e.call() == 0 and e.call() == 0 and e.ids == 0, "two updates skip without reading the outfit id")
assert(e.call() == 0 and e.ids == 1, "the next one is a real memo check")
e.call(); e.call(); assert(e.call() == 0 and e.ids == 2, "and again after STRIDE updates")
e.id = 9; e.call(); e.call(); assert(e.call() == 1, "a change is seen within STRIDE updates")
assert(e.call() == 1, "after a change the memo needs a second real run")
assert(e.call() == 0 and e.call() == 0 and e.call() == 0, "then it skips and holds again")
e = setup({ stride = 3 }); e.call(); e.call(); e.md.ProjectALifeOwned = true
assert(e.call() == 3, "an A-Life zombie never skips")
print("ok sizematter stride")
