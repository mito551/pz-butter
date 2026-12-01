-- VLP Appliances + Contents: probes without per-call closures; Appliances' scanNear
-- gated on the player's square / 10 s; Contents keeps its incremental adopt/sync flow.
dofile("test/lua/stubs.lua")
function require() end
local APPL = "mod/PZButter_ViewpointLivingProps/42/media/lua/client/ViewpointLivingPropsAppliances.lua"
local CONT = "mod/PZButter_ViewpointLivingProps/42/media/lua/client/ViewpointLivingPropsContents.lua"

local now = 0
function getTimestampMs() return now end
function isClient() return false end
function instanceof(o, cls) return type(o) == "table" and o.__class == cls end
IsoFlagType = { HasLightOnSprite = {} }

local squares = {}
local function mkSquare(x, y, z)
    local sq = { x = x, y = y, z = z }
    function sq:getX() return self.x end
    function sq:getY() return self.y end
    function sq:getZ() return self.z end
    function sq:getObjects() return { size = function() return #sq.objs end, get = function(_, i) return sq.objs[i + 1] end } end
    function sq:invalidateRenderChunkLevel() end
    sq.objs = {}
    squares[x .. "," .. y .. "," .. z] = sq
    return sq
end

local walks = 0
local psq = mkSquare(100, 100, 0)
local player = { sq = psq, x = 100, y = 100 }
function player:getSquare() return self.sq end
function player:getX() return self.x end
function player:getY() return self.y end
function getPlayer() return player end

function getCell()
    return {
        getGridSquare = function(_, x, y, z)
            walks = walks + 1
            return squares[x .. "," .. y .. "," .. z]
        end,
        addLamppost = function() return {} end,
        removeLamppost = function() end,
    }
end

-- ---------------------------------------------------------------- Appliances
local active = false
ViewpointLivingPropsIsActive = function() return active end
local captured
Events = {
    OnTick = { Add = function(fn) captured = fn end },
    OnLoadedTileDefinitions = { Add = function() end },
    OnGameStart = { Add = function() end },
}
dofile(APPL)
local function run(n) for _ = 1, n do captured() end end
local SCAN = 625    -- (2*12+1)^2 getGridSquare calls per scan

-- scan gate: first due tick (1) walks once, then nothing until 10 s pass or the player moves
run(1)
assert(walks == SCAN, "first scan at tick 1: walks=" .. walks)
run(90)
assert(walks == SCAN, "gate holds: no rescan without time or move: walks=" .. walks)
now = now + 10001
run(90)
assert(walks == 2 * SCAN, "10 s fallback rescans: walks=" .. walks)
player.sq = mkSquare(103, 104, 0)
run(90)
assert(walks == 3 * SCAN, "a moved square rescans: walks=" .. walks)

-- a stove is tracked by the next scan and synced without a view active (isometric: nothing set)
local stove = { __class = "IsoStove", overlay = nil }
function stove:getSquare() return psq end
function stove:getSprite() return { getName = function() return "appliances_cooking_01_0" end } end
function stove:getOverlaySprite() if stove.overlay then return { getName = function() return stove.overlay end } end return nil end
function stove:setOverlaySprite(name) stove.overlay = name end
function stove:invalidateRenderChunkLevel() end
function stove:Activated() return false end
table.insert(psq.objs, stove)
now = now + 10001
run(90)
assert(walks == 4 * SCAN, "stove scan: walks=" .. walks)
assert(stove.overlay == nil, "isometric view leaves the stove alone: " .. tostring(stove.overlay))

-- Viewpoint on: the lit stove gets its ON overlay and a light
function stove:Activated() return true end
function stove:isLit() return false end
active = true
run(6)
assert(stove.overlay == "appliances_cooking_ON_01_0", "lit stove shows the ON picture: " .. tostring(stove.overlay))

-- ---------------------------------------------------------------- Contents
local contCaptured
Events = {
    OnTick = { Add = function(fn) contCaptured = fn end },
    OnGameStart = { Add = function() end },
}
active = false
dofile(CONT)
local function runC(n) for _ = 1, n do contCaptured() end end

-- the player stands at (103,104): step's first two rows are y=90 and y=91 (dy=-14,-13).
-- Put the shelf on y=90 so the first step adopts it.
local sqShelf = mkSquare(103, 90, 0)

local shelf = { __class = "IsoThumpable", overlay = nil, objIdxCalls = 0 }
local cont = { items = {} }
function cont:getItems() return { size = function() return #cont.items end } end
function shelf:getContainer() return cont end
function shelf:getSquare() return sqShelf end
function shelf:getSprite() return { getName = function() return "furniture_shelving_01_1" end } end
function shelf:getOverlaySprite() if shelf.overlay then return { getName = function() return shelf.overlay end } end return nil end
function shelf:setOverlaySprite(name) shelf.overlay = name end
function shelf:getObjectIndex() shelf.objIdxCalls = shelf.objIdxCalls + 1 return 3 end
table.insert(sqShelf.objs, shelf)
table.insert(cont.items, "x")
cont.items[2] = "y"
cont.items[3] = "z"

-- one step (every 20 ticks) walks 2 rows of 29 squares and adopts the shelf
local w0 = walks
runC(20)
assert(walks - w0 == 58, "a step walks 2 rows of 29: walked " .. (walks - w0))
assert(shelf.objIdxCalls == 0, "not yet checked")

-- a check (every 30 ticks) asks stillThere per tracked piece (isometric: overlay untouched)
runC(10)
assert(shelf.objIdxCalls == 1, "stillThere ran once per check, got " .. shelf.objIdxCalls)
assert(shelf.overlay == nil, "isometric view leaves the shelf alone: " .. tostring(shelf.overlay))

-- Viewpoint on: the shelf gets our contents overlay
active = true
runC(30)
-- variantOf(103,90,0) = (103*7+90*13) % 2 == 1 -> "b"
assert(shelf.overlay == "lp_sh_hw_some_b_S", "contents overlay set: " .. tostring(shelf.overlay))

-- Viewpoint off again: our overlay comes off (giveBack)
active = false
runC(30)
assert(shelf.overlay == "", "our overlay given back: " .. tostring(shelf.overlay))

-- gone from the world: untracked, stillThere stops being asked
function shelf:getObjectIndex() shelf.objIdxCalls = shelf.objIdxCalls + 1 return -1 end
runC(30)
local c1 = shelf.objIdxCalls
runC(30)
assert(shelf.objIdxCalls == c1, "untracked after leaving the world")
Stubs.realPrint("ok")
