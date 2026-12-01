-- PZ Butter patch for Project Viewpoint QOL (modopt-24 3.15). isDayZUiOpen probes several global tables, with a
-- pcall per probe, and is asked many times a frame. Its answer is kept for 50 ms.
require "ProjectViewpointQOL"

local Q = ProjectViewpointQOL
if not (Q and type(Q.isDayZUiOpen) == "function" and getTimestampMs) then
    print("[PZButter_ProjectViewpointQOL] DayZ screen cache off (isDayZUiOpen not found)")
    return
end
if Q.pzbDayZDone then return end
Q.pzbDayZDone = true

local KEEP_MS = 50
local ask = Q.isDayZUiOpen
local at, answer

function Q.isDayZUiOpen()
    local now = getTimestampMs()
    if at and now >= at and now - at < KEEP_MS then return answer end
    answer = ask()
    at = now
    return answer
end

print("[PZButter_ProjectViewpointQOL] DayZ screen cache on")
