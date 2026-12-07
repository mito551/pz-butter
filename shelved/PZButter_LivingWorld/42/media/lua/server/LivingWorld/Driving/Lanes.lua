-- What a car sees around it: the lanes ahead and behind (squares that stop a
-- car, walls between squares), people and zombies in its way, the edge of the
-- pavement and the room it has to turn round.

local Body = require("LivingWorld/Body")
local Log = require("LivingWorld/Log")
local OtherPersons = require("LivingWorld/ModSupport/OtherPersons")
local Roads = require("LivingWorld/Roads")
-- PZ Butter: LW-1 - the shared spatial grid instead of the whole zombie list (see inTheWay)
local ZombieGrid = require("LivingWorld/ZombieGrid")

local Lanes = {}

local abs, sqrt, pi = math.abs, math.sqrt, math.pi

local LOOK_FROM = 3
local LOOK_PER_KMH = 4
local LOOK_SIDE = 0.8
Lanes.LOOK_FROM = LOOK_FROM
-- A lane is read every LANE_STEP tiles along its middle and both sides (LOOK_SIDE).
local LANE_STEP = 0.5
local BRAKE_PUSH = 6
Lanes.BRAKE_PUSH = BRAKE_PUSH
local PUSH_OVER_KMH = 3
local RUN_OVER_KMH = 12
local RUN_OVER_DAMAGE = 0.02
local SHOVE_MS = 700
-- Past the bumper, where a stuck car looks for what holds it (tiles).
local LEARN_REACH = 0.5
-- On a street (no Baliza there): this many of the 25 squares round it paved.
local STREET_SQUARES = 10
local SHOVE_MARGIN = 0.7
-- The same zombie is knocked over again only after this (ms).
local KNOCK_AGAIN_MS = 1500
-- (Zombie -> time; emptied past KNOCKED_MAX entries, the game reuses zombies.)
local knockedAt, knockedCount, KNOCKED_MAX = {}, 0, 200
local WAY_AHEAD, WAY_SIDE = 0.5, 0.3
local ROOM_TILES, ROOM_ANGLE = 8, 1.0
local EDGE_MARGIN = 0.5

local function wrap(a)
    while a > pi do a = a - 2 * pi end
    while a < -pi do a = a + 2 * pi end
    return a
end
Lanes.wrap = wrap

local fwd = Vector3f.new()

local function halfSize(v)
    local ext = v:getScript():getExtents()
    return ext:x() / 2, ext:z() / 2
end
Lanes.halfSize = halfSize

local function otherCar(square, v)
    local car = square and square:getVehicleContainer()
    return car ~= nil and car ~= v
end

local function stopsCar(square, v)
    if square:getTree() or square:getBuilding() or square:getRoom() then return true end
    if square:getProperties():has("StopCar") then return true end
    if Roads.avoid[Roads.key(square:getX(), square:getY())] then return true end
    if otherCar(square, v) then return true end
    local cell, x, y = getCell(), square:getX(), square:getY()
    return otherCar(cell:getGridSquare(x + 1, y, 0), v) or otherCar(cell:getGridSquare(x - 1, y, 0), v)
        or otherCar(cell:getGridSquare(x, y + 1, 0), v) or otherCar(cell:getGridSquare(x, y - 1, 0), v)
end

local function crossesWall(a, b)
    local ax, ay, bx, by = a:getX(), a:getY(), b:getX(), b:getY()
    if ax ~= bx and ay ~= by then
        local cell = getCell()
        local s1, s2 = cell:getGridSquare(bx, ay, 0), cell:getGridSquare(ax, by, 0)
        local round1 = s1 ~= nil and not a:isBlockedTo(s1) and not s1:isBlockedTo(b)
        local round2 = s2 ~= nil and not a:isBlockedTo(s2) and not s2:isBlockedTo(b)
        return not (round1 or round2)
    end
    return a:isBlockedTo(b)
end

