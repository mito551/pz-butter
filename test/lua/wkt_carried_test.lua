local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/wkt_carried_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")

function require(name) return nil end

local clock = 0
getTimestampMs = function() return clock end

-- real isCarriedBy from the target, so the filter is the target's own
local WORKSHOP = os.getenv("PZ_WORKSHOP")
    or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
dofile(WORKSHOP .. "/3784348098/mods/WhoseKeyIsThis/42/media/lua/shared/WKT_Shared.lua")

local inv = {}   -- the player's inventory; the outermost container of carried items

local function mkItem(name, carried)
    return {
        name = name,
        getOutermostContainer = function(self) if carried then return inv end end,
        getWorldItem = function(self) if not carried then return {} end end,
        getContainer = function(self) return inv end,
    }
end

local ringCarried = mkItem("ringCarried", true)
local ringOnFloor = mkItem("ringOnFloor", false)   -- in the snapshot, not carried
local pagerCarried = mkItem("pagerCarried", true)

local player = { getInventory = function(self) return inv end }

-- originals, shaped like the target's scans and counted
local ringsCalls, pagersCalls, refreshCalls, invalidateCalls, performCalls = 0, 0, 0, 0, 0
WKT.Hotwire = {}
local Hotwire = WKT.Hotwire
WKT.getPlayerKeyRings = function(playerObj)
    ringsCalls = ringsCalls + 1
    local out = {}
    if playerObj == nil then return out end
    for _, it in ipairs({ ringCarried, ringOnFloor }) do
        if WKT.isCarriedBy(playerObj, it) then out[#out + 1] = it end
    end
    return out
end
Hotwire.pagers = function(playerObj)
    pagersCalls = pagersCalls + 1
    local out = {}
    if playerObj == nil then return out end
    if WKT.isCarriedBy(playerObj, pagerCarried) then out[#out + 1] = pagerCarried end
    return out
end
Hotwire.invalidate = function() invalidateCalls = invalidateCalls + 1 end
WKT.refreshPointers = function() refreshCalls = refreshCalls + 1 end
ISInventoryTransferAction = { perform = function(self) performCalls = performCalls + 1 end }

-- the jar: one call answers all three lists
local carriedCalls = 0
wktCarried = function(c)
    assert(c == inv, "snapshot must pass the container")
    carriedCalls = carriedCalls + 1
    return { keys = {}, rings = { ringCarried, ringOnFloor }, pagers = { pagerCarried } }
end

dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_Carried.lua")

-- install-once
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_Carried.lua")
assert(carriedCalls == 0, "install-once guard failed")

-- no jar: the originals run, and the result is theirs
wktCarried = nil
local r = WKT.getPlayerKeyRings(player)
assert(ringsCalls == 1 and carriedCalls == 0)
assert(#r == 1 and r[1] == ringCarried, "isCarriedBy filter kept")
local p = Hotwire.pagers(player)
assert(pagersCalls == 1 and #p == 1 and p[1] == pagerCarried)
wktCarried = function(c)
    carriedCalls = carriedCalls + 1
    return { keys = {}, rings = { ringCarried, ringOnFloor }, pagers = { pagerCarried } }
end

-- with the jar: one snapshot answers both consumers within the TTL
assert(#WKT.getPlayerKeyRings(player) == 1 and carriedCalls == 1 and ringsCalls == 1,
    "snapshot replaces the ring scan; isCarriedBy still filters")
assert(#Hotwire.pagers(player) == 1 and carriedCalls == 1 and pagersCalls == 1,
    "the pagers question shares the snapshot")
assert(#WKT.getPlayerKeyRings(player) == 1 and carriedCalls == 1, "memo serves repeats")

-- TTL expiry re-snapshots
clock = clock + 251
assert(#WKT.getPlayerKeyRings(player) == 1 and carriedCalls == 2)

-- an inventory transfer clears the memo (the plan's test case)
local action = {}
ISInventoryTransferAction.perform(action)
assert(performCalls == 1, "the original perform ran")
assert(#WKT.getPlayerKeyRings(player) == 1 and carriedCalls == 3, "transfer must clear the memo")

-- so do Hotwire.invalidate and WKT.refreshPointers, both passing through
Hotwire.invalidate()
assert(invalidateCalls == 1)
assert(#Hotwire.pagers(player) == 1 and carriedCalls == 4, "invalidate must clear the memo")
WKT.refreshPointers()
assert(refreshCalls == 1)
assert(#WKT.getPlayerKeyRings(player) == 1 and carriedCalls == 5,
    "refreshPointers must clear the memo")

-- no player: the originals' answer
assert(#WKT.getPlayerKeyRings(nil) == 0 and ringsCalls == 2)
assert(#Hotwire.pagers(nil) == 0 and pagersCalls == 2)

assert(Stubs.prints[1] == "[PZButter_WhoseKeyIsThis] WKT-12 on",
    "install line missing: " .. tostring(Stubs.prints[1]))

Stubs.realPrint("wkt_carried_test ok")
