if not (PZButter and PZButter.smooth and PZButter.smooth.fletcher) then return end
-- PZ Butter fix for Fletcher: G3 adapter. FletchLookRefresh.lua's LoadGridsquare handler returns on squares without world
-- items; the shared square mask (one Java call for all mods) answers that before Lua is entered.
Events.OnGameStart.Add(function()
    local C, S = PZButter.Census, PZButterSquares
    if not (C and S and S.add and Fletcher and Fletcher.onSquareLoaded) then print("[PZButter_Fletcher] squares off (needs PZ Butter handlerCensus)") return end
    if PZButter.fletcherSquares then return end
    C.finish()
    local orig = C.route("LoadGridsquare", function(e)
        return type(e.file) == "string" and e.file:gsub("\\", "/"):lower():find("/client/fletcher/fletchlookrefresh.lua", 1, true) ~= nil
    end)
    if not orig then print("[PZButter_Fletcher] squares off (handler not found)") return end
    PZButter.fletcherSquares = true
    S.add(S.MASK_WORLD_ITEMS, function(sq) Fletcher.onSquareLoaded(sq) end)
    print("[PZButter_Fletcher] squares on")
end)