local function walkLine(v, ax, ay, bx, by, exact)
    local dx, dy = bx - ax, by - ay
    local length = sqrt(dx * dx + dy * dy)
    local ux, uy = 0, 0
    if length > 0.001 then ux, uy = dx / length, dy / length end
    local cell = getCell()
    local prev, d = nil, 0
    while true do
        local square = cell:getGridSquare(math.floor(ax + ux * d), math.floor(ay + uy * d), 0)
        if not square then return "unloaded" end
        if square ~= prev then
            if exact and (square:getTree() or square:getBuilding() or square:getRoom() or otherCar(square, v)
                    or square:getProperties():has("StopCar") or Roads.avoid[Roads.key(square:getX(), square:getY())])
                or not exact and stopsCar(square, v) then
                return "solid", square
            end
            if prev and crossesWall(prev, square) then return "wall", prev, square end
            prev = square
        end
        if d >= length then return nil end
        d = math.min(length, d + LANE_STEP)
    end
end

local function laneClear(v, ax, ay, bx, by, unloadedClear, width)
    local dx, dy = bx - ax, by - ay
    local length = sqrt(dx * dx + dy * dy)
    if length < 0.01 then return true end
    local ux, uy = dx / length, dy / length
    width = width or LOOK_SIDE
    for side = -1, 1 do
        local ox, oy = -uy * side * width, ux * side * width
        -- (Other cars: kept a square off by the middle lane only.)
        local what = walkLine(v, ax + ox, ay + oy, bx + ox, by + oy, side ~= 0)
        if what and not (what == "unloaded" and unloadedClear) then return false end
    end
    return true
end

-- (Debug: what each of the three lanes from a to b meets.)
function Lanes.debugLanes(v, ax, ay, bx, by, width)
    local dx, dy = bx - ax, by - ay
    local length = sqrt(dx * dx + dy * dy)
    local ux, uy = dx / length, dy / length
    width = width or LOOK_SIDE
    local out = {}
    for side = -1, 1 do
        local ox, oy = -uy * side * width, ux * side * width
        local what, a, b = walkLine(v, ax + ox, ay + oy, bx + ox, by + oy, side ~= 0)
        out[#out + 1] = string.format("%d:%s%s%s", side, tostring(what), a and string.format(" %d,%d", a:getX(), a:getY()) or "",
            b and string.format(">%d,%d", b:getX(), b:getY()) or "")
    end
    return table.concat(out, " ")
end

local function obstacleAhead(v, x, y, fx, fz, kmh, reach)
    reach = reach or LOOK_FROM + kmh / LOOK_PER_KMH
    return not laneClear(v, x + fx * 1.5, y + fz * 1.5, x + fx * reach, y + fz * reach, true)
end

