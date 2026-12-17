if not (PZButter and PZButter.smooth and PZButter.smooth.livewater) then return end
-- PZ Butter patch for Live Water (modopt-24 3.1): its sprinkler handler only acts on objects whose sprite is in its parts catalogue.
-- The target's handler is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.add) then return end
if _G.PZBLiveWaterSquares then return end
_G.PZBLiveWaterSquares = true
-- The file returns its table, so the handler is taken from there, not from the handler census: a profiler that wraps
-- Events makes the census see every handler as the profiler's, and the handler then stayed on every square.
local Jet = require "LiveWater/LWT_SprinklerJet"
Events.OnGameStart.Add(function()
    local function off(why) print("[PZButter_LiveWater] squares off (" .. why .. ")") end
    local handler = type(Jet) == "table" and Jet.onLoadGridsquare
    if not handler then off("sprinkler handler not found") return end
    local parts = LiveWater and LiveWater.Parts
    local bits = pzbSquareSprites and parts and parts.bySprite and pzbSquareSprites("PZButter_LiveWater", parts.bySprite)
    if type(bits) ~= "number" or bits <= 0 then off("no mask bit for this handler") return end
    Events.LoadGridsquare.Remove(handler)
    PZButterSquares.add(bits, handler)
    print("[PZButter_LiveWater] squares on (mask " .. bits .. ")")
end)
