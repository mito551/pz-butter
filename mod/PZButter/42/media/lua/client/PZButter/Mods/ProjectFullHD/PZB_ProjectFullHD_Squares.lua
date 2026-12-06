if not (PZButter and PZButter.smooth and PZButter.smooth.projectfullhd) then return end
-- PZ Butter fix for True 3D Items (ProjectFullHD): PFHD-1. Its LoadGridsquare handler decides per square whether
-- anything is taken; with the Environment option off (its default) a square without world items does nothing there -
-- the object loop runs only when the mod already holds objects, and freshly loaded objects are never held, and the
-- render-offset heal lives inside the item loop. The shared square mask (one Java call for all mods) answers
-- "any world item on this square" before the target's Lua is entered. With Environment on the handler is put back
-- unchanged: the object loop then matters on every square. An option flip mid-session is covered by the target's own
-- policy sweep over LOADED_EXTENT. The census took the handler out of Events.LoadGridsquare; the target's withdraw()
-- Remove on it is then a no-op, but the closure itself returns when the mod disabled itself, so withdrawal still works.
pcall(require, "ProjectFullHD/ProjectFullHD")

Events.OnGameStart.Add(function()
    if PZButter.projectFullHDSquares then return end
    local C, S = PZButter.Census, PZButterSquares
    if not (C and C.finish and C.route and S and S.add and S.MASK_WORLD_ITEMS) then
        print("[PZButter_ProjectFullHD] squares off (needs PZ Butter handlerCensus)")
        return
    end
    local environmentOn   -- false: mask applies; true or nil: handler re-added unchanged
    local okOpt, opt = pcall(function()
        return PZAPI.ModOptions:getOptions("ProjectFullHD"):getOption("environment")
    end)
    if okOpt and opt then
        local okV, v = pcall(function() return opt:getValue() end)
        if okV then environmentOn = (v == true) end
    end
    C.finish()
    local orig = C.route("LoadGridsquare", function(e)
        return type(e.file) == "string" and e.file:gsub("\\", "/"):lower():find("/projectfullhd/projectfullhd.lua", 1, true) ~= nil
    end)
    if not orig then
        print("[PZButter_ProjectFullHD] squares off (handler not found)")
        return
    end
    PZButter.projectFullHDSquares = true
    if environmentOn == false then
        S.add(S.MASK_WORLD_ITEMS, orig)
        print("[PZButter_ProjectFullHD] squares on")
    elseif environmentOn == true then
        Events.LoadGridsquare.Add(orig)
        print("[PZButter_ProjectFullHD] squares off (environment on)")
    else
        Events.LoadGridsquare.Add(orig)
        print("[PZButter_ProjectFullHD] squares off (option unreadable)")
    end
end)
