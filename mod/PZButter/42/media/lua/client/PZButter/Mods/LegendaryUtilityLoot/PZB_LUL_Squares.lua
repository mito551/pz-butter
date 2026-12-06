if not (PZButter and PZButter.smooth and PZButter.smooth.legendaryutilityloot) then return end
-- PZ Butter fix for Legendary Utility Loot (Plan 35 Task 3). Its square handler only acts on fridges that hold a container, so it now runs only on squares with a container.
-- The target's own handler is moved behind PZ Butter's shared square mask; its body is not touched. With PZ Butter's
-- squareFlagsHelper off the mask has the new bits on every square, so the handler runs everywhere, as the mod ships it.
local done = false
Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local function off(why) print("[PZButter] Legendary Utility Loot: squares off (" .. why .. ")") end
    if isClient() or isServer() then off("multiplayer") return end
    local C, S = PZButter and PZButter.Census, PZButterSquares
    if not (C and S and S.add and S.MASK_CONTAINER) then off("needs PZ Butter handlerCensus and the container bit") return end
    C.finish()
    local fn, why = C.routeByFile("LoadGridsquare", "media/lua/shared/LUL_FridgeBuild.lua")
    if not fn then off("handler not found: " .. tostring(why)) return end
    local mask = S.MASK_CONTAINER
    S.add(mask, fn)
    print("[PZButter] Legendary Utility Loot: square handler via PZButterSquares (mask " .. mask .. ")")
end)
