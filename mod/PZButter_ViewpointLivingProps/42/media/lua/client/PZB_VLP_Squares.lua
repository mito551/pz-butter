-- PZ Butter: ViewpointLivingProps squares (Plan 13, VLP-2).
-- The target's Campfire and Fireplace scripts walk every object of every loaded and
-- reused square in Lua to find what almost no square has. VLPFix.jar answers both
-- questions in one native look (vlpSquareMask: bit 1 campfire sprite, bit 2 IsoFireplace,
-- 3 on any doubt), and the routed originals run only on squares that have their object.
if not PZButter then return end
if _G.PZBVlpSquaresInstalled then return end
_G.PZBVlpSquaresInstalled = true

local function isFile(path, name)
    if type(path) ~= "string" then return false end
    path = path:gsub("\\", "/"):lower()
    return path == name or path:sub(-(#name + 1)) == "/" .. name
end

local function route(event, name)
    return PZButter.Census.route(event, function(e) return isFile(e.file, name) end)
end

local function install()
    if not PZButter.Census then
        print("[PZButter_ViewpointLivingProps] squares off (needs handlerCensus=true in PZButter.properties)")
        return
    end
    PZButter.Census.finish()
    if type(vlpSquareMask) ~= "function" then
        print("[PZButter_ViewpointLivingProps] squares off (VLPFix.jar not loaded)")
        return
    end
    local campLoad = route("LoadGridsquare", "viewpointlivingpropscampfire.lua")
    local fireLoad = route("LoadGridsquare", "viewpointlivingpropsfireplace.lua")
    local campReuse = route("ReuseGridsquare", "viewpointlivingpropscampfire.lua")
    local fireReuse = route("ReuseGridsquare", "viewpointlivingpropsfireplace.lua")
    if not (campLoad and fireLoad and campReuse and fireReuse) then
        -- put the routed-out ones back; the ones never routed never left their event
        if campLoad then Events.LoadGridsquare.Add(campLoad) end
        if fireLoad then Events.LoadGridsquare.Add(fireLoad) end
        if campReuse then Events.ReuseGridsquare.Add(campReuse) end
        if fireReuse then Events.ReuseGridsquare.Add(fireReuse) end
        print("[PZButter_ViewpointLivingProps] squares off (handlers changed)")
        return
    end
    Events.LoadGridsquare.Add(function(sq)
        local m = vlpSquareMask(sq)
        if m == 1 or m == 3 then campLoad(sq) end
        if m == 2 or m == 3 then fireLoad(sq) end
    end)
    Events.ReuseGridsquare.Add(function(sq)
        local m = vlpSquareMask(sq)
        if m == 1 or m == 3 then campReuse(sq) end
        if m == 2 or m == 3 then fireReuse(sq) end
    end)
    print("[PZButter_ViewpointLivingProps] squares on")
end

Events.OnGameStart.Add(install)
