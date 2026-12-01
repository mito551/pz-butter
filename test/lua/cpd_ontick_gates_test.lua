-- C1: updateDoorCrowdBlockedFeedback and updatePendingZombieDamage run only while their
-- Core-owned tables (_doorCrowdRenderPulses / _pendingZombieDamage) are non-empty; a pairs
-- scan is the emptiness test. Core.lua owns both tables (writes there, a wholesale clear
-- REPLACES the _doorCrowdRenderPulses reference), so the gate reads them fresh each tick.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter_CyesPushDoors/42/media/lua/shared/CyesPushDoors/Hook.lua"
function require() end
local noop = function() end
local lists = {}
local nilFields = { _doorCrowdRenderPulses = true, _pendingZombieDamage = true,
    _contextKeyCrowdSuppression = true, _pendingDoorOpens = true,
    _localInteractionIntents = true }
Events = setmetatable({}, { __index = function(t, k)
    lists[k] = lists[k] or {}
    local e = { Add = function(f) lists[k][#lists[k] + 1] = f end, Remove = noop }
    rawset(t, k, e); return e end })
CyesPushDoors = setmetatable({}, { __index = function(_, k)
    if nilFields[k] then return nil end
    return noop end })
local CD = CyesPushDoors
function getModInfoByID() return nil end

CD._hookTick = 0
local crowdCalls, zombieCalls = 0, 0
CD.updateDoorCrowdBlockedFeedback = function() crowdCalls = crowdCalls + 1 end
CD.updatePendingZombieDamage = function() zombieCalls = zombieCalls + 1 end

dofile(F)
assert(#lists.OnTick == 1, "onTick registered")
local tick = lists.OnTick[1]

-- empty tables: neither updater may be called
for _ = 1, 5 do tick() end
assert(crowdCalls == 0, "idle crowd: got " .. crowdCalls)
assert(zombieCalls == 0, "idle zombie: got " .. zombieCalls)

-- a crowd pulse: the updater runs, the zombie updater still does not
CD._doorCrowdRenderPulses = { k = { remaining = 3 } }
tick()
assert(crowdCalls == 1, "crowd runs while non-empty: got " .. crowdCalls)
assert(zombieCalls == 0, "zombie stays idle: got " .. zombieCalls)

-- Core's clear replaces the reference: the gate must follow the fresh value
CD._doorCrowdRenderPulses = nil
tick()
assert(crowdCalls == 1, "crowd idle again after the clear: got " .. crowdCalls)

-- pending zombie damage: the zombie updater runs
CD._pendingZombieDamage = { z = { attempts = 1 } }
tick()
assert(zombieCalls == 1, "zombie runs while non-empty: got " .. zombieCalls)
assert(crowdCalls == 1, "crowd stays idle: got " .. crowdCalls)
CD._pendingZombieDamage = nil
tick()
assert(zombieCalls == 1, "zombie idle again: got " .. zombieCalls)
Stubs.realPrint("ok")