-- PZ Butter: LW-1 - hoisted out of inTheWay so the hot path builds no closure per call; the
-- parameters are everything it read as upvalues (the vehicle, the car's position, the forward
-- vector, and the reach/half-width that follow from them).
local function ahead(v, x, y, fx, fz, reach, hw, char)
    -- (Not who rides in it: the driver's own body is a zombie to the game.)
    if char:getVehicle() == v then return nil end
    local dx, dy = char:getX() - x, char:getY() - y
    local along, across = dx * fx + dy * fz, abs(dy * fx - dx * fz)
    if along > 0 and along < reach and across < hw + WAY_SIDE then return along end
    return nil
end

-- PZ Butter: LW-1 - one reused table for the grid query; no allocation per call
local scratch = {}

local function inTheWay(v, x, y, heading, dir, kmh)
    local hw, hl = halfSize(v)
    local mps = kmh / 3.6
    local reach = hl + WAY_AHEAD + mps * 0.3 + mps * mps / 12
    local fx, fz = math.cos(heading) * dir, math.sin(heading) * dir
    for i = 0, getNumActivePlayers() - 1 do
        local player = getSpecificPlayer(i)
        if player and not player:isDead()
                and ahead(v, x, y, fx, fz, reach, hw, player) then return true end
    end
    -- PZ Butter: LW-1 - the nearby zombies from the mod's own grid instead of the whole list;
    -- every per-zombie test below is unchanged, positions are still read live. The grid's SLACK
    -- (2 tiles) covers a zombie's movement over the 250 ms grid age.
    local n = ZombieGrid.collect(x, y, reach + 1, scratch)
    for i = 1, n do
        local z = scratch[i]
        if not z:isDead() then
            -- PZ Butter: LW-1 - variant B: the coarse box re-check is gone. ahead() accepts only
            -- points within sqrt(reach^2 + (hw + WAY_SIDE)^2) of the car, which stays inside the box
            -- (reach + 1 per axis) while (hw + WAY_SIDE)^2 < 2 * reach + 1; reach >= hl + WAY_AHEAD
            -- makes that hold for every vehicle shape the game has
            local along = ahead(v, x, y, fx, fz, reach, hw, z)
            if along then
                if Body.isBody(z) or OtherPersons.is(z) then return true end
                local now = getTimestampMs()
                if kmh >= PUSH_OVER_KMH and along < hl + WAY_AHEAD and not z:isOnFloor()
                    and now - (knockedAt[z] or -KNOCK_AGAIN_MS) >= KNOCK_AGAIN_MS then
                    -- (Still falling it is not on the floor yet: once, not every tick.)
                    if not knockedAt[z] then
                        knockedCount = knockedCount + 1
                        if knockedCount > KNOCKED_MAX then knockedAt, knockedCount = {}, 1 end
                    end
                    knockedAt[z] = now
                    z:knockDown(true)
                    if kmh >= RUN_OVER_KMH then
                        z:setHealth(z:getHealth() - kmh * RUN_OVER_DAMAGE)
                        if z:getHealth() <= 0 then z:Kill(nil) end
                    end
                    Log.info("AI", "carro %d: derrubou um zumbi a %.0f km/h em %.1f,%.1f", v:getId(), kmh, z:getX(), z:getY())
                end
            end
        end
    end
    return false
end

local function shoveZombies(drive, v, x, y, heading, now)
    if now < (drive.shoveAt or 0) then return 0 end
    drive.shoveAt = now + SHOVE_MS
    local hw, hl = halfSize(v)
    local fx, fz = math.cos(heading), math.sin(heading)
    local reach = hl + SHOVE_MARGIN
    local n = 0
    local zombies = getCell():getZombieList()
    for i = 0, zombies:size() - 1 do
        local z = zombies:get(i)
        if not z:isDead() and abs(z:getX() - x) < reach + 1 and abs(z:getY() - y) < reach + 1
            and Body.isWalker(z) and not z:isOnFloor() and not z:getVehicle() then
            local dx, dy = z:getX() - x, z:getY() - y
            if abs(dx * fx + dy * fz) < reach and abs(dy * fx - dx * fz) < hw + SHOVE_MARGIN then
                z:knockDown(true)
                n = n + 1
            end
        end
    end
    if n > 0 then Log.info("AI", "carro %d: derrubou %d zumbis que seguravam o carro em %.1f,%.1f", v:getId(), n, x, y) end
    return n
end

local function paved(v, x, y)
    local kind = Roads.ground(getCell():getGridSquare(math.floor(x), math.floor(y), 0), v)
    return kind == "road" or kind == "lot"
end

-- From the middle, how far ahead the edge of the pavement stops the car.
local function edgeReach(v, kmh)
    local _, hl = halfSize(v)
    local mps = kmh / 3.6
    return hl + EDGE_MARGIN + mps * mps / (2 * BRAKE_PUSH)
end

local function outOfStreet(drive, v, x, y, heading, dir, kmh)
    local from = drive.turnFrom
    if not from then return false end
    local _, hl = halfSize(v)
    local side = drive.turnSide * dir
    if from.room[side] < 1 then return false end
    local nx, ny = math.cos(from.heading + side * pi / 2), math.sin(from.heading + side * pi / 2)
    local mps = kmh / 3.6
    local reach = hl + mps * mps / (2 * BRAKE_PUSH)
    local px, py = x + math.cos(heading) * reach * dir, y + math.sin(heading) * reach * dir
    return (px - from.x) * nx + (py - from.y) * ny > from.room[side] - EDGE_MARGIN
end

local function room(v, x, y, angle)
    local fx, fz = math.cos(angle), math.sin(angle)
    local onPavement = paved(v, x, y)
    for d = 1, ROOM_TILES do
        local px, py = x + fx * d, y + fz * d
        if not laneClear(v, x, y, px, py) or (onPavement and not paved(v, px, py)) then return d - 1 end
    end
    return ROOM_TILES
end

-- The side to turn round to (1: the heading grows, -1: it falls).
local function roomySide(v, x, y, heading, err)
    local right, left = room(v, x, y, heading + ROOM_ANGLE), room(v, x, y, heading - ROOM_ANGLE)
    if right == left then return err > 0 and 1 or -1 end
    return right > left and 1 or -1
end

local function hasThing(square)
    local floor = square:getFloor()
    local objects = square:getObjects()
    for i = 0, objects:size() - 1 do
        local o = objects:get(i)
        if o ~= floor then
            local sprite = o:getSprite()
            local name = sprite and sprite:getName() or ""
            if not (name:find("^e_") or name:find("^blends") or name:find("vegetation") or name:find("^d_")) then return true end
        end
    end
    return false
end

local function learnBlock(v, x, y)
    v:getForwardVector(fwd)
    local fx, fz = fwd:x(), fwd:z()
    local len = sqrt(fx * fx + fz * fz)
    if len < 0.01 then return end
    fx, fz = fx / len, fz / len
    local hw, hl = halfSize(v)
    local lx, ly = fz, -fx
    local cell = getCell()
    for side = -1, 1 do
        local px = x + fx * (hl + LEARN_REACH) + lx * hw * side
        local py = y + fz * (hl + LEARN_REACH) + ly * hw * side
        local square = cell:getGridSquare(math.floor(px), math.floor(py), 0)
        if square and hasThing(square) and Roads.learnBlock(square:getX(), square:getY()) then
            Log.info("AI", "carro %d: algo em %d,%d segura o carro; as rotas desviam dali", v:getId(), square:getX(), square:getY())
        end
    end
end

local BUMPER_SIDES = { 1, -1, 0 }
local function bumperHits(v, x, y, fx, fz, dir, margin)
    local hw, hl = halfSize(v)
    local lx, ly = fz, -fx
    -- (side 1 is its left: lx, ly.)
    for _, side in ipairs(BUMPER_SIDES) do
        local px = x + fx * (hl + margin) * dir + lx * hw * side
        local py = y + fz * (hl + margin) * dir + ly * hw * side
        local what = walkLine(v, x, y, px, py, true)
        if what == "wall" or what == "solid" then return true, -side end
    end
    return false
end

local function onStreet(v, x, y)
    local n = 0
    for dx = -2, 2 do
        for dy = -2, 2 do
            if paved(v, x + dx, y + dy) then n = n + 1 end
        end
    end
    return n >= STREET_SQUARES
end

-- Used by the other Driving/*.lua files.
Lanes.walkLine, Lanes.laneClear, Lanes.obstacleAhead = walkLine, laneClear, obstacleAhead
Lanes.inTheWay, Lanes.shoveZombies, Lanes.paved, Lanes.edgeReach = inTheWay, shoveZombies, paved, edgeReach
Lanes.outOfStreet, Lanes.room, Lanes.roomySide, Lanes.learnBlock = outOfStreet, room, roomySide, learnBlock
Lanes.bumperHits, Lanes.onStreet = bumperHits, onStreet

return Lanes
