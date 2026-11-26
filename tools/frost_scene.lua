-- Dev only: the Frost Revolution test scene (spec 2026-11-25-opt-3732755978, section 7). Never shipped.
-- Install for a run (the next `./build.sh --install` removes it):
--   install -D tools/frost_scene.lua ~/Zomboid/mods/PZButter_FrostRevolution/42/media/lua/client/PZB_FrostScene.lua
-- SP / host only: objects made on a dedicated server's client do not sync.
-- Numpad 7 = fill the enclosed space you stand in (vanilla room, basement room or player-built shed).
-- Numpad 9 = report that space and your inventory to console.txt.
-- By hand: hang a carcass on a butcher hook, link the second room in PFR's control panel,
-- build the shed with the debug build cheat, light one oven with food in it.
local CRATES, PER_CRATE, BAG_FOOD = 20, 20, 5
local TAG, FOOD, BAG, CRATE = "PZB_frostScene", "Base.Steak", "Base.Bag_DuffelBag", "carpentry_01_19"
local UNIT, TARGET_C = "pfr_tileset_01_8", -18   -- running, facing south

local M = {}
_G.PZB_FrostScene = M

local function say(s) print("[PZB_FROST_SCENE] " .. s) end

local function squaresAround(sq)
    local room, out = sq:getRoom(), {}
    if room then
        local l = room:getSquares()
        for i = 0, l:size() - 1 do out[#out + 1] = l:get(i) end
        return out, "room"
    end
    local region = sq:getIsoWorldRegion()
    if not (region and region:isPlayerRoom()) then return out, "none" end
    local seen, i = { [sq] = true }, 1
    out[1] = sq
    while out[i] and #out < 2000 do
        for _, dir in ipairs({ "n", "s", "w", "e" }) do
            local nb = PFR.adjacentSquare(out[i], dir)
            if nb and not seen[nb] and nb:getIsoWorldRegion() == region then seen[nb] = true; out[#out + 1] = nb end
        end
        i = i + 1
    end
    return out, "shed"
end

local function addFood(cnt, n) for _ = 1, n do cnt:AddItem(FOOD) end end

function M.fill()
    local p = getPlayer()
    local here = p:getCurrentSquare()
    local squares, kind = squaresAround(here)
    if kind == "none" then return say("fill refused: not in a room or a finished player-built shed") end
    local free = {}
    for _, sq in ipairs(squares) do
        local objs = sq:getObjects()
        for i = 0, objs:size() - 1 do
            if objs:get(i):getModData()[TAG] then return say("fill refused: this space is already filled") end
        end
        if sq ~= here and sq:isFree(false) then free[#free + 1] = sq end
    end
    if #free < 3 then return say("fill refused: needs 3 free squares, found " .. #free) end

    local unit = IsoObject.new(free[1], UNIT)
    local md = unit:getModData()
    md[TAG], md.PFR_isColdUnit, md.PFR_on, md.PFR_targetTemp, md.PFR_currentTemp = true, true, true, TARGET_C, TARGET_C
    free[1]:AddTileObject(unit)
    PFR.ColdRoomSystem.registerCU(unit)

    -- one square stays for the floor bag; small spaces get fewer crates
    local crates = math.min(CRATES, #free - 2)
    for c = 1, crates do
        local sq = free[c + 1]
        local box = IsoThumpable.new(getCell(), sq, CRATE, false, {})
        box:setIsContainer(true)
        box:getContainer():setType("crate")
        box:getContainer():setCapacity(50)
        box:getModData()[TAG] = true
        sq:AddTileObject(box)
        addFood(box:getContainer(), PER_CRATE)
        if c == 1 then addFood(box:getContainer():AddItem(BAG):getInventory(), BAG_FOOD) end
    end
    addFood(free[crates + 2]:AddWorldInventoryItem(BAG, 0.5, 0.5, 0):getInventory(), BAG_FOOD)
    say(string.format("filled %s: %d squares, %d crates, %d food (+%d in a crate bag, +%d in a floor bag)%s",
        kind, #squares, crates, crates * PER_CRATE, BAG_FOOD, BAG_FOOD,
        #squares < 300 and "; under 300 squares" or ""))
end

-- food / frozen / drifting per place; "drifting" uses the governor sentinel's own test
local function tally(rows, key, cnt, depth)
    local r = rows[key]
    if not r then r = { food = 0, frozen = 0, drift = 0, boxes = 0, pinned = 0 }; rows[key] = r end
    r.boxes = r.boxes + 1
    if cnt:getCustomTemperature() ~= 0 then r.pinned = r.pinned + 1 end
    local items = cnt:getItems()
    for i = 0, items:size() - 1 do
        local it = items:get(i)
        if instanceof(it, "Food") then
            r.food = r.food + 1
            if it:isFrozen() then
                r.frozen = r.frozen + 1
                if it:getFreezingTime() ~= 0 or it:getHeat() > 0.5 then r.drift = r.drift + 1 end
            end
        elseif instanceof(it, "InventoryContainer") and depth < 4 then
            tally(rows, key == "crate" and "bag in crate" or key, it:getInventory(), depth + 1)
        end
    end
end

function M.report()
    local p = getPlayer()
    local here = p:getCurrentSquare()
    local squares, kind = squaresAround(here)
    local rows = {}
    for _, sq in ipairs(squares) do
        local objs = sq:getObjects()
        for i = 0, objs:size() - 1 do
            local o = objs:get(i)
            local cnt = o:getContainer()
            if cnt then
                local key = instanceof(o, "IsoStove") and (o:Activated() and "lit stove" or "unlit stove")
                    or (o:getModData()[TAG] and "crate" or "other container")
                tally(rows, key, cnt, 0)
            end
        end
        local world = sq:getWorldObjects()
        for i = 0, world:size() - 1 do
            local it = world:get(i):getItem()
            if instanceof(it, "InventoryContainer") then tally(rows, "floor bag", it:getInventory(), 1) end
        end
    end
    tally(rows, "carried", p:getInventory(), 0)
    local gov = _G.PZB_FR and _G.PZB_FR.state
    local offs = {}
    for step, why in pairs(gov and gov.off or {}) do offs[#offs + 1] = step .. " (" .. why .. ")" end
    say(string.format("report: %s, %d squares, room temp %s, sentinel trips %s, off: %s", kind, #squares,
        tostring(PFR.RoomScan.getActiveColdRoomTemp(here, false)), tostring(gov and gov.trips),
        #offs > 0 and table.concat(offs, "; ") or "none"))
    local keys = {}
    for k in pairs(rows) do keys[#keys + 1] = k end
    table.sort(keys)
    for _, k in ipairs(keys) do
        local r = rows[k]
        say(string.format("  %s: food %d, frozen %d, drifting %d, containers pinned %d/%d", k, r.food, r.frozen, r.drift, r.pinned, r.boxes))
    end
    return rows
end

if Events and Events.OnKeyPressed then
    Events.OnKeyPressed.Add(function(key)
        if key == Keyboard.KEY_NUMPAD7 then M.fill() elseif key == Keyboard.KEY_NUMPAD9 then M.report() end
    end)
end
