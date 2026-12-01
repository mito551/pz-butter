-- Test runs only: the Performance Profiler writes Zomboid/Lua/modprofile.json from its window or console. This calls its
-- export every 30 s of game time. The same cost falls on both arms of an A/B.
local EVERY_MS = 30000
local last
Events.OnTickEvenPaused.Add(function()
    local now = getTimestampMs()
    if not last then last = now return end
    if now - last < EVERY_MS then return end
    last = now
    if PerformanceProfiler and PerformanceProfiler.exportAll then
        PerformanceProfiler.exportAll()
    else
        print("[PZB_DevProfileExport] Performance Profiler not loaded")
    end
end)
