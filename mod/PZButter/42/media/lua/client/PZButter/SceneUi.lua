-- PZ Butter dev: devScene=ui and devScene=map. SceneUi.java calls PZButterSceneUi(kind, view) every 5 s with the next
-- view of the cycle; this file opens it through the game's own UI entry points (the same ones a click reaches).
-- Returns true when the view is open, false plus a reason otherwise. Never throws.
if not PZButter then return end

local function equipped()
    local e = ISEquippedItem and ISEquippedItem.instance
    if not e then error("ISEquippedItem has no instance") end
    return e
end

local function press(internal)
    equipped():onOptionMouseDown({ internal = internal }, 0, 0)
end

-- Xen's Enhanced GUI answers the same buttons with its own screens; XEG.dock is the open one
local function xegOpen() return XEG ~= nil and XEG.dock ~= nil end

local function closeUi()
    if xegOpen() and XEG.close then XEG.close(true) end
    local m = MainScreen and MainScreen.instance
    if m and m.mainOptions and m.mainOptions:isVisible() then
        m.mainOptions:setVisible(false)
        m:setVisible(false)
    end
    local e = equipped()
    if e.inventory and e.inventory:getIsVisible() then press("INVENTORY") end
    if e.infopanel and e.infopanel:isVisible() then press("HEALTH") end
    if ISEntityUI and ISEntityUI.IsWindowOpen(0, "HandcraftWindow") then press("CRAFTING") end
    if ISContextMenu and ISContextMenu.get then
        local ok, ctx = pcall(ISContextMenu.get, 0, 0, 0)
        if ok and ctx and ctx.closeAll then ctx:closeAll() end
    end
end

local hops = 0
local DIRS = { { 1, 0 }, { 0, 1 }, { -1, 0 }, { 0, -1 } }
local function hop() -- square loop, 10 jumps a side: each jump loads new chunks
    local p = getPlayer()
    if not p then return false end
    local d = DIRS[math.floor(hops / 10) % 4 + 1]
    hops = hops + 1
    p:setGhostMode(true)
    p:teleportTo(math.floor(p:getX()) + d[1] * 60, math.floor(p:getY()) + d[2] * 60, 0)
    return true
end

local horse
local function mountHorse()
    local p = getPlayer()
    if not p then error("no player") end
    local Riding = require("HorseMod/Riding")
    if Riding.getMount(p) then return true end
    local q = ISTimedActionQueue.getTimedActionQueue(p)
    if horse and q and q.queue and #q.queue > 0 then return true end -- still walking up to it
    if not horse then
        local sq = p:getSquare()
        local def = AnimalDefinitions.getDef("mare")
        horse = addAnimal(getCell(), sq:getX() + 1, sq:getY(), sq:getZ(), "mare", def:getBreeds():get(0), false)
        horse:addToWorld()
        return true
    end
    local pos = require("HorseMod/mounting/MountingUtility").getNearestMountPosition(p, horse, 5)
    if not pos then error("no mount position") end
    require("HorseMod/Mounting").mountHorse(p, horse, pos)
    return true
end

local function openView(view)
    local p = getPlayer()
    if not p then error("no player") end
    closeUi()
    if view == "inventory" then
        press("INVENTORY")
        local pd = getPlayerData(0)
        if pd and pd.lootInventory then pd.lootInventory:refreshBackpacks() end
        return xegOpen() or equipped().inventory:getIsVisible()
    elseif view == "crafting" then
        press("CRAFTING")
        return xegOpen() or ISEntityUI.IsWindowOpen(0, "HandcraftWindow")
    elseif view == "character" then
        press("HEALTH")
        return xegOpen() or equipped().infopanel:isVisible()
    elseif view == "menu" then
        local sq = p:getSquare()
        if not sq then error("no square") end
        local objs = {}
        local list = sq:getObjects()
        for i = 0, list:size() - 1 do objs[#objs + 1] = list:get(i) end
        local x, y = getCore():getScreenWidth() / 2, getCore():getScreenHeight() / 2
        local ctx = ISWorldObjectContextMenu.createMenu(0, objs, x, y) or ISContextMenu.get(0, x, y)
        if not ctx then error("no context menu") end
        ctx:setVisible(true)
        return true
    elseif view == "options" then
        local m = MainScreen.instance
        m:setVisible(true)
        m.mainOptions:toUI()
        m.mainOptions:setVisible(true)
        return m.mainOptions:isVisible()
    end
    error("unknown ui view " .. tostring(view))
end

local PAN = { panN = { 0, -1 }, panE = { 1, 0 }, panS = { 0, 1 }, panW = { -1, 0 } }

local function mapView(view)
    local p = getPlayer()
    if not p then error("no player") end
    if view == "open" then
        if not (ISWorldMap_instance and ISWorldMap_instance:isVisible()) then ISWorldMap.ShowWorldMap(0) end
        return ISWorldMap_instance ~= nil and ISWorldMap_instance:isVisible()
    end
    local m = ISWorldMap_instance
    if not (m and m:isVisible()) then error("map not open") end
    local api = m.mapAPI
    local d = PAN[view]
    if d then
        -- 300 squares from the player, in the view's direction
        api:centerOn(p:getX() + d[1] * 300, p:getY() + d[2] * 300)
    elseif view == "zoomIn" then
        api:setZoom(api:getZoomF() + 2)
    elseif view == "zoomOut" then
        api:setZoom(api:getZoomF() - 2)
    else
        error("unknown map view " .. tostring(view))
    end
    return true
end

function PZButterSceneUi(kind, view)
    local ok, r = pcall(function()
        if view == "close" then
            if kind == "map" then
                if ISWorldMap_instance and ISWorldMap_instance:isVisible() then ISWorldMap.HideWorldMap(0) end
            else
                closeUi()
            end
            return true
        end
        if kind == "map" then return mapView(view) end
        if kind == "hop" then return view == "close" or hop() end
        if kind == "horse" then return view == "close" or mountHorse() end
        return openView(view)
    end)
    if not ok then return false, tostring(r) end
    if not r then return false, view .. " did not open" end
    return true
end
