if not (PZButter and PZButter.smooth and PZButter.smooth.viewpointvisibleloot) then return end
-- PZ Butter patch for Viewpoint Visible Loot (modopt-24 3.1): its square handler only acts on objects whose sprite it claims.
-- The target's handler is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBVisibleLootSquares then return end
_G.PZBVisibleLootSquares = true
PZButterSquares.route("PZButter_ViewpointVisibleLoot", "media/lua/client/VisibleLootKK.lua", function()
    local claimed = VisibleLootData and VisibleLootData.claimed
    return pzbSquareSprites and claimed and pzbSquareSprites("PZButter_ViewpointVisibleLoot", claimed)
end)
