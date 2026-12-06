if not (PZButter and PZButter.smooth and PZButter.smooth.fletcher) then return end
-- PZ Butter patch for Fletcher: Archery Overhaul. Its recipe-input check walks every loot
-- distribution table at game start (seconds of Lua, ~2.4 s in one profiled run). It is only
-- read by the compatibility report (F.problems consumers: Diagnostics.lua:148), so it runs
-- once, just before that report. The old 60 s timer fired it inside play as one freeze.
require "Fletcher/Diagnostics"

local F = Fletcher
if not (F and type(F.recipeInputsAtStart) == "function" and type(F.runCompatibilityCheck) == "function") then
    print("[PZButter_Fletcher] recipe check deferral off (target functions not found)")
    return
end
if F.pzbDiagDone then return end
F.pzbDiagDone = true

local run = F.recipeInputsAtStart
local ran

function F.recipeInputsAtStart()
    -- upstream schedules this at OnGameStart; the scan is only read by the report, so wait for it
end

local report = F.runCompatibilityCheck
function F.runCompatibilityCheck(...)
    if not ran then ran = true; run() end
    return report(...)
end

print("[PZButter_Fletcher] recipe check deferred to the compatibility report")
