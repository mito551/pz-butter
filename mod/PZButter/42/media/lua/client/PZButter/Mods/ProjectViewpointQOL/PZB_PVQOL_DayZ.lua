if not (PZButter and PZButter.smooth and PZButter.smooth.projectviewpointqol) then return end
-- PZ Butter patch for Project Viewpoint QOL (modopt-24 3.15). isDayZUiOpen probes several global tables, with a
-- pcall per probe, and is asked many times a frame. Its answer is kept for 50 ms, with a stock comparison every 32 calls.
require "ProjectViewpointQOL"

local Q = ProjectViewpointQOL
if not (Q and type(Q.isDayZUiOpen) == "function" and getTimestampMs) then
    print("[PZButter_ProjectViewpointQOL] DayZ screen cache off (isDayZUiOpen not found)")
    return
end
if Q.pzbDayZDone then return end
if not PZButter.Fix.owns(Q, "isDayZUiOpen", "ProjectViewpointQOL.lua") then return end
Q.pzbDayZDone = true

local KEEP_MS = 50
local ask = Q.isDayZUiOpen
local nowFn = getTimestampMs
local at, answer, checkIn = nil, nil, 32
local hasTickEvent = Events and Events.OnTickEvenPaused and Events.OnTickEvenPaused.Add ~= nil
local tickNow = nil
if hasTickEvent then
    Events.OnTickEvenPaused.Add(function() tickNow = nil end)
end

function Q.isDayZUiOpen()
    checkIn = checkIn - 1
    local now = tickNow
    if now == nil then
        now = nowFn()
        if hasTickEvent then tickNow = now end
    end
    local cached = at ~= nil and now >= at and now - at < KEEP_MS
    if checkIn <= 0 then
        checkIn = 32
        local fresh = ask()
        if cached and fresh ~= answer then
            Q.isDayZUiOpen = ask
            print("[PZButter_ProjectViewpointQOL] DayZ screen cache off (answer changed)")
            return fresh
        end
        answer, at = fresh, now
        return fresh
    end
    if cached then return answer end
    answer, at = ask(), now
    return answer
end

print("[PZButter_ProjectViewpointQOL] DayZ screen cache on")
