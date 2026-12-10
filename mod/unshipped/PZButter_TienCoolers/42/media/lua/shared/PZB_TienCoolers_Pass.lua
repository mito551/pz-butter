-- PZ Butter fix for Tien's Coolers: TC-1. The loot window calls CF.processTopLevel for every container
-- button on every refresh, and the window refreshes on square changes - i.e. constantly while moving -
-- so the same untouched inventory is walked over and over within the same game minute. This wrapper
-- skips a container that was already processed in the same game minute (math.floor of
-- CF.worldHours() * 60) with the same item count: the mod's ice and rot bookkeeping works from
-- timestamps (tcLast and friends), so totals are unchanged, only the label/ice state can lag up to
-- one game minute behind an item-for-item swap. A skipped call returns false - "nothing to nudge" -
-- so no duplicate server packet is sent either. The memo is capped at 256 inventories and cleared
-- when full (Kahlua has no weak tables); the count is stored as it is AFTER the pass, so a pass that
-- made or consumed an item is not mistaken for a no-op.
if not TienCoolers then
    print("[PZButter_TienCoolers] pass off (TienCoolers not loaded)")
    return
end
pcall(require, "TienCoolers/TienCooler_Shared")

local CF = TienCoolers
if CF.pzbPass then return end
if not CF.processTopLevel then
    print("[PZButter_TienCoolers] pass off (processTopLevel not found)")
    return
end
CF.pzbPass = true

local orig = CF.processTopLevel
local memo = {}
local memoN = 0

function CF.processTopLevel(inventory)
    if inventory == nil then return orig(inventory) end
    local ok, size = pcall(function() return inventory:getItems():size() end)
    if not ok or size == nil then return orig(inventory) end
    local okH, minute = pcall(function() return math.floor(CF.worldHours() * 60) end)
    if not okH then return orig(inventory) end

    local m = memo[inventory]
    if m and m.minute == minute and m.size == size then
        return false   -- already processed this game minute with this many items
    end
    local r = orig(inventory)
    -- the size after the pass: a bag made or consumed mid-pass counts as a real change
    local ok2, size2 = pcall(function() return inventory:getItems():size() end)
    if not ok2 then size2 = size end
    if m == nil then
        if memoN >= 256 then
            memo = {}
            memoN = 0
        end
        memo[inventory] = { minute = minute, size = size2 }
        memoN = memoN + 1
    else
        m.minute, m.size = minute, size2
    end
    return r
end

print("[PZButter_TienCoolers] pass on")
