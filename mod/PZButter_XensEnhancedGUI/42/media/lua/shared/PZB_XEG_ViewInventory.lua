-- View Inventory Animation asks the game's own inventory page whether it is open. XEG keeps that page hidden and shows its own window, so the
-- animation never played. While that mod's tick handler runs, the page it gets is XEG's window whenever that shows the inventory.
local mods = getActivatedMods and getActivatedMods()
if not mods or not (mods:contains("ViewInventoryAnimation") or mods:contains("\\ViewInventoryAnimation")) then return end

local add = Events.OnTick.Add
local real
local function shown(pn)
    if pn ~= 0 or not (XEG and XEG.isOpen and XEG.isOpen("inventory")) then return real(pn) end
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
