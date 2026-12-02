-- Dev only, for attended play: Performance Profiler has no export at quit. exportAll costs 35-480 ms, so it is not run
-- every 20 s (that was visible as hitches); press F10 to export (before quitting), plus a safety export every 10 minutes.
local EVERY_MS, nextMs = 600000, nil
local function export(why)
    local P = PerformanceProfiler
    if not (P and P.exportAll) then return end
    pcall(P.exportAll)
    print("[PZB_DevProfileExportKey] exported (" .. why .. ")")
end
Events.OnKeyPressed.Add(function(key) if key == Keyboard.KEY_F10 then export("F10") end end)
Events.OnTick.Add(function()
    local now = getTimestampMs()
    if not nextMs then nextMs = now + EVERY_MS return end
    if now < nextMs then return end
    nextMs = now + EVERY_MS
    export("timer")
end)
