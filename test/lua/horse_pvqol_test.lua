-- modopt-24 3.15 + 3.16.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local say = print
print = function() end
local now, asks, stockAnswer = 0, 0, false
function getTimestampMs() return now end
ProjectViewpointQOL = { isDayZUiOpen = function() asks = asks + 1 return stockAnswer end }
local animals = 20
function getCell() return { getAnimals = function() return { size = function() return animals end } end } end
local calls = 0
HorseManager = { retrieveNewHorses = function() calls = calls + 1 end }
local realRequire = require
require = function() end
Events = {}
PZButter = PZButter or {}; PZButter.smooth = { projectviewpointqol = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }; dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/ProjectViewpointQOL/PZB_PVQOL_DayZ.lua")
local Q = ProjectViewpointQOL
assert(Q.isDayZUiOpen() == false and Q.isDayZUiOpen() == false and asks == 1)
now = 49; assert(Q.isDayZUiOpen() == false and asks == 1)
stockAnswer = true; now = 50; assert(Q.isDayZUiOpen() == true and asks == 2)
for _ = 5, 31 do Q.isDayZUiOpen() end
assert(asks == 2, "sentinel waits for the 32nd cached call")
assert(Q.isDayZUiOpen() == true and asks == 3, "every 32nd call checks the original")
stockAnswer = false
for _ = 1, 31 do Q.isDayZUiOpen() end
assert(Q.isDayZUiOpen() == false and asks == 4, "a changed answer reaches the caller at the sentinel")
stockAnswer = true
assert(Q.isDayZUiOpen() == true and asks == 5, "drift permanently restores the stock function")

PZButter = { smooth = { horsemod = true } }
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/HorseMod/PZB_Horse.lua")
HorseManager.retrieveNewHorses(); assert(calls == 8, "first sight: a whole pass")
for _ = 1, 63 do HorseManager.retrieveNewHorses() end
assert(calls == 8, "unchanged: nothing for 63 ticks")
HorseManager.retrieveNewHorses(); assert(calls == 16, "the 64th tick")
animals = 3; for _ = 1, 8 do HorseManager.retrieveNewHorses() end assert(calls == 19, "changed: three slices cover three animals, within eight ticks")
animals = 0; for _ = 1, 8 do HorseManager.retrieveNewHorses() end assert(calls == 19)
say("horse_pvqol_test ok")
