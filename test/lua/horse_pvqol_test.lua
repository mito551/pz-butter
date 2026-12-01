-- modopt-24 3.15 + 3.16.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local say = print
print = function() end
local now, asks = 0, 0
function getTimestampMs() return now end
ProjectViewpointQOL = { isDayZUiOpen = function() asks = asks + 1 return asks > 1 end }
local animals = 20
function getCell() return { getAnimals = function() return { size = function() return animals end } end } end
local calls = 0
HorseManager = { retrieveNewHorses = function() calls = calls + 1 end }
local realRequire = require
require = function() end
Events = {}
dofile(root .. "/mod/PZButter_ProjectViewpointQOL/42/media/lua/client/PZB_PVQOL_DayZ.lua")
local Q = ProjectViewpointQOL
assert(Q.isDayZUiOpen() == false and Q.isDayZUiOpen() == false and asks == 1)
now = 49; assert(Q.isDayZUiOpen() == false and asks == 1)
now = 50; assert(Q.isDayZUiOpen() == true and asks == 2)

PZButter = nil
dofile(root .. "/mod/PZButter_HorseMod/42/media/lua/client/PZB_Horse.lua")
HorseManager.retrieveNewHorses(); assert(calls == 8, "first sight: a whole pass")
for _ = 1, 59 do HorseManager.retrieveNewHorses() end
assert(calls == 8, "unchanged: nothing for 59 ticks")
HorseManager.retrieveNewHorses(); assert(calls == 16, "the 60th tick")
animals = 3; HorseManager.retrieveNewHorses(); assert(calls == 19, "changed: three slices cover three animals")
animals = 0; HorseManager.retrieveNewHorses(); assert(calls == 19)
say("horse_pvqol_test ok")
