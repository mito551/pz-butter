-- CD-12: the per-square corpse handler leaves Events.LoadGridsquare only once the Java scan has run.
local function run(scanRan)
    local removed, start = nil, {}
    local repair = function() end
    _G.CompanionDogs = { repairRagdollCorpses = repair }
    _G.cdCorpseScanRan = scanRan ~= nil and function() return scanRan end or nil
    _G.Events = {
        LoadGridsquare = { Remove = function(f) removed = f end },
        OnGameStart = { Add = function(f) start[#start + 1] = f end },
    }
    local realRequire, realPrint = require, print
    _G.require, _G.print = function() end, function() end
    dofile("42/media/lua/server/PZB_CD_CorpseSquares.lua")
    assert(removed == nil, "removed before the game started")
    for _, f in ipairs(start) do f() end
    _G.require, _G.print = realRequire, realPrint
    return removed == repair
end
assert(run(true), "scan ran: handler must be removed")
assert(not run(false), "scan never ran: handler must stay")
assert(not run(nil), "no jar (dedicated server): handler must stay")
print("corpse_harness ok")
