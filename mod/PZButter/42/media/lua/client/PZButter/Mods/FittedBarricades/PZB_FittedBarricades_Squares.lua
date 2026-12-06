if not (PZButter and PZButter.smooth and PZButter.smooth.fittedbarricades) then return end
-- PZ Butter patch for Fitted Barricades (modopt-24 3.1): the client handler only tracks barricades; the server-side one does nothing outside a server.
-- The target's handler is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBFittedSquares then return end
_G.PZBFittedSquares = true
PZButterSquares.route("PZButter_FittedBarricades", "media/lua/client/FittedBarricades/FB_Client.lua", function()
    return pzbSquareType and pzbSquareType("barricade")
end)

-- FB_Build.lua's square handler returns at its first line unless this is a server: take it off here
Events.OnGameStart.Add(function()
    local C = PZButter.Census
    if isServer() or not C then return end
    C.finish()
    if C.routeByFile("LoadGridsquare", "media/lua/server/FittedBarricades/FB_Build.lua") then
        print("[PZButter_FittedBarricades] server-only square handler removed")
    end
end)
