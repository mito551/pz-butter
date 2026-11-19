dofile("test/lua/stubs.lua")
-- TC-1: CF.processTopLevel runs once per inventory per game minute unless the item count changed.
-- Same inventory, same minute, same size -> the original runs once; size or minute change -> again;
-- a skipped call returns false ("nothing to nudge", no duplicate server packet); memo capped at 256.
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local ORIG = WORKSHOP .. "/3794455791/mods/TienCoolers/42/media/lua/shared/TienCoolers/TienCooler_Shared.lua"

Events = { OnGameStart = { Add = function() end }, OnCreatePlayer = { Add = function() end }, OnPlayerUpdate = { Add = function() end } }
GameTime = { getInstance = function() return { getWorldAgeHours = function() return 100 end } end }

local HOUR = 10.0
local calls = 0

local function inventory(tag)
    local items = {}
    return {
        tag = tag,
        getType = function() return "bag" end,
        isFridge = function() return false end,
        isFreezer = function() return false end,
        isPowered = function() return false end,
        getParent = function() return nil end,
        getContainingItem = function() return nil end,
        getItems = function()
            return { size = function() return #items end, get = function() return items[1] end }
        end,
        items = items,
    }
end

-- original, then TC-2's Item file, then a call counter where CF.processTopLevel sits, then TC-1's Pass
local function load()
    local f = assert(io.open(ORIG, "r"))
    local src = f:read("*a")
    f:close()
    assert(loadstring(src, ORIG))()
    dofile("mod/PZButter_TienCoolers/42/media/lua/shared/PZB_TienCoolers_Item.lua")
    local CF = TienCoolers
    CF.opt = function(name, d) return d end
    CF.worldHours = function() return HOUR end
    local counted = CF.processTopLevel
    CF.processTopLevel = function(inventory)
        calls = calls + 1
        return counted(inventory)
    end
    dofile("mod/PZButter_TienCoolers/42/media/lua/shared/PZB_TienCoolers_Pass.lua")
    return TienCoolers
end

local CF = load()

-- same inventory, same minute, same size: one call
local inv = inventory("a")
assert(CF.processTopLevel(inv) == false, "first call returns the walk's result (false here)")
assert(calls == 1, "original called once")
CF.processTopLevel(inv)
CF.processTopLevel(inv)
assert(calls == 1, "same minute and size -> skipped")
assert(CF.processTopLevel(inv) == false, "a skipped call returns false")

-- item count change: a second pass
inv.items[1] = { getFullType = function() return "Base.Apple" end, hasModData = function() return false end,
    getModData = function() return {} end, IsInventoryContainer = function() return false end, getInventory = function() return nil end }
CF.processTopLevel(inv)
assert(calls == 2, "size change -> called again")

-- a new game minute: a second pass
HOUR = 10.02
CF.processTopLevel(inv)
assert(calls == 3, "minute change -> called again")

-- nil inventory passes through to the original
assert(CF.processTopLevel(nil) == false, "nil inventory stays false")

-- memo cap: 256 inventories fill it, the 257th clears it, so the first one is re-walked
calls = 0
local first = inventory("first")
CF.processTopLevel(first)
assert(calls == 1)
for i = 1, 300 do
    CF.processTopLevel(inventory("m" .. i))
end
-- 'first' was evicted by the cap clear during the loop, so this re-walks and re-memoizes it
CF.processTopLevel(first)
local afterFirst = calls
assert(afterFirst == 302, "1 (first) + 300 (loop) + 1 (re-walked first), got " .. calls)
CF.processTopLevel(first)   -- now memoized again: same minute, same size
assert(calls == afterFirst, "re-memoized inventory skips")

Stubs.realPrint("ok")
