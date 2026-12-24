next = nil  -- the game's Kahlua has no next(); keep the test honest
-- CD-11: stride three per-tick server functions while idle.
--   bringActiveOnTeleport: every 4th tick; passes through on a tile change or while a
--     bring is pending (TELEPORT_BRING_TRIES counts calls, Presence.lua, so the pending
--     window is mirrored here and armed by any tile change).
--   tickHostile: every 2nd tick while no hostile record is active (an active record
--     steps every tick; the scan is the only observable).
--   tickFallGuard: every 2nd tick, never on the slow-lane tick.
--   srv.hd.tick and srv.hd.down are restored: the shipped override had dropped them.
dofile("test/lua/stubs.lua")
function require() end
function isClient() return false end
function getGameTime() return { getWorldAgeHours = function() return 100 end } end
Events.EveryOneMinute = { Add = function() end, Remove = function() end }

CompanionDogs = {}
local CD = CompanionDogs
CD.calls = {}
CD.pz = function(key, fn, a, b)
    CD.calls[key] = (CD.calls[key] or 0) + 1
    return fn(a, b)
end
CD.evAdd = function(ev, fn) ev.Add(fn) end
CD.perfTickEnd = function() end
CD.perfSample = function() end
CD.perfCount = function() end
CD.perfGauge = function() end
CD.dogReg = { dogs = { "dog1" } }   -- busy
CD.DOG_REG_TICKS = 1000
CD.FOLLOW_TICK_INTERVAL = 1000
CD.COMPANION_TICK_INTERVAL = 5      -- slow lane on ticks 5, 10, 15, ...
CD.hdSet = {}
CD.hdDownCount = 1                   -- a downed dog: the srv.hd.down gate passes
CD.TELEPORT_BRING_TRIES = 4         -- short mirror window so the stride resurfaces in-test
CD.TELEPORT_JUMP_MIN, CD.RV_INTERIOR_MIN_X, CD.RV_INTERIOR_MIN_Y = 6, 22500, 12000
CD.ownerKey = function() return "k" end
CD.kennelGlobalGet = function() return nil end
CD.playerData = function() return {} end

local HANDLERS = {
    "rebuildDogRegIfChanged", "processAnimClears", "tickMountedDogs", "tickFenceHops",
    "tickFenceSteer", "tickFollowSteer", "tickFenceLandPush", "tickLandGlide",
    "tickLandStream", "tickCareWatch", "tickFallGuard", "tickGunGuard", "tickCompanionFire",
    "maintainFollowers", "maintainCombat", "tickCarriedGuard", "tickNetAuthority",
    "tickDenseSync", "tickFollowStream", "eachPlayerSlice", "processNearbyDogs",
    "reapPhantomCompanions", "zdmgSweep", "tickCompanionInvincible", "tickVet",
    "tickBreedingApproach", "tickGestation", "tickPassiveBreeding", "tickMaturation",
    "pruneFireState", "tickAdoptOrphans", "healOwnerRenames", "purgeDeadRecords", "repairOwnership", "repairSplitIdentity",
    "reclaimKennelFromGlobal", "recoverStashedDogs", "recoverOfflineStashes",
    "recoverCarriedDogs", "recoverTraileredDogs", "reapClonesCellWide", "tickCareDogs",
    "reconcileOwnerPresence", "tickHostile", "hdTickDowned",
    "kennelBuryTombstones",
}
for _, h in ipairs(HANDLERS) do CD[h] = function() end end
CD.bringCalls = {}
CD.bringActiveOnTeleport = function(p) CD.bringCalls[p.id] = (CD.bringCalls[p.id] or 0) + 1 end

