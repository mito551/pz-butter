-- ViewpointWindSway override: openings guard, leaf-scan restart gate, tree cache helper.
dofile("test/lua/stubs.lua")

local F = "mod/PZButter_ViewpointWindSway/42/media/lua/client/ViewpointWindSway.lua"

local now = 0
local opts = {}
local outside = true
local px, py, pz = 100.5, 100.5, 0
local walks = 0
local rectData = nil
local WS = nil   -- set to a table to install the jar helpers

function getTimestampMs() return now end
function getModInfoByID() return { getModVersion = function() return "1.3.0" end } end
function instanceof() return false end
function ZombRand(a, b) return b and 25 or 1 end
local player = {
    getX = function() return px end, getY = function() return py end, getZ = function() return pz end,
    isDead = function() return false end,
    getVehicle = function() return nil end,
    getCurrentSquare = function() return { isOutside = function() return outside end } end,
}
function getSpecificPlayer() return player end
local cell
cell = { getGridSquare = function() walks = walks + 1 return nil end }
function getCell() return cell end
ViewpointWindSway = { option = function(id, fallback) return opts[id] ~= nil and opts[id] or fallback end }
local treeCalls, beginTreesCalls
local beginAt = {}
WindSway = {
    setEnabled = function() end, setScales = function() end, setTrees3d = function() end,
    setRainFollows = function() end, setShadowsFollow = function() end, setThresholds = function() end,
    tick = function() end, isShaderReady = function() return true end,
    getStrength = function() return 0.5 end, getGust = function() return 0.5 end, getLevel = function() return 1 end,
}
local treeAt = {}
WindSound = {
    setLayer = function() end, stopAll = function() end,
    setTree = function(slot, name, x, y, z, vol) treeAt[slot] = x end,
    tick = function() end,
}
local added
LeafFall = {
    setOptions = function() end,
    beginTrees = function() beginTreesCalls = beginTreesCalls + 1 beginAt[#beginAt + 1] = now end,
    beginCover = function() end, coverRows = function() end, endCover = function() end, endTrees = function() end,
    addTree = function(x, y, z, size) added[#added + 1] = { x = x, y = y, size = size } end,
}

local ticks = {}
local starters = {}
Events = {
    OnTick = { Add = function(fn) ticks[#ticks + 1] = fn end },
    OnGameStart = { Add = function(fn) starters[#starters + 1] = fn end },
    OnPlayerDeath = { Add = function() end },
    EveryDays = { Add = function() end },
    OnPostUIDraw = { Add = function() end },
}

local function load()
    ticks, starters = {}, {}   -- each load registers its own handlers; drop the previous ones
    treeCalls = 0
    beginTreesCalls = 0
    added = {}
    for k in pairs(treeAt) do treeAt[k] = nil end
    WS_Trees_chunkCount = WS and WS.chunk or nil
    WS_Trees_rect = WS and WS.rect or nil
    dofile(F)
    for _, s in ipairs(starters) do s() end
    return function(n)
        for _ = 1, n do
            for _, t in ipairs(ticks) do t() end
        end
    end
end

-- one leaf cycle takes exactly 13 steps (73 rows in 6-row strips); after that the scan
-- is idle (nextAt pushed 3 s out and now not advanced past it)
local function drainCycle(tick)
    tick(13)
end

-- 1. openings guard: no 9x9 walk while its answer is discarded
now, walks = 0, 0
opts = { openings = true, sound = true, leaves = true, fallingLeaves = true, volume = 70, sway = true }
local tick = load()
tick(1)
assert(beginTreesCalls == 1, "first cycle started")
drainCycle(tick)   -- finish the first cycle so the walk counter only sees the openings scan
local w0 = walks
now = now + 1100   -- openings scan due (every 1000 ms); player OUTSIDE: answer discarded
tick(1)
assert(walks == w0, "openings scan skipped outdoors, got " .. (walks - w0))
outside = false
now = now + 1100
tick(1)
assert(walks > w0, "openings scan runs indoors")
-- 2. leaf restart gate: same square, no chunk helper, inside the 30 s sentinel -> no restart
local b1 = beginTreesCalls
now = now + 4000   -- past upstream's 3 s rescan
tick(3)
assert(beginTreesCalls == b1, "no restart while standing still before the sentinel")
now = now + 30001
tick(1)
assert(beginTreesCalls > b1, "sentinel restarts the cycle")
drainCycle(tick)
local b2 = beginTreesCalls
px = px + 1
now = now + 4000
tick(1)
assert(beginTreesCalls > b2, "moving restarts the cycle")

-- 3. jar helpers: tree rows and scanTrees come from the cache; the disc cut and the
--    evergreen filter stay in Lua.
outside = true
px, py = 100.5, 100.5
WS = {
    chunk = function() return 5 end,
    rect = function(c, x0, y0, x1, y1)
        treeCalls = treeCalls + 1
        -- around the player: two in-disc maples, one evergreen in-disc, two far outside the disc
        return "100,100,2,0;104,102,5,0;101,100,4,1;200,200,3,0;150,160,1,0"
    end,
}
local tick2 = load()
walks = 0
now = now + 40000
tick2(20)
assert(treeCalls > 0, "rect helper asked")
assert(#added >= 2, "trees added: " .. #added)
for _, a in ipairs(added) do
    assert((a.x == 100 and a.y == 100 and a.size == 2) or (a.x == 104 and a.y == 102 and a.size == 5),
        "unexpected tree " .. tostring(a.x) .. "," .. tostring(a.y) .. "," .. tostring(a.size))
end
assert(walks == 0, "no per-square walks with the helper, got " .. walks)
-- 3b. chunk stamp: unchanged stamp does not restart, changed stamp does
drainCycle(tick2)
local b3 = beginTreesCalls
now = now + 4000
tick2(3)
assert(beginTreesCalls == b3, "no restart while the chunk stamp holds")
WS_Trees_chunkCount = function() return 7 end  -- load() captured the function ref, not the slot
now = now + 4000
tick2(1)
assert(beginTreesCalls > b3, "a changed chunk count restarts the cycle")

-- C-370: a layer that stays silent is told once, not on every mix
local sent = {}
WindSound.setLayer = function(slot, _, v) if v <= 0.002 then sent[slot] = (sent[slot] or 0) + 1 end end
local tick3 = load()
for _ = 1, 20 do now = now + 40; tick3(1) end
local silent = 0
for slot, n in pairs(sent) do silent = silent + 1; assert(n == 1, "slot " .. tostring(slot) .. " told " .. n .. " times") end
assert(silent > 0, "some layer was silent")

-- at 30 updates a second the sound is mixed on every second one
local mixes = 0
WindSound.tick = function() mixes = mixes + 1 end
local tick4 = load()
for _ = 1, 30 do now = now + 33; tick4(1) end
assert(mixes == 15, "15 mixes in a second, got " .. mixes)

Stubs.realPrint("ok")
