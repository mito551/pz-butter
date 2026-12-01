-- Plan 3.2 Switches: overlay names precomputed, pcall probes without per-call closures, and
-- scanNear re-runs only when the player's square changed or 10 s passed (upstream: every 90 ticks).
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")

local FILE = root .. "/mod/PZButter_ViewpointLivingProps/42/media/lua/client/ViewpointLivingPropsSwitches.lua"
local now, active, px = 100000, false, 10
local onTick
Events = { OnTick = { Add = function(f) onTick = f end, Remove = function() end },
    OnLoadedTileDefinitions = { Add = function() end, Remove = function() end },
    OnGameStart = { Add = function() end, Remove = function() end } }
PZButter = {}
local counts, gauges = {}, {}
ViewpointLivingPropsPerf = { tag = function() end, fn = function(_, f) return f end,
    pcall = function(_, f, ...) return pcall(f, ...) end,
    count = function(tag) counts[tag] = (counts[tag] or 0) + 1 end,
    gauge = function(tag, fn) gauges[#gauges + 1] = fn end }
getModInfoByID = function() return nil end
getFileReader = function() return nil end
getTimestampMs = function() return now end
ViewpointLivingPropsIsActive = function() return active end
instanceof = function(o, cls) return type(o) == "table" and o.__class == cls end
getSprite = function() return nil end

local walks = 0
local squares = {}
local function square(x, y, z, objs)
    local s = { getX = function() return x end, getY = function() return y end, getZ = function() return z end, objs = objs or {} }
    function s:getObjects() return { size = function() return #s.objs end, get = function(_, i) return s.objs[i + 1] end } end
    squares[x .. "," .. y .. "," .. z] = s
    return s
end
getCell = function() return { getGridSquare = function(_, x, y, z)
    walks = walks + 1
    return squares[x .. "," .. y .. "," .. z]
end } end

local switches, overlays = {}, {}
local function mkSwitch(id, sq)
    local o = { __class = "IsoLightSwitch", sq = sq }
    o.getSprite = function() return { getName = function() return "lighting_indoor_01_" .. id end } end
    o.isActivated = function() return false end
    o.getSquare = function() return o.sq end
    o.haveElectricity = function() return true end
    o.hasGridPower = function() return true end
    o.getOverlaySprite = function() return { getName = function() return o.overlay end } end
    o.setOverlaySprite = function(self, name) o.overlay = name overlays[id] = (overlays[id] or 0) + 1 end
    switches[#switches + 1] = o
    return o
end

local psq = square(10, 20, 0)
local swA = mkSwitch(0, psq)
local sqB = square(12, 20, 0)
local swB = mkSwitch(3, sqB)
psq.objs[#psq.objs + 1] = swA
sqB.objs[#sqB.objs + 1] = swB
getPlayer = function()
    return { getSquare = function() return psq end, getZ = function() return psq:getZ() end }
end

dofile(FILE)
assert(onTick, "the switch script registered no OnTick handler")

local function run(ticks)
    local before = walks
    for _ = 1, ticks do now = now + 16; onTick() end
    return walks - before
end

local SCAN = 841 * 2                       -- 29x29 squares, own floor + one other floor per scan

assert(run(7) == SCAN, "first due tick scans the area")
assert(run(83) == 0, "ticks 8..90 hold no scan for either build")
-- the distinguishing window: ticks 91..180 contain the upstream's next due tick (97) while
-- the square is unchanged and 10 s have not passed; the override must not walk
assert(run(90) == 0, "same square, within 10 s of the scan: nothing is walked")
now = now + 10001
assert(run(7) == SCAN, "after 10 s standing still the area is walked again")
px = 11
psq = square(11, 20, 0)
assert(run(90) == SCAN, "after a step the area is walked again at the due tick")

-- overlay names: precomputed table, LED overlay while powered and inactive switch, no repeats
active = true
run(10)
assert(overlays[0] == 1 and swA.overlay == "lp_swled_0", "switch 0 got the LED overlay once: " .. tostring(swA.overlay)
    .. " tracked=" .. (gauges[1] and gauges[1]() or "?") .. " counts=" .. tostring(counts["overlay changes (switches)"]))
assert(overlays[3] == 1 and swB.overlay == "lp_swled_3", "switch 3 got the LED overlay once: " .. tostring(swB.overlay))
run(20)                                    -- ticks 118..137: several updates, nothing changes
assert(overlays[0] == 1 and overlays[3] == 1, "no repeated overlay sets while the name matches")

active = false
run(10)
assert(swA.overlay == nil, "the overlay is cleared when Viewpoint is off: " .. tostring(swA.overlay))
run(10)
assert(overlays[0] == 2, "the clear is not repeated for a bare switch")
active = true
run(10)
assert(swA.overlay == "lp_swled_0" and overlays[0] == 3, "the overlay comes back once Viewpoint returns")
Stubs.realPrint("ok")