local PLAYERS = {}
local function mkPlayer(id)
    local p = { id = id, x = 100.2, y = 200.7 }
    function p:getX() return self.x end
    function p:getY() return self.y end
    PLAYERS[#PLAYERS + 1] = p
    return p
end
CD.eachLocalPlayer = function(fn) for _, p in ipairs(PLAYERS) do fn(p) end end

dofile("mod/PZButter_CompanionDogs/42/media/lua/server/CompanionDogs_Companion.lua")
local tick
for _, cb in ipairs(Events.OnTick.callbacks) do
    if cb ~= CD.perfTickEnd then tick = cb end
end
assert(tick, "companionTick registered")

local function calls(key) return CD.calls[key] or 0 end
local function run(n) for _ = 1, n do tick() end end

-- (A) fallguard: every 2nd tick, never on the slow-lane tick (5, 10, ...)
run(10)
assert(calls("srv.fallguard") == 4, "fallguard stride: got " .. calls("srv.fallguard"))
-- ticks 1,3 run; 2,4 skip; 5 slow-lane skip; 7,9 run; 6,8,10 skip

-- (B) hostile: srv.hd.tick is called at all (restored), every 2nd tick while dormant
CD.hdSet = { a = { st = "dormant" }, b = { st = "dormant" } }
CD.calls["srv.hd.tick"] = nil
CD.calls["srv.hd.down"] = nil
run(10)
assert(calls("srv.hd.tick") == 5, "hd.tick stride: got " .. calls("srv.hd.tick"))
assert(calls("srv.hd.down") == 10, "hd.down every tick (restored): got " .. calls("srv.hd.down"))

-- active record: every tick
CD.hdSet.a.st = "chase"
CD.calls["srv.hd.tick"] = nil
run(10)
assert(calls("srv.hd.tick") == 10, "hd.tick runs every tick while a record is active: got " .. calls("srv.hd.tick"))

-- (C) bring: static player runs every 4th tick; a jump passes through and arms
-- the pending window (TELEPORT_BRING_TRIES = 4 calls), then the stride resumes
local p1 = mkPlayer("p1")
run(6)                                -- burn in: first-seen arm + pending window
CD.calls, CD.bringCalls = {}, {}
run(12)
assert(CD.bringCalls.p1 == 3, "idle bring every 4th tick: got " .. tostring(CD.bringCalls.p1))
-- any 12 consecutive ticks hold exactly three n % 4 == 1

p1.x = 130.9   -- a jump on the next tick
CD.calls, CD.bringCalls = {}, {}
run(6)
assert(CD.bringCalls.p1 == 1 + 4,
    "a jump passes through, then the pending window runs every tick: got " .. tostring(CD.bringCalls.p1))
-- change tick (1) + four pending ticks

CD.calls, CD.bringCalls = {}, {}
run(8)
assert(CD.bringCalls.p1 == 2, "stride resumes after the window: got " .. tostring(CD.bringCalls.p1))
-- any 8 consecutive ticks hold exactly two n % 4 == 1

-- (D) a step to the next tile passes through once and keeps the stride; a second static player keeps its own phase
local p2 = mkPlayer("p2")
CD.calls, CD.bringCalls = {}, {}
run(8)
assert(CD.bringCalls.p1 == 2, "p1 still strides: got " .. tostring(CD.bringCalls.p1))
p2.x = p2.x + 2
CD.calls, CD.bringCalls = {}, {}
run(8)
assert(CD.bringCalls.p2 >= 2 and CD.bringCalls.p2 <= 3, "one call for the step, the rest strided: got " .. tostring(CD.bringCalls.p2))

-- (E) the kill switch restores the unstrided behaviour
CompanionDogs = nil
CD_PerfPatchConfig = { tickStride = false }
CompanionDogs = {}
local CD2 = CompanionDogs
for k, v in pairs(CD) do if k ~= "calls" then CD2[k] = v end end
CD2.calls = {}
CD2.pz = function(key, fn, a, b)
    CD2.calls[key] = (CD2.calls[key] or 0) + 1
    return fn(a, b)
end
CD2.dogReg = { dogs = { "dog1" } }
CD2.hdSet = { a = { st = "dormant" } }
CD2.hdDownCount = 1
CD2.bringCalls = {}
CD2.bringActiveOnTeleport = function(p)
    CD2.bringCalls[p.id] = (CD2.bringCalls[p.id] or 0) + 1
end
local p3 = mkPlayer("p3")
local players3 = PLAYERS; PLAYERS = { p3 }
dofile("mod/PZButter_CompanionDogs/42/media/lua/server/CompanionDogs_Companion.lua")
local tick2
for _, cb in ipairs(Events.OnTick.callbacks) do
    if cb ~= CD2.perfTickEnd then tick2 = cb end
end
local function calls2(key) return CD2.calls[key] or 0 end
for _ = 1, 6 do tick2() end
assert(calls2("srv.fallguard") == 6, "switch off: fallguard every tick, slow lane included: got " .. calls2("srv.fallguard"))
assert(calls2("srv.hd.tick") == 6, "switch off: hd.tick every tick: got " .. calls2("srv.hd.tick"))
assert(CD2.bringCalls.p3 == 6, "switch off: bring every tick: got " .. tostring(CD2.bringCalls.p3))
PLAYERS = players3
Stubs.realPrint("ok")
