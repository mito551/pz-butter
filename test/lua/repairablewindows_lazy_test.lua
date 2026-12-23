-- modopt-24 1.5: the target's handler is taken during load and runs once, at the first lookup.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")
Events.OnLoadedTileDefinitions = nil
local callbacks = {}
Events.OnLoadedTileDefinitions = {
    Add = function(fn) callbacks[#callbacks + 1] = fn end,
    Remove = function(fn) for i = 1, #callbacks do if callbacks[i] == fn then table.remove(callbacks, i) return end end end,
}
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
local Census = PZButter.Census
PZButter.smooth = { repairablewindows = true }

local Window = { brokenWindowMap = {} }
local runs, seen = 0, nil
local function populate(sm) runs = runs + 1 seen = sm Window.brokenWindowMap.broken = "whole" end
Stubs.setSource(populate, "/mods/RepairableWindows/42.13/media/lua/shared/RepairableWindows/RepairMoveableWindow.lua", 9)
Events.OnLoadedTileDefinitions.Add(populate)
local realRequire = require
require = function() return Window end
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/RepairableWindows/PZB_RepairableWindows.lua")
require = realRequire

assert(#callbacks == 1 and callbacks[1] ~= populate, "the target's handler was replaced by ours")
callbacks[1]("spriteManager")
assert(runs == 0, "nothing built at load")
assert(Window.brokenWindowMap.broken == "whole" and runs == 1 and seen == "spriteManager", "built at the first lookup")
assert(Window.brokenWindowMap.other == nil and Window.brokenWindowMap.broken == "whole" and runs == 1, "built once")

local fn, why = Census.take("OnLoadedTileDefinitions", "nothing.lua")
assert(fn == nil and why == "no load-phase match")
-- the target's file ran before the census (its mod is above PZ Butter in the list): Java finds the handler in the event
local early = function() end
local bare = Events.OnLoadedTileDefinitions
callbacks[#callbacks + 1] = early
local SUFFIX = "media/lua/shared/repairablewindows/repairmoveablewindow.lua"
PZButter.findCallback = function(event, suffix)
    assert(event == "OnLoadedTileDefinitions" and suffix == SUFFIX)
    for _, f in ipairs(callbacks) do if f == early then return f end end
end
local n = #callbacks
assert(Census.take("OnLoadedTileDefinitions", SUFFIX) == early and #callbacks == n - 1, "early handler taken and removed")
-- a Remove that does nothing must not leave the handler running twice
callbacks[#callbacks + 1] = early
local remove = bare.Remove
bare.Remove = function() end
fn, why = Census.take("OnLoadedTileDefinitions", SUFFIX)
assert(fn == nil and why == "Remove failed")
bare.Remove, PZButter.findCallback = remove, nil

Census.finish()
fn, why = Census.take("OnLoadedTileDefinitions", "nothing.lua")
assert(fn == nil and why == "load phase is over")
Stubs.realPrint("repairablewindows_lazy_test ok")
