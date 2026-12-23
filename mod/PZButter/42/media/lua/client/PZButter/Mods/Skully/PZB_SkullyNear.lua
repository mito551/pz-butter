-- SkullysZombieCollision: swap its zombie state reader for one that checks the distance first (pzbutter.SkullyNear).
if not PZButter then return end
Events.OnGameStart.Add(function()
    if PZButter.setting("modEventFilters") and pzbSkullyNear then pzbSkullyNear() end
end)
