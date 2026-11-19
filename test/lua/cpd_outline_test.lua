-- CPD-6: outline upkeep skipped at once when outlines are off and both state tables are empty.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter_CyesPushDoors/42/media/lua/client/PZB_CPD_Outline.lua"
function require() end

local calls, enabled = 0, false
CyesPushDoors = {
    Settings = { impactTargetOutlineEnabled = function() return enabled end },
    _impactTargetOutlineByPlayer = {},
    _forcedOpeningOutlineDoors = {},
    maintainImpactTargetOutlines = function() calls = calls + 1 end,
}
local doors = CyesPushDoors._forcedOpeningOutlineDoors
dofile(F)

local wrapped = CyesPushDoors.maintainImpactTargetOutlines
assert(Stubs.prints[#Stubs.prints] == "[PZButter_CyesPushDoors] CPD-6 on", "install log")

-- off + empty: original not called, and the original's table replacement (an allocation)
-- did not happen: the doors table keeps its identity
for _ = 1, 5 do wrapped() end
assert(calls == 0, "offAndEmptySkips")
assert(CyesPushDoors._forcedOpeningOutlineDoors == doors, "noAllocationWhenSkipped")

-- off + a non-empty table: the original runs (and clears it)
doors[getPlayer and 1 or 1] = { kind = "door" }
enabled, calls = false, 0
wrapped()
assert(calls == 1, "offWithEntriesCallsOriginal")

-- on: the original runs even when everything is empty
enabled, calls = true, 0
CyesPushDoors._impactTargetOutlineByPlayer[3] = { targets = {} }
wrapped()
assert(calls == 1, "onCallsOriginal")

-- install once: a second load must not re-wrap
dofile(F)
assert(CyesPushDoors.maintainImpactTargetOutlines == wrapped, "installOnce")

-- the off-reason path: a CPD table without the function (early-returned target file)
Stubs.prints = {}
CyesPushDoors = { Settings = {} }
dofile(F)
assert(#Stubs.prints == 1 and Stubs.prints[1]:find("CPD%-6 off", 1, false), "offReasonLogged")
assert(CyesPushDoors.maintainImpactTargetOutlines == nil, "offLeavesFieldAlone")
Stubs.realPrint("ok")
