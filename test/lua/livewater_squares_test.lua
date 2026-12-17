-- Live Water: the sprinkler handler moves behind the square mask without the handler census (a profiler that wraps
-- Events makes the census see every handler as its own, which left the handler on every square).
local function run(jet, mask)
    local removed, added, start = nil, nil, {}
    PZButter = { smooth = { livewater = true } }
    PZBLiveWaterSquares = nil
    LiveWater = { Parts = { bySprite = { a = true } } }
    PZButterSquares = { add = function(m, f) added = { m, f }; return true end }
    pzbSquareSprites = function() return mask end
    Events = { OnGameStart = { Add = function(f) start[#start + 1] = f end },
               LoadGridsquare = { Remove = function(f) removed = f end } }
    local realRequire, realPrint = require, print
    require, print = function() return jet end, function() end
    dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/LiveWater/PZB_LiveWater_Squares.lua")
    for _, f in ipairs(start) do f() end
    require, print = realRequire, realPrint
    return removed, added
end
local jet = { onLoadGridsquare = function() end }
local removed, added = run(jet, 1024)
assert(removed == jet.onLoadGridsquare and added and added[1] == 1024 and added[2] == jet.onLoadGridsquare)
removed, added = run(jet, nil)
assert(not removed and not added, "no mask bit: the handler stays")
removed, added = run(nil, 1024)
assert(not removed and not added, "file did not load: nothing touched")
print("livewater_squares_test ok")
