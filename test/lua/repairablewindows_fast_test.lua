-- The first lookup asks Java for the sprite map; when Java is missing, says no or fails, the target's own handler runs, once.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local realRequire, realPrint = require, print

-- one start of the game: returns the map, how often the target's handler ran, and the event's handler
local function start(fast)
    print = realPrint
    dofile(root .. "/test/lua/stubs.lua")
    local callbacks, runs = {}, { 0 }
    Events.OnLoadedTileDefinitions = {
        Add = function(fn) callbacks[#callbacks + 1] = fn end,
        Remove = function(fn) for i = 1, #callbacks do if callbacks[i] == fn then table.remove(callbacks, i) return end end end,
    }
    dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
    PZButter.smooth = { repairablewindows = true }
    local Window = { brokenWindowMap = {} }
    local function populate() runs[1] = runs[1] + 1 Window.brokenWindowMap.broken = "whole" end
    Stubs.setSource(populate, "/mods/RepairableWindows/42.13/media/lua/shared/RepairableWindows/RepairMoveableWindow.lua", 9)
    Events.OnLoadedTileDefinitions.Add(populate)
    pzbRepairableWindowsMap = fast
    require = function() return Window end
    dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/RepairableWindows/PZB_RepairableWindows.lua")
    require = realRequire
    assert(#callbacks == 1, "one handler: ours")
    callbacks[1]("manager")
    return Window.brokenWindowMap, runs, callbacks[1]
end

local asked, sm = 0, nil
local function java(manager, map) asked = asked + 1 sm = manager map.broken = "whole" map.noglass = "whole" return true end
local map, runs, loaded = start(java)
assert(asked == 0, "nothing built at load")
assert(map.broken == "whole" and map.noglass == "whole" and map.other == nil, "Java's answers")
assert(asked == 1 and sm == "manager" and runs[1] == 0, "asked once, with the manager, and the target's handler stays out")
loaded("manager 2")   -- the tile definitions were read again
assert(map.unknown == nil and asked == 2 and sm == "manager 2", "asked again after a reload")

map, runs = start(function() return false end)
assert(map.broken == "whole" and map.other == nil and runs[1] == 1, "Java says no: the target's own handler, once")
map, runs = start(function(_, m) m.half = "done" error("boom") end)
assert(map.broken == "whole" and runs[1] == 1, "Java fails: the target's own handler, once")
map, runs = start(nil)
assert(map.broken == "whole" and runs[1] == 1, "no Java side: the target's own handler, once")
realPrint("repairablewindows_fast_test ok")
