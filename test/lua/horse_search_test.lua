-- modHorseMod: a new horse is found within the mod's own eight ticks, and the cell's animals are asked for every 8th tick only.
dofile("test/lua/stubs.lua")
local animals, asked, TICK, found = {}, 0, 0, {}
getCell = function() return { getAnimals = function() asked = asked + 1 return { size = function() return #animals end, get = function(_, i) return animals[i + 1] end } end } end
local M = {} -- the mod's own search, slice by slice
M.retrieveNewHorses = function()
    local list = getCell():getAnimals() local size = list:size() local rate = math.min(8, size)
    if rate == 0 then return end
    TICK = TICK < rate - 1 and TICK + 1 or 0
    for i = TICK, size - 1, rate do found[list:get(i)] = true end
end
require = function(n) return n == "HorseMod/HorseManager" and M or nil end
Events = { OnGameStart = { Add = function() end } }
PZButter = { smooth = { horsemod = true } }
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/HorseMod/PZB_Horse.lua")
for i = 1, 20 do animals[i] = "a" .. i end
for _ = 1, 8 do M.retrieveNewHorses() end
for i = 1, 20 do assert(found["a" .. i], "found at start: a" .. i) end
for add = 21, 40 do
    animals[add] = "a" .. add
    local ticks = 0
    repeat M.retrieveNewHorses() ticks = ticks + 1 until found["a" .. add] or ticks > 20
    assert(ticks <= 8, "a" .. add .. " after " .. ticks .. " ticks")
end
animals[7] = "swapped" for _ = 1, 72 do M.retrieveNewHorses() end assert(found.swapped, "same number, other animal: within the slow pass")
asked = 0 for _ = 1, 600 do M.retrieveNewHorses() end
assert(asked <= 600 / 8 + 11 * 8, "asked " .. asked .. " times in 600 ticks")
print("horse_search_test ok, asked " .. asked .. " of 600")
