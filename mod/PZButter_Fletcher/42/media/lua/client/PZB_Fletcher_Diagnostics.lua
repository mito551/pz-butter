if not PZButter then return end
-- PZ Butter patch for Fletcher: Archery Overhaul (modopt-24 1.9). Its recipe-input check runs while the game
-- starts. It only files problems for the compatibility report, so it is run about a minute into the game, or
-- before the report if the Mod Options button is used earlier. The target's own functions do the work.
require "Fletcher/Diagnostics"

local F = Fletcher
if not (F and type(F.recipeInputsAtStart) == "function" and type(F.runCompatibilityCheck) == "function" and getTimestampMs) then
    print("[PZButter_Fletcher] recipe check deferral off (target functions not found)")
    return
end
if F.pzbDiagDone then return end
F.pzbDiagDone = true

local DELAY_MS = 60000
local run = F.recipeInputsAtStart
local due   -- time to run at; nil: nothing is pending

local onTick
local function flush()
    if not due then return end
    due = nil
    Events.OnTick.Remove(onTick)
    run()
end

function onTick()
    if due and getTimestampMs() >= due then flush() end
end

function F.recipeInputsAtStart()
    if not due then Events.OnTick.Add(onTick) end
    due = getTimestampMs() + DELAY_MS
end

local report = F.runCompatibilityCheck
function F.runCompatibilityCheck(...)
    flush()
    return report(...)
end

print("[PZButter_Fletcher] recipe check deferred to one minute into the game")
