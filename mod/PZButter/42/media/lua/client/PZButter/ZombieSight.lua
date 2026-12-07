-- zombieSight is built into PZ Butter. If the Zombie Visibility Fix mod is also on, take its handlers off so each zombie is decided once.
-- It adds them in its own OnGameStart, so this waits for the first tick after that.
Events.OnGameStart.Add(function()
    local function retire()
        Events.OnTick.Remove(retire)
        local zvf = ZombieVisibilityFix
        if not (zvf and zvf.events) then return end
        for name, fn in pairs(zvf.events) do
            if name ~= "OnGameStart" and Events[name] then Events[name].Remove(fn) end
        end
        print("[PZButter] Zombie Visibility Fix is not needed with PZ Butter: its handlers are off")
    end
    Events.OnTick.Add(retire)
end)
