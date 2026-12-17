-- PZB_SM_ServerScanGate: VSMServer's per-second full-zombie scan asks P.assignZombie and
-- Morph.assignZombie for every managed zombie. The gate stamps each zombie's modData and
-- skips the calls once two consecutive runs changed nothing under the same sandbox
-- generation; A-Life-owned zombies and changed state always run.
dofile("test/lua/stubs.lua")

local modules = {}
function require(name)
    local m = modules[name]
    if m == nil then error("no module " .. tostring(name)) end
    return m
end

local KEY = "ZomboidTest1_HeightCm_v1"
local pp, mp = 0, 0
local perfOn = true

-- fakes mirroring the real modules' write/return shapes
modules.VSMPolicy = {
    KEY = KEY,
    assignZombie = function(z)
        pp = pp + 1
        local md = z.md
        if md.ProjectALifeOwned == true then
            md.ALifeHeight = md.ALifeHeight or 175
            return md.ALifeHeight            -- A-Life path: no KEY write
        end
        if not perfOn then return nil end
        if md.VSM_ZombieProfile ~= nil and md.VSM_ZombieProfileToken == (md.outfit or 0) then
            return md[KEY]                   -- performance pool: KEY already written
        end
        md.VSM_ZombieProfile = "pool"
        md.VSM_ZombieProfileToken = md.outfit or 0
        md.VSM_ZombieProfileSlot = 1
        md[KEY] = md[KEY] or 170
        md.VSM_Details = nil
        return md[KEY]
    end,
}
modules.VSMMorphPolicy = {
    assignZombie = function(z)
        mp = mp + 1
        local md = z.md
        local token = tostring(md.outfit or 0) .. (md.female and ":F" or ":M")
        if md.VSM_MorphZombieToken == token then return end
        md.VSM_MorphZombieToken = token
        md.VSM_BodyShape = 10
        md.VSM_Muscular = 5
    end,
}
modules.VSMZombiePerformance = { enabled = function() return perfOn end }
local profOn = false
modules.VSMZombieProfession = { enabled = function() return profOn end }

SandboxVars = { ViewpointSizeMatters = { ZombieHeight = true, NPCFoo = 1 } }

Events = {
    OnTick = { Add = function(fn) tickFn = fn end },
    OnGameStart = { Add = function() end },
}

function getModInfoByID() return { getModVersion = function() return "0.4.4.1" end } end

PZButter = { smooth = { sizematter = true } }

local P, Morph = modules.VSMPolicy, modules.VSMMorphPolicy
local origP, origM = P.assignZombie, Morph.assignZombie
dofile("mod/PZButter/42/media/lua/shared/PZButter/Mods/SizeMatter/ServerScanGate.lua")
assert(P.assignZombie ~= origP, "P.assignZombie wrapped")
assert(Morph.assignZombie ~= origM, "Morph.assignZombie wrapped")

local function mkZ(outfit, female)
    local z = { md = { outfit = outfit, female = female } }
    function z:getModData() return z.md end
    function z:getPersistentOutfitID() return z.md.outfit or 0 end
    function z:isFemale() return z.md.female == true end
    return z
end

-- a fresh zombie: two real runs (assign + confirm), then the scan skips
local z = mkZ(4001, false)
for _ = 1, 5 do
    local cm = P.assignZombie(z)
    assert(cm == 170, "height answer stable: " .. tostring(cm))
    Morph.assignZombie(z)
end
assert(pp == 2, "P asked twice for an unchanged zombie: " .. pp)
assert(mp == 2, "Morph asked twice for an unchanged zombie: " .. mp)

-- changed outfit: real run, then skip again
z.md.outfit = 4002
P.assignZombie(z)
assert(pp == 3, "a changed outfit runs: " .. pp)
P.assignZombie(z)
assert(pp == 4, "second run confirms: " .. pp)
P.assignZombie(z)
assert(pp == 4, "then skipped again: " .. pp)

-- A-Life-owned zombies always run
local a = mkZ(5001, false)
a.md.ProjectALifeOwned = true
for _ = 1, 4 do P.assignZombie(a) end
assert(pp == 8, "A-Life zombies are never skipped: " .. pp)

-- a sandbox change bumps the generation: the next call runs
tickFn()                                   -- sample is registered; gen bumps on signature change at the 60th tick
for _ = 1, 59 do tickFn() end
assert(pp == 8, "no mid-interval resample: " .. pp)
SandboxVars.ViewpointSizeMatters.ZombieHeight = false
for _ = 1, 60 do tickFn() end              -- sample fires every 60 ticks: gen++ at the next multiple
P.assignZombie(z)
assert(pp == 9, "a generation bump runs the zombie again: " .. pp)

-- performance toggled off: P returns nil and the state change is seen at the next sample
perfOn = false
for _ = 1, 60 do tickFn() end
local bare = mkZ(6001, false)
assert(P.assignZombie(bare) == nil, "perf off answers nil")
assert(pp == 10, "perf-off zombie ran once: " .. pp)
assert(P.assignZombie(bare) == nil, "perf-off zombie answers nil again")
assert(pp == 11, "confirm run after one unchanged answer: " .. pp)
assert(P.assignZombie(bare) == nil, "perf-off zombie answers nil a third time")
assert(pp == 11, "perf-off unchanged zombie is skipped: " .. pp)

-- profession shapes on: until the mod has resolved the zombie's profession it must be asked again
profOn = true
for _ = 1, 60 do tickFn() end
local waiting = mkZ(7001, false)
local before = mp
for _ = 1, 5 do Morph.assignZombie(waiting) end
assert(mp == before + 5, "an unresolved profession is never skipped: " .. (mp - before))
waiting.md.VSM_ProfessionMorphToken = "7001:M"
for _ = 1, 5 do Morph.assignZombie(waiting) end
assert(mp == before + 7, "resolved: confirm, then skip: " .. (mp - before))

Stubs.realPrint("ok")
