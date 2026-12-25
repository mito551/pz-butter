-- Plan "Living Props" P4 (F1): the clock search must not walk a floor again while the player stands on the same square.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")

local FILE = root .. "/mod/PZButter_LivingPropsRevived/42/media/lua/client/ViewpointLivingPropsClocks.lua"
local looks, now, px = 0, 100000, 10
local onTick
Events.OnTick = { Add = function(f) onTick = onTick or f end, Remove = function() end }
PZButter = PZButter or {}
ViewpointLivingPropsPerf = { tag = function() end, fn = function(_, f) return f end, gauge = function() end, count = function() end }
getModInfoByID = function() return nil end
getFileReader = function() return nil end
getTimestampMs = function() return now end
GameTime = { getInstance = function() return { getTimeOfDay = function() return 12 end } end }
ViewpointLivingPropsIsActive = function() return true end
local psq = { getX = function() return px end, getY = function() return 20 end, getZ = function() return 0 end }
getPlayer = function() return { getSquare = function() return psq end, getZ = function() return 0 end } end
getCell = function() return { getGridSquare = function() looks = looks + 1 return nil end } end

dofile(FILE)
assert(onTick, "the clock script registered no OnTick handler")

local function run(ticks)
    local before = looks
    for _ = 1, ticks do now = now + 16; onTick() end
    return looks - before
end

local SCAN, FLOORS, SQUARES = 12, 17, 25 * 25
local cycle = SCAN * FLOORS
assert(run(cycle) == FLOORS * SQUARES, "the first pass walks every floor once")
assert(run(SCAN * 3) == 0, "same square, within 5 s of the pass: nothing is walked")
px = 11
assert(run(cycle) == FLOORS * SQUARES, "after a step every floor is walked once more")
now = now + 5001
assert(run(cycle) == FLOORS * SQUARES, "after 5 s standing still every floor is walked again")

-- the mod's own pace is kept
assert(loadstring(io.open(FILE):read("*a") .. "\nVLP_TEST = { MIN_MS, FAST_MS }"))()
assert(VLP_TEST[1] == 500 and VLP_TEST[2] == 250, "the clocks' pace changed")
print("vlp_clock_scan_test: ok")
