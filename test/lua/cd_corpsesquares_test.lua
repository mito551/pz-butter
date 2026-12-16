-- CD-12: the corpse-repair LoadGridsquare handler is removed once the Java per-chunk scan has run
-- (cdCorpseScanRan), stays registered without it, and nothing happens without Companion Dogs.
-- (Rewritten 2026-12-17: the old test covered the PZButterSquares static-movers routing CD-12 replaced.)
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter_CompanionDogs/42/media/lua/server/PZB_CD_CorpseSquares.lua"
function require() end

local function clear()
    local cbs = Events.LoadGridsquare.callbacks
    for i = #cbs, 1, -1 do cbs[i] = nil end
    local gs = Events.OnGameStart.callbacks
    for i = #gs, 1, -1 do gs[i] = nil end
end
local function printed(text)
    for _, line in ipairs(Stubs.prints) do if line:find(text, 1, true) then return true end end
    return false
end
local function start() for _, cb in ipairs(Events.OnGameStart.callbacks) do cb() end end

-- (1) no Companion Dogs: nothing registered, one line says why
clear()
CompanionDogs = nil
dofile(PATCH)
assert(printed("corpse scan off (CompanionDogs not loaded)"), "staying off is logged")
assert(#Events.OnGameStart.callbacks == 0, "no Companion Dogs: no start handler")

-- (2) the Java scan did not run: the Lua handler stays
clear()
local handler = function() end
CompanionDogs = { repairRagdollCorpses = handler }
Events.LoadGridsquare.Add(handler)
cdCorpseScanRan = function() return false end
dofile(PATCH)
start()
assert(Stubs.count("LoadGridsquare", handler) == 1, "scan did not run: handler stays")
assert(printed("corpse scan off (Java scan did not run)"), "fallback is logged")

-- (3) the Java scan ran: the Lua handler goes
clear()
Events.LoadGridsquare.Add(handler)
cdCorpseScanRan = function() return true end
dofile(PATCH)
start()
assert(Stubs.count("LoadGridsquare", handler) == 0, "scan ran: handler removed")
assert(printed("corpse scan on (Java, per chunk)"), "success is logged")
print("cd_corpsesquares_test: ok")
