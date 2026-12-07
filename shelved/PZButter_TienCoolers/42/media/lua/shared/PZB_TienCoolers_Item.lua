-- PZ Butter fix for Tien's Coolers: TC-2. CF.processItem classifies every item it touches, twice per
-- item per refresh (the loot window refreshes on every square change while moving): getFullType twice via
-- CF.isCoolerBag and CF.icePower, and - the part that grows saves - getModData on every plain item, which
-- CREATES and attaches an empty saved table on each item the walk reaches even when nothing is freezing or
-- catching (tickFreezing reads md.tcFreezing first, tcCatch/tcFreezing are nil, it returns at once).
-- This replacement classifies by fullType once through a memo, keeps Base.Coldpack option-dependent through
-- CF.icePower (its power depends on the sandbox option, so it is never memoized), and reads ModData only
-- when the item already has some (hasModData): a plain item without ModData was a no-op in the original
-- apart from creating the empty table, so skipping it is the same result with a smaller save.
--
-- The original counts the walk's work in a file-local (passWork/noteWork) that CF.processTopLevel resets
-- and reads; the count gates the server nudge, so it has to stay truthful. This file keeps its own counter
-- (same three spots as the original), and CF.processTopLevel becomes a thin wrapper: it resets the
-- counter, calls the original - whose walk reaches CF.processItem as a field, so it counts here - and
-- returns the counter's truth, which is exactly what the original's dead counter can no longer say.
if not TienCoolers then
    print("[PZButter_TienCoolers] item off (TienCoolers not loaded)")
    return
end
pcall(require, "TienCoolers/TienCooler_Shared")

local CF = TienCoolers
if CF.pzbItem then return end
CF.pzbItem = true

-- fullType -> "cooler" | "ice" | "other". Rebuilt at game start: another mod may add cooler bags or
-- cold sources at load or in an OnGameStart handler (the tables are the mod's documented extension
-- points), and the sandbox may change what CF.opt answers.
local kindMemo = {}
Events.OnGameStart.Add(function()
    kindMemo = {}
end)

-- PZ Butter: this file's stand-in for the target's local noteWork/passWork
local passWork = 0
local function noteWork()
    passWork = passWork + 1
end

function CF.processItem(item, isCold, depth)
    local ft = item:getFullType()
    local kind = kindMemo[ft]
    if kind == nil then
        if CF.CoolerBags[ft] == true then   -- CF.isCoolerBag compares with true
            kind = "cooler"
        elseif CF.IceSources[ft] then
            kind = "ice"
        else
            kind = "other"
        end
        kindMemo[ft] = kind
    end

    if kind == "cooler" then
        noteWork()
        if not CF.leaveCoolers then CF.processCooler(item, isCold) end
    elseif kind == "ice" or (ft == "Base.Coldpack" and CF.icePower(item)) then
        noteWork()
        CF.tickIce(item, isCold)
    else
        -- PZ Butter: hasModData first - reading ModData would create (and save) an empty table on
        -- every plain item; without one, tcFreezing and tcCatch are nil and tickFreezing is a no-op.
        if item:hasModData() then
            local md = item:getModData()
            if md.tcFreezing then noteWork() end
            -- Everything in a cooler goes through processCooler instead, so anything reaching
            -- here has been taken out of one and is not catching anything any more.
            if md.tcCatch then CF.stopCatching(item) end
            CF.tickFreezing(item, isCold)
        end
        -- getInventory() only exists on InventoryContainer; asking a plain item
        -- (an equipped belt, say) for one is an error, not a nil.
        if item:IsInventoryContainer() then
            local nested = item:getInventory()
            if nested then
                CF.processContainer(nested, isCold or CF.containerIsCold(nested), (depth or 0) + 1)
            end
        end
    end
end

-- PZ Butter: same reset-and-read as the original, on this file's counter; the original's own
-- return value is dead (its local counter no longer moves) and its walk now counts here.
local origProcessTopLevel = CF.processTopLevel
if origProcessTopLevel then
    function CF.processTopLevel(inventory)
        passWork = 0
        origProcessTopLevel(inventory)
        return passWork > 0
    end
end

print("[PZButter_TienCoolers] item on")
