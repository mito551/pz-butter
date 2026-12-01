-- Dev only: Performance Profiler has no export at quit, and a devScene run quits from Java. Export every 20 s of
-- real time from the first OnTick; the last report is at most 20 s older than the quit. The exports are equal in
-- both arms of an A/B, so their cost does not bias it.
local EVERY_MS, nextMs = 20000, nil
Events.OnTick.Add(function()
    local P = PerformanceProfiler
    if not (P and P.exportAll) then return end
    local now = getTimestampMs()
    if not nextMs then nextMs = now + EVERY_MS return end
    if now < nextMs then return end
    nextMs = now + EVERY_MS
    pcall(P.exportAll)
end)
