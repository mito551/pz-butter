if not (PZButter and PZButter.smooth and PZButter.smooth.convlargegates) then return end
-- PZ Butter patch for Convenience Large Gates (modopt-24 3.1): its square handler only looks at special objects.
-- The target's handler is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBConvGatesSquares then return end
_G.PZBConvGatesSquares = true
PZButterSquares.route("PZButter_ConvenienceLargeGates", "media/lua/server/ConvGates_Server.lua", PZButterSquares.MASK_SPECIAL)
