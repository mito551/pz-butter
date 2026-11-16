-- PZ Butter fix for Hybrid Combat Overhaul: HCO-1. Three projectile handlers ask Java for something before they loop over a list
-- that is nearly always empty. The wrapper looks at the list first. It reads the field on every call, never keeps the table.
local done = false
Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local H = HybridCombat
    if not H then return end
    local function wrap(event, owner, name, getList, label)
        local orig = owner and owner[name]
        if type(orig) ~= "function" then print("[PZButter_HybridCombatOverhaul] " .. label .. " off (function not found)") return end
        local function wrapper(...)
            local l = getList()
            if not l or #l == 0 then return end
            return orig(...)
        end
        Events[event].Remove(orig)
        Events[event].Add(wrapper)
        print("[PZButter_HybridCombatOverhaul] " .. label .. " on")
    end
    wrap("OnPostRender", H, "RenderProjectiles", function() return H.ActiveProjectiles end, "RenderProjectiles")
    wrap("OnTick", H, "UpdateProjectiles", function() return H.ActiveProjectiles end, "UpdateProjectiles")
    local S = H.SecondaryBallistics
    wrap("OnTick", S, "updateProjectiles", function() return S.projectiles end, "SecondaryBallistics.updateProjectiles")
end)
