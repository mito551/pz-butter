-- VLP DoorCurtains: probes without per-call closures, the legacy door clear (and the
-- Viewpoint-off host sweep) once per door, scanNear gated on the player's square / 10 s.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter_ViewpointLivingProps/42/media/lua/client/ViewpointLivingPropsDoorCurtains.lua"
function require() end

local now, active = 0, false
PZButter = {}
function getModInfoByID() return nil end
function getTimestampMs() return now end
ViewpointLivingPropsIsActive = function() return active end
-- instanceof via stubs.lua's o.__class convention
function instanceof(o, cls) return type(o) == "table" and o.__class == cls end

local squares = {}
local function mkSquare(x, y, z)
    local sq = { x = x, y = y, z = z }
    function sq:getX() return self.x end
    function sq:getY() return self.y end
    function sq:getZ() return self.z end
    function sq:getSpecialObjects() return { size = function() return #sq.specials end, get = function(_, i) return sq.specials[i + 1] end } end
    function sq:getObjects() return { size = function() return #sq.objs end, get = function(_, i) return sq.objs[i + 1] end } end
    function sq:invalidateRenderChunkLevel() end
    sq.specials, sq.objs = {}, {}
    squares[x .. "," .. y .. "," .. z] = sq
    return sq
end

local walks = 0
local psq = mkSquare(100, 100, 0)
local player = { sq = psq }
function player:getSquare() return self.sq end
function getPlayer() return player end

local cellCalls = 0
function getCell()
    cellCalls = cellCalls + 1
    return { getGridSquare = function(_, x, y, z)
        walks = walks + 1
        return squares[x .. "," .. y .. "," .. z]
    end }
end

local function mkCarrier(sq, cls, props)
    local o = { __class = cls, overlay = nil, dirty = 0, clears = 0 }
    function o:getSquare() return sq end
    function o:getOverlaySprite() if o.overlay then return { getName = function() return o.overlay end } end return nil end
    function o:setOverlaySprite(name) if name == nil then o.clears = o.clears + 1 end o.overlay = name end
    function o:invalidateRenderChunkLevel() o.dirty = o.dirty + 1 end
    function o:getProperties() return { has = function(_, k) return props[k] == true end } end
    return o
end

local captured
Events = { OnTick = { Add = function(fn) captured = fn end } }
dofile(F)
local function run(n) for _ = 1, n do captured() end end
local SCAN = 625    -- (2*12+1)^2 getGridSquare calls per scan

-- scan gate: first due tick (41) walks once, then nothing until 10 s pass or the player moves
run(41)
assert(walks == SCAN, "first scan at tick 41: walks=" .. walks)
run(90)
assert(walks == SCAN, "gate holds: no rescan without time or move: walks=" .. walks)
now = now + 10001
run(90)
assert(walks == 2 * SCAN, "10 s fallback rescans: walks=" .. walks)
player.sq = mkSquare(103, 104, 0)
run(90)
assert(walks == 3 * SCAN, "a moved square rescans: walks=" .. walks)

-- the door is tracked by the next scan after it appears
local door = mkCarrier(psq, "IsoDoor", {})
function door:getNorth() return true end
function door:IsOpen() return false end
function door:isCurtainOpen() return false end
function door:getSheetSquare() return nil end
function door:HasCurtains() return false end
table.insert(psq.specials, door)
door.overlay = "lp_dcurt_101c"        -- a leftover from an older script session
now = now + 10001
run(90)
assert(walks == 4 * SCAN, "door scan: walks=" .. walks)

-- Viewpoint off: the legacy clear + host sweep run once, not per sync
active = false
local before = cellCalls
run(13)                               -- syncs at ticks % 10 == 3: two of them
assert(door.clears == 1, "legacy clear runs once, got " .. door.clears)
local sweepCalls = cellCalls - before - 0
assert(door.overlay == nil, "door overlay cleared")
run(13)
assert(door.clears == 1, "still once after more syncs, got " .. door.clears)

-- Viewpoint on with a curtained door: the wall piece carries the overlay; opening the door
-- moves it and relights
local wall = mkCarrier(psq, "IsoThumpable", { doorFrN = true })
table.insert(psq.objs, wall)
active = true
door.HasCurtains = function() return true end
run(10)
assert(wall.overlay == "lp_dcurt_101c", "curtain on the wall piece: " .. tostring(wall.overlay))
local dirtyBefore = door.dirty
door.IsOpen = function() return true end
run(10)
assert(wall.overlay == "lp_dcurt_111c", "curtain follows the open door: " .. tostring(wall.overlay))
assert(door.dirty > dirtyBefore, "state change relights the chunk")
Stubs.realPrint("ok")
