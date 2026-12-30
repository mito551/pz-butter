-- View Inventory Animation asks the game's own inventory page whether it is open. XEG keeps that page hidden and shows its own window, so the
-- animation never played. While that mod's tick handler runs, the page it gets is XEG's window whenever that shows the inventory.
local mods = getActivatedMods and getActivatedMods()
if not mods or not (mods:contains("ViewInventoryAnimation") or mods:contains("\\ViewInventoryAnimation")) then return end

local add = Events.OnTick.Add
local real

-- A bag is worn and Hands-On Interactions animates it: then the pockets stay out of it. That mod gives up for the rest of the opening once something
-- is used or a bag is changed, and the pockets would take over; so it is told to start again as soon as the character is free.
local function bagOut(pn)
    local INV = HandsOn and HandsOn.Inventory
    local st = INV and INV._state and INV._state[pn]
    if not (st and st.open and INV.kindFor and INV.canStart and HandsOn.opt and HandsOn.opt("AnimateInventory", true)) then return false end
    if st.active and st.kind ~= "Pockets" then return true end
    local player = getSpecificPlayer(pn)
    local kind = INV.kindFor(player)
    if kind == "Pockets" then return false end
    -- the bag pose hides what the hands hold: something taken in hand since the bag came out keeps it away
    local first, second = player:getPrimaryHandItem(), player:getSecondaryHandItem()
    if first and first ~= st.primary or second and second ~= st.secondary then return true end
    -- not while a bag is still being taken off, and a time limit the player set is kept
    if INV.canStart(player) and HandsOn.opt("InventoryRummageSeconds", 0) == 0 then st.kind, st.armed = kind, true end
    return true
end

local function shown(pn)
    if pn ~= 0 or not (XEG and XEG.isOpen and XEG.isOpen("inventory")) then return real(pn) end
    if bagOut(pn) then return nil end
    local D = XEG.Docking
    if not (D and D.active and D.active()) then return XEG.dock end
    -- Docking layout: XEG.dock has no size, every panel is a frame of its own. The one under the mouse, but never the loot panel.
    for key, f in pairs(D.frames) do
        if key ~= "inv_vicinity" and f.pd.screen == "inventory" and not f.hidden and f:isMouseOver() then return f end
    end
    return D.inventoryFrame()
end

-- Its client file sets the global VIA first and then adds this one handler; every handler before and after that goes through as it is.
local done
local function watch(f)
    if done or not VIA then return add(f) end
    done = true
    if Events.OnTick.Add == watch then Events.OnTick.Add = add end      -- not when somebody (PZ Butter's HandlerCensus) wrapped it since
    return add(function(tick)
        real = getPlayerInventory
        getPlayerInventory = shown
        local ok, err = pcall(f, tick)
        getPlayerInventory = real
        if not ok then error(err) end
    end)
end
Events.OnTick.Add = watch
