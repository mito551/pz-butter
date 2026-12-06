if not (PZButter and PZButter.smooth and PZButter.smooth.livewater) then return end
-- PZ Butter patch for Live Water (modopt-24 3.1): its sprinkler handler only acts on objects whose sprite is in its parts catalogue.
-- The target's handler is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBLiveWaterSquares then return end
_G.PZBLiveWaterSquares = true
PZButterSquares.route("PZButter_LiveWater", "media/lua/client/LiveWater/LWT_SprinklerJet.lua", function()
    local parts = LiveWater and LiveWater.Parts
    return pzbSquareSprites and parts and parts.bySprite and pzbSquareSprites("PZButter_LiveWater", parts.bySprite)
end)
