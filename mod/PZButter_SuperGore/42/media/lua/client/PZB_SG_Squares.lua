-- PZ Butter fix for Super Gore: SG-3. One LoadGridsquare handler that returns on squares without world items. Needs PZ Butter.
Events.OnGameStart.Add(function()
    if isClient() or isServer() then print("[PZButter_SuperGore] squares off (multiplayer)") return end
    if not (PZButter and PZButter.Census) then print("[PZButter_SuperGore] squares off (needs PZ Butter handlerCensus)") return end
    if PZButter.sgSquares then return end
    PZButter.Census.finish()
    local function has(e, name)
        return type(e.file) == "string" and e.file:gsub("\\", "/"):find(name, 1, true) ~= nil
    end
    -- keep the registration order the census recorded
    local rank = {}
    for i, e in ipairs(PZButter.Census.list("LoadGridsquare")) do
        if has(e, "media/lua/shared/ZD_Debris.lua") then rank.debris = i end
        if has(e, "media/lua/client/SuperGore_BloodFx.lua") then rank.blood = i end
    end
    local debris = PZButter.Census.route("LoadGridsquare", function(e) return has(e, "media/lua/shared/ZD_Debris.lua") end)
    local blood = PZButter.Census.route("LoadGridsquare", function(e) return has(e, "media/lua/client/SuperGore_BloodFx.lua") end)
    if not (debris and blood) then
        if debris then Events.LoadGridsquare.Add(debris) end
        if blood then Events.LoadGridsquare.Add(blood) end
        print("[PZButter_SuperGore] squares off (handler not found)")
        return
    end
    local first, second = debris, blood
    if (rank.blood or 0) < (rank.debris or 0) then first, second = blood, debris end
    -- each handler on its own, as the game ran them: one failing does not skip the other; the first error of each is printed
    local failed = {}
    local function safe(fn, sq)
        local ok, err = pcall(fn, sq)
        if not ok and not failed[fn] then failed[fn] = true print("[PZButter_SuperGore] square handler error: " .. tostring(err)) end
    end
    local function both(sq) safe(first, sq); safe(second, sq) end
    PZButter.sgSquares = true
    local S = PZButterSquares
    if S and S.add and pzbSquareMask then
        -- the shared square mask answers "any world item?" for all mods in one Java call
        S.add(S.MASK_WORLD_ITEMS, both)
    else
        Events.LoadGridsquare.Add(function(sq)
            local wos = sq:getWorldObjects()
            if wos and wos:size() == 0 then return end
            both(sq)
        end)
    end
    print("[PZButter_SuperGore] squares on")
end)
