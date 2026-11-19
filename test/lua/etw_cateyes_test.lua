-- ETW-2: the cat eyes sum. Loads the fix mod's ETW_ByTimeClient.lua override and checks:
--  1. without etwCatEyesSum (no jar / Java error) the original 61x61 Lua loop runs over a 5x5
--     stub grid and records exactly the expected progress;
--  2. with etwCatEyesSum present the override takes the Java path and records its result;
--  3. the stub grid is also the reference for the Java-side arithmetic check (tools/test/CatEyesCheck.java):
--     13 visible squares, uniform contribution, so every iteration order sums to the identical double.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/etw_cateyes_test.lua$", "")
if root == "" then root = "." end

local any = {}
setmetatable(any, {__index = function() return any end, __call = function() return any end})

-- events the override registers on
local ev, fired = {}, {}
local function event(name)
    local cbs = {}
    ev[name] = {
        Add = function(fn) cbs[#cbs + 1] = fn end,
        Remove = function(fn) for i = #cbs, 1, -1 do if cbs[i] == fn then table.remove(cbs, i) end end end,
        fire = function(...) for i = 1, #cbs do cbs[i](...) end end,
        n = function() return #cbs end,
    }
    return ev[name]
end
Events = {}
setmetatable(Events, {__index = function(t, name) return event(name) end})
for _, n in ipairs{"OnTick", "EveryOneMinute", "OnZombieDead", "OnCreatePlayer", "OnPlayerDeath"} do event(n) end

local NS = 0.5
local NIGHT_VISION, EAGLE_EYED = "NightVision", "EagleEyed"
CharacterTrait = { NIGHT_VISION = NIGHT_VISION, EAGLE_EYED = EAGLE_EYED }
SandboxVars = { EvolvingTraitsWorld = { CatEyesCounter = 100000, DisableAllDynamicTraits = false } }
getClimateManager = function() return { getNightStrength = function() return NS end } end

local modData = { CatEyesCounter = 0 }
local player = {
    getPlayerNum = function() return 0 end,
    getX = function() return 10.2 end, getY = function() return 10.2 end, getZ = function() return 0 end,
    isInARoom = function() return true end,
    hasTrait = function(_, t) return false end,
    getUsername = function() return "p" end,
}
getPlayer = function() return player end
sendClientCommand = function() end
local GameMode = { SP = 0, MP_CLIENT = 1, MP_SERVER = 2 }
package.loaded.ETW_CommonFunctions = {
    GameMode = GameMode,
    gameMode = function() return GameMode.SP end,
    gameModeSafeguard = function() return true end,
    log = function() end,
    getETWModData = function() return modData end,
    playersList = function(p) return { p } end,
}
package.loaded.ETW_CommonLogicChecks = {
    CatEyesShouldExecute = function() return true end,
    OlympianShouldExecute = function() return false end,
}
package.loaded.ETW_PerfTick = dofile(root .. "/mod/PZButter_EvolvingTraitsWorld/42/media/lua/shared/ETW_PerfTick.lua")
etwPerfTickRegister, etwPerfTickUnregister, etwPerfMinuteRegister, etwPerfMinuteUnregister = nil, nil, nil, nil

-- the 5x5 stub grid around (10,10): square exists there, visible iff (dx+dy) is even (13 of 25)
-- light level 0.1f: Kahlua shows the game's float as exactly this double, and it is not
-- representable, so the Java side must do the penalty in double (not float) to match
local LIGHT = 0.10000000149011612 -- == (double) 0.1f
local function stubSquare(dx, dy)
    return {
        isCanSee = function(_, playerNum) assert(playerNum == 0); return (dx + dy) % 2 == 0 end,
        getLightLevel = function() return LIGHT end,
        isInARoom = function() return false end,
    }
end
local fetches = 0
getSquare = function(x, y, z)
    fetches = fetches + 1
    local fx, fy = math.floor(x), math.floor(y)
    if z == 0 and fx >= 8 and fx <= 12 and fy >= 8 and fy <= 12 then return stubSquare(fx - 10, fy - 10) end
    return nil
end

local override = root .. "/mod/PZButter_EvolvingTraitsWorld/42/media/lua/client/ETW_ByTimeClient.lua"
assert(dofile(override) == nil, "the override is a copy of the target file, which returns nothing")
ev.OnCreatePlayer.fire(0, player) -- registers catEyes (through the minute lane when ETW-3 is in)
assert(ev.EveryOneMinute.n() == 1, "catEyes registered on the minute (via the ETW_PerfTick fallback)")

-- 1. no jar: the original loop over the stub grid. 13 visible squares, each
--    0.5 * (1 - 0.10000000149011612) * 0.01 * 1 * 1, summed in the loop's own order.
--    Uniform terms make the sum independent of iteration order, and the non-representable
--    light pins the arithmetic to doubles. tools/test/CatEyesCheck.java pins the same constant.
local CATEYES_SUM = 0.058499999903142468
modData.CatEyesCounter = 0
ev.EveryOneMinute.fire()
local luaSum = modData.CatEyesCounter
assert(fetches == 61 * 61, "the fallback walked the full 61x61 grid, got " .. fetches)
assert(luaSum == CATEYES_SUM, "fallback loop sum changed: " .. string.format("%.17g", luaSum))

-- 2. jar present: the override takes the Java path and records its result
etwCatEyesSum = function(p, radius, nightStrength, hasEagleEyed)
    assert(p == player and radius == 30 and nightStrength == NS and hasEagleEyed == false, "catEyes call shape")
    return { sum = 0.125, visible = 7 }
end
modData.CatEyesCounter = 0
ev.EveryOneMinute.fire()
assert(modData.CatEyesCounter == 0.125, "java path records etwCatEyesSum().sum")

-- 3. jar error: nil -> the original loop
etwCatEyesSum = function() return nil end
modData.CatEyesCounter = 0
ev.EveryOneMinute.fire()
assert(modData.CatEyesCounter == luaSum, "nil from Java falls back to the Lua loop")

-- 4. gaining Cat Eyes takes catEyes off the minute lane it was registered on (jar present)
local lane = {}
etwPerfMinuteRegister = function(fn) lane[#lane + 1] = fn end
etwPerfMinuteUnregister = function(fn) for i = #lane, 1, -1 do if lane[i] == fn then table.remove(lane, i) end end end
ev.OnCreatePlayer.fire(0, player)
assert(#lane == 1, "catEyes on the lane")
package.loaded.ETW_CommonFunctions.processTraitChange = function() return true end
modData.CatEyesCounter = SandboxVars.EvolvingTraitsWorld.CatEyesCounter
lane[1]()
assert(#lane == 0, "catEyes still on the minute lane after the trait was gained")

print("etw_cateyes_test: ok")
