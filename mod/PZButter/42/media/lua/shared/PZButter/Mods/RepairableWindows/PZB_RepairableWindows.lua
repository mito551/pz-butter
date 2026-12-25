if not (PZButter and PZButter.smooth and PZButter.smooth.repairablewindows) then return end
-- PZ Butter patch for Repairable Windows (modopt-24 1.5). At every world load the target turns the whole sprite
-- map into a Lua table to learn which broken sprite belongs to which window. The map is only read when a player
-- acts on a window, so the target's own handler is kept and run lazily at the first lookup — accelerated in Java
-- (pzbRepairableWindowsMap) when available, falling back to the target's own handler otherwise.
local function off(why) print("[PZButter_RepairableWindows] lazy sprite map off (" .. why .. ")") end

local C = PZButter.Census
if not (C and C.take) then off("needs PZ Butter handlerCensus") return end
local ok, Window = pcall(require, "RepairableWindows/RepairMoveableWindow")
if not ok or type(Window) ~= "table" or type(Window.brokenWindowMap) ~= "table" then off("target table not found") return end
if Window.pzbDone then return end
if next ~= nil and next(Window.brokenWindowMap) ~= nil then off("sprite map already filled") return end

local build, why = C.take("OnLoadedTileDefinitions", "media/lua/shared/RepairableWindows/RepairMoveableWindow.lua")
if not build then off(tostring(why)) return end
Window.pzbDone = true

local map = Window.brokenWindowMap
Events.OnLoadedTileDefinitions.Add(function(spriteManager)
    -- tile definitions were (re)loaded: arm again with this manager
    setmetatable(map, { __index = function(_, key)
        setmetatable(map, nil)   -- first: the target's handler reads and writes this table
        local fast = pzbRepairableWindowsMap
        local built = false
        if fast ~= nil then
            local okFast, res = pcall(fast, spriteManager, map)
            built = okFast and res == true
        end
        if not built then
            local done, err = pcall(build, spriteManager)
            if not done then print("[PZButter_RepairableWindows] building the sprite map failed: " .. tostring(err)) end
        end
        return rawget(map, key)
    end })
end)

print("[PZButter_RepairableWindows] lazy sprite map on")
