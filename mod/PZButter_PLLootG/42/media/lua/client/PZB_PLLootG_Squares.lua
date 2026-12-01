-- PZ Butter fix for Paw Low Loot Guns (Plan 35 Task 3). Its square handler only looks at containers and items on the ground, so it now runs only on squares that have either.
-- The target's own handler is moved behind PZ Butter's shared square mask; its body is not touched. With PZ Butter's
-- squareFlagsHelper off the mask has the new bits on every square, so the handler runs everywhere, as the mod ships it.
local done = false
Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local function off(why) print("[PZButter] PLLootG: squares off (" .. why .. ")") end
    if isClient() or isServer() then off("multiplayer") return end
    local C, S = PZButter and PZButter.Census, PZButterSquares
    if not (C and S and S.add and S.MASK_CONTAINER) then off("needs PZ Butter handlerCensus and the container bit") return end
    C.finish()
    local fn, why = C.routeByFile("LoadGridsquare", "media/lua/server/items/PLLootG_KnownCompatibilityServer.lua")
    if not fn then off("handler not found: " .. tostring(why)) return end
    local mask = S.MASK_CONTAINER + S.MASK_WORLD_ITEMS
    S.add(mask, fn)
    print("[PZButter] PLLootG: square handler via PZButterSquares (mask " .. mask .. ")")
end)
