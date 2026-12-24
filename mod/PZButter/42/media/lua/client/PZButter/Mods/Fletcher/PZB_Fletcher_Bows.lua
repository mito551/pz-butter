if not (PZButter and PZButter.smooth and PZButter.smooth.fletcher) then return end
-- PZ Butter patch for Fletcher: the few zombies its zombieBowsStep looks at each tick are looked at in one Java call.
-- Only a tick with a zombie that carries one of the mod's back items runs the mod's own step.
Events.OnGameStart.Add(function()
    local function off(why) print("[PZButter_Fletcher] zombie bow look off (" .. why .. ")") end
    local F, slice = Fletcher, pzbFletcherSlice
    if not slice then return off("jar not loaded") end
    if not (F and type(F.BACK_SPRITES) == "table" and type(F.ZOMBIE_SPRITE_MS) == "number") then return off("target tables not found") end
    if F.pzbBowsDone then return end
    if not PZButter.Fix.owns(F, "zombieBowsStep", "Fletcher/Bow.lua") then return end
    F.pzbBowsDone = true
    local stock = F.zombieBowsStep
    function F.zombieBowsStep()
        local cursor = F.zombieBowCursor
        local looked = slice(cursor, F.ZOMBIE_SPRITE_MS, F.BACK_SPRITES)
        if looked < 0 then return stock() end
        cursor = cursor + looked
        F.zombieBowCursor = cursor > 1000000 and 0 or cursor
        return 0
    end
    print("[PZButter_Fletcher] zombie bow look on")
end)
