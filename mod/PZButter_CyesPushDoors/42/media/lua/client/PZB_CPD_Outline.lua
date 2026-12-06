-- TODO: Variant rounds (V-013)
-- CPD-6: with outlines off and nothing drawn, maintainImpactTargetOutlines is a no-op
-- (clearImpactTargetOutlines loops nothing and replaces an empty table with another empty
-- table), so the per-tick call is skipped instead of dispatched. Hook.lua reads the field
-- at call time, so replacing it here is enough.
require "CyesPushDoors/TargetOutline"

local CPD = CyesPushDoors or {}
local S = CPD.Settings

if CPD.pzbOutlineDone then return end
CPD.pzbOutlineDone = true

local maintain = CPD.maintainImpactTargetOutlines
if type(maintain) ~= "function" or type(S) ~= "table" or type(S.impactTargetOutlineEnabled) ~= "function" then
    print("[PZButter_CyesPushDoors] CPD-6 off (maintainImpactTargetOutlines or settings missing)")
    return
end

-- shortcut: no next() in Kahlua; the empty test is a one-step pairs loop
local function empty(t)
    for _ in pairs(t) do return false end
    return true
end

CPD.maintainImpactTargetOutlines = function(...)
    if not S.impactTargetOutlineEnabled()
            and empty(CPD._impactTargetOutlineByPlayer or {})
            and empty(CPD._forcedOpeningOutlineDoors or {}) then
        return
    end
    return maintain(...)
end
print("[PZButter_CyesPushDoors] CPD-6 on")
