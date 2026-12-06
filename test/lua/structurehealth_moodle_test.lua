-- modopt-24 3.11 + 3.14.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local say = print
require = function() end
print = function() end
local now, scans, hooks = 5000, 0, {}
function getTimestampMs() return now end
Events = { OnObjectAdded = { Add = function(f) hooks.added = f end } }
ConvHealth = { scan = function() scans = scans + 1 return { scans } end }
PZButter = PZButter or {}; PZButter.smooth = { conveniencestructurehealth = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }; dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/ConvenienceStructureHealth/PZB_ConvHealth_Scan.lua")
local px = 10.2
local player = { getX = function() return px end, getY = function() return 4.5 end, getZ = function() return 0 end }
local cfg = { Radius = 8 }
local a = ConvHealth.scan(player, cfg)
now = now + 999; assert(ConvHealth.scan(player, cfg) == a and scans == 1, "same square, inside a second")
now = now + 1; ConvHealth.scan(player, cfg); assert(scans == 2, "a second passed")
px = 10.9; ConvHealth.scan(player, cfg); assert(scans == 2, "same square")
px = 11.1; ConvHealth.scan(player, cfg); assert(scans == 3, "moved")
cfg.Radius = 9; ConvHealth.scan(player, cfg); assert(scans == 4, "radius changed")
hooks.added(); ConvHealth.scan(player, cfg); assert(scans == 5, "object added")

local calls = 0
MoodleQuartersUI = { updateSlots = function(self) calls = calls + 1
    local s = self.slots[1]
    if s.pos ~= s.desired then s.pos = s.desired end
end }
PZButter = PZButter or {}; PZButter.smooth = { moodlequarters = true }; dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/MoodleQuarters/PZB_MoodleQuarters.lua")
local ui = { size = 32, slots = { { shown = true, pos = 5, desired = 0, wobble = 1 } } }
local function frames(n) for _ = 1, n do MoodleQuartersUI.updateSlots(ui, nil, 1) end end
frames(10); assert(calls == 10, "wobbling: every frame")
ui.slots[1].wobble = 0
calls = 0; frames(60); assert(calls >= 10 and calls <= 11, "settled: every 6th, got " .. calls)
ui.size = 48; calls = 0; frames(1); assert(calls == 1, "size change: at once")
say("structurehealth_moodle_test ok")
