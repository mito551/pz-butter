-- People in vehicles.

local Log = require("LivingWorld/Log")
local Body = require("LivingWorld/Body")
local OtherPersons = require("LivingWorld/ModSupport/OtherPersons")
local ViewpointSeats = require("LivingWorld/ModSupport/ViewpointSeats")
local Perception = require("LivingWorld/Perception")
local Persons = require("LivingWorld/Persons")
local Roads = require("LivingWorld/Roads")
local Skills = require("LivingWorld/Skills")
local Baliza = require("LivingWorld/Baliza")
local StreetMap = require("LivingWorld/StreetMap")
-- PZ Butter: LW-1 - the shared spatial grid instead of the whole zombie list (see inTheWay)
local ZombieGrid = require("LivingWorld/ZombieGrid")

local Driving = {}

local abs, sqrt, atan2, pi = math.abs, math.sqrt, math.atan2, math.pi

-- Cruising speed, and the speed for sharp turns (km/h).
local CRUISE_KMH = 30
local TURN_KMH = 12
-- A turn sharper than this (radians) slows to TURN_KMH.
local SHARP_TURN = 0.6
local LOOK_TURN_TILES = 24
local CORNER_KMH_PER_TILE = 1.2
-- A waypoint is reached this close (tiles); the last one, closer.
local WAYPOINT_TILES = 3
local END_TILES = 2.5
local PASS_TILES = 8
local LOOK_FROM = 3
local LOOK_PER_KMH = 4
local LOOK_SIDE = 0.8
local AIM_MIN, AIM_MAX, AIM_PER_KMH = 3, 12, 5
local TURNING_AWAY = 0.3
-- How much wider than half the car that turning lane is (tiles).
local TURN_SWEEP = 0.3
local AIM_STEP = 1
local AIM_EVERY_MS = 200
local LANE_STEP = 0.5
-- "Braking for something" goes to the log at most this often (ms).
local OBSTACLE_LOG_MS = 5000
local YAW_P = 2.5
local YAW_MAX = math.rad(40)
-- Too slow to turn below this (km/h), like a real car.
local STEER_MIN_KMH = 3
local FRONT = 1.5
local SIDE_FF, SIDE_FB, SIDE_MAX = 0.25, 0.5, 15
local BRAKE_PUSH = 6
local DRAG, GAIN, PUSH_MAX = 3.5, 6, 8
local BACK_PUSH_MAX = 14
local CLIMB_PUSH = 10
local CLIMB_AFTER_MS = 800
local OVER_KMH, BRAKE_OVER_KMH = 3, 6
-- A turning rate measured over a longer tick than this (s) is not trusted.
local MAX_DT = 0.1
local PUSH_OVER_KMH = 3
local RUN_OVER_KMH = 12
local RUN_OVER_DAMAGE = 0.02
local SHOVE_MS = 700
-- Past the bumper, where a stuck car looks for what holds it (tiles).
local LEARN_REACH = 0.5
-- Tight margin past a bumper for the last tries to get unstuck (tiles).
local TIGHT_MARGIN = 0.4
-- Manoeuvres at one waypoint before it goes tight.
local TIGHT_AFTER = 3
-- Top speed while tight (km/h).
local TIGHT_KMH = 4
local TIGHT_STEER_KMH = 1
local TRY_MOVED, TRY_TURNED, TIGHT_CYCLES = 0.7, 0.14, 20
-- Got on from where it was stuck: this far from there (tiles).
local GOT_ON_TILES = 5
-- On a street (no Baliza there): this many of the 25 squares round it paved.
local STREET_SQUARES = 10
local K = {
    TIGHT_MARGIN = TIGHT_MARGIN, TIGHT_KMH = TIGHT_KMH, GOT_ON_TILES = GOT_ON_TILES, PASS_TILES = PASS_TILES,
    TURN_SWEEP = TURN_SWEEP, CLIMB_AFTER_MS = CLIMB_AFTER_MS, TIGHT_AFTER = TIGHT_AFTER,
    TIGHT_STEER_KMH = TIGHT_STEER_KMH,
    -- A piece of the way is planned on at most this often (ms, real time).
    REPLAN_MS = 1000,
}
local SHOVE_MARGIN = 0.7
-- The same zombie is knocked over again only after this (ms).
local KNOCK_AGAIN_MS = 1500
-- (Zombie -> time; emptied past KNOCKED_MAX entries, the game reuses zombies.)
local knockedAt, knockedCount, KNOCKED_MAX = {}, 0, 200
local WAY_AHEAD, WAY_SIDE = 0.5, 0.3
local MIN_TURN_RADIUS = 5
local ORBIT = 1.5 * pi
local ORBIT_ARRIVED = 8
local STUCK_MS = 3000
local REVERSE_MS = 1500
local TURN_REVERSE_MS = 4000
local TURN_REVERSE_MIN_MS = 800
local REVERSE_KMH = 8
local REVERSE_MORE_MS = 500
local TURN_BACK = 2.2
local ROOM_TILES, ROOM_ANGLE = 8, 1.0
local TURN_ROUND_KMH = 6
local EDGE_MARGIN = 0.5
local BLOCKED_MS, WAIT_MS = 1000, 10000
-- Turning round, held up by the kerb: it backs up after this (ms).
local TURN_BLOCKED_MS = 300
local MANEUVERS = 8
local UNSTUCK_TRIES = 3
local MAX_REPLANS = 30
local REPLAN_LEFT = 3
local BEHIND_TILES = 10
local LEAVE_MIN_MS = 400
local LEAVE_MAX_MS = 1600
local START_TRIES = 4
local START_RETRY_MS = 2500
-- An engine that dies more often than this on one drive is given up on.
local MAX_STALLS = 5
local HOTWIRE_TRIES = 3
local HOTWIRE_MS = 6000
local HOTWIRE_MAINTENANCE = 4
local HOTWIRE_LEVEL = { mechanic = 3, electrician = 5 }
-- Below this charge the battery cannot start the engine (the game's own limit).
local BATTERY_MIN = 0.1
-- Headlights on from this hour until NIGHT_TO.
local NIGHT_FROM = 20
local NIGHT_TO = 6

Driving.drives = {}

local function wrap(a)
    while a > pi do a = a - 2 * pi end
    while a < -pi do a = a + 2 * pi end
    return a
end

-- The vehicle a body sits in, or nil.
function Driving.vehicleOf(body)
    return body and body:getVehicle() or nil
end

-- Where one gets in or out by a seat's door (world x, y).
function Driving.doorOf(vehicle, seat)
    local outside = vehicle:getPassengerPosition(seat, "outside")
    if not outside then return nil end
    local pos = vehicle:getWorldPos(outside:getOffset(), Vector3f.new())
    return pos:x(), pos:y()
end

function Driving.wheelFree(vehicle, leader)
    if not leader or leader:getVehicle() ~= vehicle or vehicle:getSeat(leader) <= 0 then return false end
    return vehicle:isSeatInstalled(0) and not vehicle:isSeatOccupied(0)
end

function Driving.freeSeat(vehicle, body, wheel)
    if wheel and vehicle:isSeatInstalled(0) and not vehicle:isSeatOccupied(0) and not vehicle:isEnterBlocked(body, 0) then
        return 0
    end
    local best, bestSq
    for seat = 1, vehicle:getMaxPassengers() - 1 do
        if vehicle:isSeatInstalled(seat) and not vehicle:isSeatOccupied(seat)
            and not vehicle:isEnterBlocked(body, seat) then
            local x, y = Driving.doorOf(vehicle, seat)
            if x then
                local dx, dy = x - body:getX(), y - body:getY()
                local dSq = dx * dx + dy * dy
                if not bestSq or dSq < bestSq then best, bestSq = seat, dSq end
            end
        end
    end
    return best
end

local seated, seatedN = {}, 0
local bodyCars = {}
function Driving.shield(body, on)
    if body:isGodMod() ~= on then body:setGodMod(on, true) end
    if on and not seated[body] then
        seated[body], seatedN = true, seatedN + 1
    elseif not on and seated[body] then
        seated[body], seatedN = nil, seatedN - 1
    end
end

-- Enters the seat now (no walk to the door yet). Returns true if seated.
function Driving.enter(body, vehicle, seat)
    if not body or not vehicle or vehicle:isSeatOccupied(seat) then return false end
    if not vehicle:enter(seat, body) then
        Log.info("AI", "entrar no carro falhou (banco %d)", seat)
        return false
    end
    Driving.shield(body, true)
    bodyCars[vehicle] = true
    vehicle:setCharacterPosition(body, seat, "inside")
    ViewpointSeats.sit(body)
    vehicle:setPreviouslyEntered(true)
    local personId = Body.personIdOf(body)
    local person = personId and Persons.get(personId)
    if person then person.vehicle = { id = vehicle:getSqlId(), seat = seat } end
    Log.info("AI", "entrou no carro %d, banco %d", vehicle:getSqlId(), seat)
    return true
end

-- The vehicle with this sqlId within `radius` tiles of (x, y), or nil.
function Driving.findVehicle(id, x, y, z, radius)
    local cell = getCell()
    for dx = -radius, radius do
        for dy = -radius, radius do
            local square = cell:getGridSquare(math.floor(x) + dx, math.floor(y) + dy, z)
            local v = square and square:getVehicleContainer()
            if v and v:getSqlId() == id then return v end
        end
    end
    return nil
end

function Driving.reseat(person, body)
    local was = person.vehicle
    if not was then return end
    local vehicle = Driving.findVehicle(was.id, person.x, person.y, math.floor(person.z or 0), 4)
    person.vehicle = nil
    if vehicle and Driving.enter(body, vehicle, was.seat) then return end
    person.driveTo = nil
    Log.info("AI", "%s: o carro %d sumiu ou o banco esta ocupado; fica fora", Persons.fullName(person), was.id)
end

function Driving.exit(body)
    local vehicle = Driving.vehicleOf(body)
    if not vehicle then return true end
    local seat = vehicle:getSeat(body)
    if seat >= 0 and vehicle:isExitBlocked(seat) then
        for other = 0, vehicle:getMaxPassengers() - 1 do
            if other ~= seat and not vehicle:isExitBlocked(other) then seat = other break end
        end
    end
    vehicle:exit(body)
    Driving.shield(body, false)
    ViewpointSeats.stand(body)
    local personId = Body.personIdOf(body)
    local person = personId and Persons.get(personId)
    if person then person.vehicle, person.driveTo = nil, nil end
    if personId then Driving.drives[personId] = nil end
    local x, y
    if seat >= 0 then x, y = Driving.doorOf(vehicle, seat) end
    if x then
        body:setX(x); body:setY(y)
        body:setNextX(x); body:setNextY(y)
    end
    Log.info("AI", "saiu do carro %d", vehicle:getId())
    return true
end

-- Whether the driver of this car is on a drive or a trip (its riders sit).
local function driverBusy(vehicle)
    local driver = vehicle:getDriver()
    local id = driver and Body.personIdOf(driver)
    if not id then return false end
    local p = Persons.get(id)
    return Driving.drives[id] ~= nil or (p and (p.carTrip or p.driveTo)) and true or false
end

function Driving.think(personId, person, body, mind, now)
    local vehicle = body:getVehicle()
    if not person.vehicle then person.vehicle = { id = vehicle:getSqlId(), seat = vehicle:getSeat(body) } end
    if vehicle:isDriver(body) then
        -- Driving through the world (Traffic.lua) has its own turn.
        if person.carTrip then return require("LivingWorld/Traffic").think(personId, person, body, vehicle, mind, now) end
        local to = person.driveTo
        -- Driving its leader (Driving.chauffeur): the leader got out, it stops.
        if to and person.leader then
            local leader = Perception.playerByName(person.leader)
            if not leader or leader:getVehicle() ~= vehicle then
                if Driving.drives[personId] then
                    Driving.halt(personId)
                else
                    person.driveTo = nil
                end
                return
            end
        end
        if to and not Driving.drives[personId] then
            if person.leader then Driving.chauffeurOn(personId, to[1], to[2]) else Driving.goTo(personId, to[1], to[2]) end
        end
        if to or Driving.drives[personId] then return end
    end
    if not person.leader then
        if not person.carTrip and not driverBusy(vehicle) and abs(vehicle:getCurrentSpeedKmHour()) < 2 then
            Driving.exit(body)
            if not body:getVehicle() then
                Log.info("AI", "%s: sem viagem, desce do carro %d", Persons.fullName(person), vehicle:getSqlId())
            end
        end
        return
    end
    if person.order == "stay" then
        if abs(vehicle:getCurrentSpeedKmHour()) < 2 then
            Driving.exit(body)
            if not body:getVehicle() then
                person.anchor = { x = body:getX(), y = body:getY(), z = body:getZ() }
                Log.info("AI", "%s: desce do carro para ficar ali", Persons.fullName(person))
            end
        end
        return
    end
    local leader = Perception.playerByName(person.leader)
    if leader and leader:getVehicle() == vehicle then
        mind.leaveCarAt = nil
        return
    end
    if not mind.leaveCarAt then
        mind.leaveCarAt = now + LEAVE_MIN_MS + ZombRand(LEAVE_MAX_MS - LEAVE_MIN_MS)
    elseif now >= mind.leaveCarAt and abs(vehicle:getCurrentSpeedKmHour()) < 2 then
        mind.leaveCarAt = nil
        Driving.exit(body)
    end
end

local function newDrive(vehicle, opts)
    return {
        vehicle = vehicle, points = {}, next = 1,
        cruise = opts.cruise or CRUISE_KMH, onEnd = opts.onEnd,
        goal = opts.goal, reached = opts.reached ~= false, replans = 0, tries = 0,
        near = opts.near or END_TILES,
    }
end

local function driverCar(personId)
    local body = Body.get(personId)
    local vehicle = Driving.vehicleOf(body)
    if not vehicle or not vehicle:isDriver(body) then return nil end
    return vehicle
end

function Driving.start(personId, points, opts)
    local vehicle = driverCar(personId)
    if not vehicle or #points == 0 then return false end
    local drive = newDrive(vehicle, opts or {})
    drive.points = points
    Driving.drives[personId] = drive
    Log.info("AI", "dirigindo o carro %d: %d pontos, ate %.0f,%.0f", vehicle:getId(), #points,
        points[#points][1], points[#points][2])
    return true
end

local WAY_LOOKS = { 55, 40, 25, 12 }
local WAY_WINDOW = 6
local WAY_LOST = 60
-- (Defined after roadGoal, which it uses.)
local partTarget

local function plan(drive, fx, fy)
    local v = drive.vehicle
    local tx, ty, final, guide = partTarget(drive, v, fx, fy)
    drive.target, drive.partFinal, drive.plannedAt = { tx, ty }, final, getTimestampMs()
    drive.job = Roads.plan(v:getX(), v:getY(), tx, ty, v, fx, fy, guide)
end

-- Drives the body's vehicle to (x, y) by the streets. Same opts as start.
function Driving.goTo(personId, x, y, opts)
    local vehicle = driverCar(personId)
    if not vehicle then return false end
    opts = opts or {}
    local drive = newDrive(vehicle, opts)
    drive.goal = { x, y }
    -- (The way it faces: setting off the other way costs a turn round.)
    local facing = vehicle:getForwardVector(Vector3f.new())
    local fx, fy = facing:x(), facing:z()
    local flen = sqrt(fx * fx + fy * fy)
    if flen > 0.01 then fx, fy = fx / flen, fy / flen else fx, fy = nil, nil end
    local length
    drive.way, length = StreetMap.route(vehicle:getX(), vehicle:getY(), x, y, fx, fy)
    plan(drive)
    Driving.drives[personId] = drive
    local person = Persons.get(personId)
    person.driveTo, person.driveEnd = { x, y }, nil
    Log.info("AI", "vai dirigir o carro %d ate %.0f,%.0f (%s)", vehicle:getId(), x, y,
        drive.way and string.format("pelas ruas: %d pontos, %.0f tiles", #drive.way, length) or "sem rota pelas ruas do mapa")
    return true
end

function Driving.finish(personId, reason)
    local drive = Driving.drives[personId]
    if not drive then return end
    Driving.drives[personId] = nil
    local person = Persons.get(personId)
    if person then person.driveTo, person.driveEnd = nil, reason end
    local v = drive.vehicle
    -- Parked: engine and lights off, as a player would leave it.
    if v:isEngineRunning() then
        v:shutOff()
    end
    if v:getHeadlightsOn() then v:setHeadlightsOn(false) end
    if v:isRegulator() then v:setRegulator(false) end
    Log.info("AI", "direcao terminou: %s em %.1f,%.1f (%d encostos, %d ticks acima da velocidade, pico %.0f km/h)", reason,
        v:getX(), v:getY(), drive.contacts or 0, drive.spikes or 0, drive.topKmh or 0)
    if drive.onEnd then drive.onEnd(personId, reason) end
end

-- Stops the drive where it is: it brakes, then ends "halted".
function Driving.halt(personId)
    local drive = Driving.drives[personId]
    if drive then drive.halting = true end
end

local CHAUFFEUR_MIN_TILES = 10
local CHAUFFEUR_NEAR, CHAUFFEUR_CLOSE = 6, 10

-- What the driver says when a drive for its leader ends, by reason.
local CHAUFFEUR_LINES = {
    arrived = "DriveArrived", halted = "DriveStopped", noRoute = "DriveNoRoute", stuck = "DriveStuck",
    lost = "DriveStuck", noKey = "DriveNoKey", noFuel = "DriveNoFuel", noBattery = "DriveNoBattery",
    noStart = "DriveNoStart", engine = "DriveNoStart",
}

local function chauffeurEnd(personId, reason, x, y)
    local body = Body.get(personId)
    local v = body and body:getVehicle()
    if (reason == "stuck" or reason == "noRoute") and v then
        local dx, dy = x - v:getX(), y - v:getY()
        if dx * dx + dy * dy <= CHAUFFEUR_CLOSE * CHAUFFEUR_CLOSE then reason = "arrived" end
    end
    Log.info("AI", "%s: levar o lider terminou (%s)", Persons.fullName(Persons.get(personId)), reason)
    local line = CHAUFFEUR_LINES[reason]
    if line then require("LivingWorld/Speech").say(personId, body, line, true) end
end

function Driving.teamDriver(player)
    local vehicle = player and player:getVehicle()
    local driver = vehicle and vehicle:getDriver()
    local id = driver and Body.personIdOf(driver)
    local person = id and Persons.get(id)
    if not person or person.leader ~= player:getUsername() then return nil end
    return id, driver
end

local GOAL_SNAP, GOAL_EDGE = 8, 3
local function roadGoal(v, x, y)
    local cell = getCell()
    local function road(sx, sy)
        return Roads.ground(cell:getGridSquare(sx, sy, 0), v) == "road"
    end
    local cx, cy = math.floor(x), math.floor(y)
    local best, bestScore
    for dy = -GOAL_SNAP, GOAL_SNAP do
        for dx = -GOAL_SNAP, GOAL_SNAP do
            local sx, sy = cx + dx, cy + dy
            if road(sx, sy) then
                local roomX, roomY = GOAL_EDGE, GOAL_EDGE
                for d = 1, GOAL_EDGE do
                    if roomX == GOAL_EDGE and not (road(sx + d, sy) and road(sx - d, sy)) then roomX = d - 1 end
                    if roomY == GOAL_EDGE and not (road(sx, sy + d) and road(sx, sy - d)) then roomY = d - 1 end
                end
                local room = math.min(roomX, roomY)
                local score = room * 100 - (dx * dx + dy * dy)
                if not bestScore or score > bestScore then best, bestScore = { sx + 0.5, sy + 0.5 }, score end
            end
        end
    end
    if not best then return x, y end
    return best[1], best[2]
end

partTarget = function(drive, v, fx, fy)
    local goal, way = drive.goal, drive.way
    if not way then return goal[1], goal[2], true end
    local x, y = v:getX(), v:getY()
    -- The car's place on the way: piece i, u along it.
    local at = drive.wayAt or 1
    local bi, bu, bd
    for i = at, math.min(#way - 1, at + WAY_WINDOW) do
        local a, b = way[i], way[i + 1]
        local dx, dy = b[1] - a[1], b[2] - a[2]
        local len2 = dx * dx + dy * dy
        local u = len2 > 0 and ((x - a[1]) * dx + (y - a[2]) * dy) / len2 or 0
        if u < 0 then u = 0 elseif u > 1 then u = 1 end
        local px, py = a[1] + dx * u - x, a[2] + dy * u - y
        local d = px * px + py * py
        if not bd or d < bd then bi, bu, bd = i, u, d end
    end
    if bd > WAY_LOST * WAY_LOST then
        way = StreetMap.route(x, y, goal[1], goal[2], fx, fy)
        drive.way, drive.wayAt, drive.wayNext = way, nil, nil
        Log.info("AI", "carro %d: longe da rota das ruas em %.0f,%.0f, %s", v:getId(), x, y,
            way and "outra achada" or "nenhuma daqui")
        if not way then return goal[1], goal[2], true end
        bi, bu = 1, 0
    end
    drive.wayAt = bi
    local cell = getCell()
    local n = #way
    local tx, ty, final, k
    for _, look in ipairs(WAY_LOOKS) do
        local a, b = way[bi], way[bi + 1]
        local px, py = a[1] + (b[1] - a[1]) * bu, a[2] + (b[2] - a[2]) * bu
        local left = look
        k, final = bi, false
        while true do
            b = way[k + 1]
            local seg = sqrt((b[1] - px) * (b[1] - px) + (b[2] - py) * (b[2] - py))
            if seg >= left then
                px, py = px + (b[1] - px) * left / seg, py + (b[2] - py) * left / seg
                break
            end
            left, px, py, k = left - seg, b[1], b[2], k + 1
            if k >= n then
                final = true
                break
            end
        end
        tx, ty = px, py
        if final or cell:getGridSquare(math.floor(tx), math.floor(ty), 0) then break end
    end
    -- The pieces of the way this route runs along (Roads keeps near them).
    local guide = {}
    for i = bi, math.min(n, k + 1) do guide[#guide + 1] = way[i] end
    if final then
        drive.wayNext = n + 1
        return goal[1], goal[2], true, guide
    end
    drive.wayNext = k + 1
    -- (The line is the street's centre, or near it: a square to drive on.)
    tx, ty = roadGoal(v, tx, ty)
    return tx, ty, false, guide
end

function Driving.chauffeurOn(personId, x, y)
    return Driving.goTo(personId, x, y, {
        near = CHAUFFEUR_NEAR,
        onEnd = function(id, reason) chauffeurEnd(id, reason, x, y) end,
    })
end

function Driving.chauffeur(player, x, y)
    local id, body = Driving.teamDriver(player)
    if not id then return false end
    local v = player:getVehicle()
    x, y = roadGoal(v, x, y)
    local dx, dy = x - v:getX(), y - v:getY()
    if dx * dx + dy * dy < CHAUFFEUR_MIN_TILES * CHAUFFEUR_MIN_TILES then
        require("LivingWorld/Speech").say(id, body, "DriveNear", true)
        return false
    end
    if not Driving.chauffeurOn(id, x, y) then return false end
    require("LivingWorld/Speech").say(id, body, "DriveGo", true)
    Log.info("AI", "%s leva %s ate %.0f,%.0f", Persons.fullName(Persons.get(id)), player:getUsername(), x, y)
    return true
end

-- Whether the team's driver of the player's car is driving somewhere.
function Driving.chauffeuring(player)
    local id = Driving.teamDriver(player)
    return id ~= nil and Driving.drives[id] ~= nil
end

-- The player asks its team's driver to stop. Returns true if it was driving.
function Driving.stopFor(player)
    local id = Driving.teamDriver(player)
    if not id or not Driving.drives[id] then return false end
    Driving.halt(id)
    return true
end

local function planStep(personId, drive, x, y, fx, fz)
    local done, points, reached, expanded = Roads.resume(drive.job)
    if not done then return false end
    local job = drive.job
    drive.job = nil
    local target = drive.target or drive.goal
    Log.info("AI", "rota de carro ate %.0f,%.0f (%s): %s, %d pontos, %d quadrados, %d ticks, %d ms%s",
        target[1], target[2], drive.partFinal and "o destino" or "um trecho da rota das ruas",
        points and (reached and "chega" or "parcial") or "sem saída",
        points and #points or 0, expanded or 0, job.ticks, getTimestampMs() - job.started,
        job.error and (" (erro: " .. job.error .. ")") or (points and points.explore and " (beco: vai ate a borda do mapa carregado)")
            or (points and points.closest and " (sem caminho ate la: vai ate o asfalto mais perto)") or "")
    if not points or #points == 0 then
        Driving.finish(personId, "noRoute")
        return true
    end
    -- Skip the first points the car has already passed.
    local first = 1
    while first < #points do
        local dx, dy = points[first][1] - x, points[first][2] - y
        if dx * dx + dy * dy > BEHIND_TILES * BEHIND_TILES or dx * fx + dy * fz > 0 then break end
        first = first + 1
    end
    drive.points, drive.next = points, first
    drive.reached = (reached or points.closest == true) and drive.partFinal ~= false
    if reached then drive.replans = 0 end
    drive.legFrom, drive.aim = first > 1 and points[first - 1] or { x, y }, nil
    drive.stuckSince = nil
    return true
end

local function hotwireLevel(person)
    local job = person.roots and person.roots.job
    if job and HOTWIRE_LEVEL[job] then return HOTWIRE_LEVEL[job] end
    local maintenance = Skills.level(person, "Maintenance")
    if maintenance >= HOTWIRE_MAINTENANCE then return maintenance - 2 end
    return nil
end

local function batteryCharge(v)
    local battery = v:getBattery()
    local item = battery and battery:getInventoryItem()
    return item and item:getCurrentUsesFloat() or 0
end

local function fuelLeft(v)
    local tank = v:getPartById("GasTank")
    return tank and tank:getInventoryItem() and tank:getContainerContentAmount() or 0
end

local function keyInCar(v)
    for seat = 0, v:getMaxPassengers() - 1 do
        local c = v:getCharacter(seat)
        if c and instanceof(c, "IsoPlayer") and c:getInventory():haveThisKeyId(v:getKeyId()) then return true end
    end
    return false
end

local function engineReady(personId, drive, v, body, now)
    if v:isEngineRunning() then
        if not drive.running then drive.running, drive.starts = true, 0 end
        drive.ran = true
        return true
    end
    if drive.running then
        drive.running = false
        drive.stalls = (drive.stalls or 0) + 1
        Log.info("AI", "%s: o motor apagou (%d)", Persons.fullName(Persons.get(personId)), drive.stalls)
        if drive.stalls > MAX_STALLS then
            Driving.finish(personId, "engine")
            return false
        end
    end
    -- The game's start and stop take a moment (Starting, Stalling...).
    local state = tostring(v:getEngineState())
    if state ~= "Idle" and state ~= "StartingFailed" and state ~= "StartingFailedNoPower" then return false end
    if now < (drive.startAt or 0) then return false end
    local person = Persons.get(personId)
    local name = Persons.fullName(person)
    if fuelLeft(v) <= 0 then
        Log.info("AI", "%s: o carro esta sem gasolina", name)
        Driving.finish(personId, "noFuel")
        return false
    end
    if batteryCharge(v) < BATTERY_MIN or state == "StartingFailedNoPower" then
        Log.info("AI", "%s: a bateria do carro esta fraca", name)
        Driving.finish(personId, "noBattery")
        return false
    end
    if drive.ran and not v:isEngineWorking() then
        Driving.finish(personId, "engine")
        return false
    end
    local haveKey = body:getInventory():haveThisKeyId(v:getKeyId()) ~= nil or v:isKeysInIgnition() or keyInCar(v)
    if not haveKey and not v:isHotwired() then
        local level = hotwireLevel(person)
        drive.hotwires = (drive.hotwires or 0) + 1
        if not level or v:isHotwiredBroken() or drive.hotwires > HOTWIRE_TRIES then
            Log.info("AI", "%s: sem a chave do carro%s", name, level and " (a ligacao direta nao deu)" or "")
            Driving.finish(personId, "noKey")
            return false
        end
        Log.info("AI", "%s: fazendo ligacao direta (nivel %d, tentativa %d)", name, level, drive.hotwires)
        v:tryHotwire(level)
        drive.startAt = now + HOTWIRE_MS
        return false
    end
    drive.starts = (drive.starts or 0) + 1
    if drive.starts > START_TRIES then
        Log.info("AI", "%s: o motor nao pegou", name)
        Driving.finish(personId, "noStart")
        return false
    end
    Log.info("AI", "%s: dando partida (%s, tentativa %d)", name, haveKey and "chave" or "ligacao direta", drive.starts)
    v:tryStartEngine(haveKey)
    drive.startAt = now + START_RETRY_MS
    return false
end

local function otherCar(square, v)
    local car = square and square:getVehicleContainer()
    return car ~= nil and car ~= v
end

local function stopsCar(square, v)
    if square:getTree() or square:getBuilding() or square:getRoom() then return true end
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
                    or Roads.avoid[Roads.key(square:getX(), square:getY())])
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
function Driving.debugLanes(v, ax, ay, bx, by, width)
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

local function aim(drive, v, x, y, speed, now)
    if drive.aim and now < (drive.aimAt or 0) then return drive.aim end
    drive.aimAt = now + AIM_EVERY_MS
    local points, i = drive.points, drive.next
    local from = drive.legFrom or { x, y }
    local px, py, qx, qy = from[1], from[2], points[i][1], points[i][2]
    local lx, ly = qx - px, qy - py
    local len2 = lx * lx + ly * ly
    local t = len2 > 0 and math.max(0, math.min(1, ((x - px) * lx + (y - py) * ly) / len2)) or 1
    local cx, cy = px + lx * t, py + ly * t
    local far = math.min(AIM_MAX, AIM_MIN + abs(speed) / AIM_PER_KMH)
    local candidates, j, walked = {}, i, 0
    while walked < far and points[j] do
        local dx, dy = points[j][1] - cx, points[j][2] - cy
        local d = sqrt(dx * dx + dy * dy)
        if d < 0.001 then
            j = j + 1
        else
            local step = math.min(AIM_STEP, d, far - walked)
            cx, cy = cx + dx / d * step, cy + dy / d * step
            walked = walked + step
            candidates[#candidates + 1] = { cx, cy }
            if d - step < 0.001 then j = j + 1 end
        end
    end
    local pick = candidates[1] or { qx, qy }
    for k = #candidates, 2, -1 do
        if laneClear(v, x, y, candidates[k][1], candidates[k][2]) then
            pick = candidates[k]
            break
        end
    end
    drive.aim = pick
    return pick
end

local fwd, velocity, impulse, lever = Vector3f.new(), Vector3f.new(), Vector3f.new(), Vector3f.new()

local function cornerSpeed(points, from, x, y, want)
    local px, py, travelled = x, y, 0
    for i = from, #points - 1 do
        local a, b = points[i], points[i + 1]
        travelled = travelled + sqrt((a[1] - px) ^ 2 + (a[2] - py) ^ 2)
        if travelled > LOOK_TURN_TILES then break end
        local bend = abs(wrap(atan2(b[2] - a[2], b[1] - a[1]) - atan2(a[2] - py, a[1] - px)))
        if bend > SHARP_TURN then want = math.min(want, TURN_KMH + travelled * CORNER_KMH_PER_TILE) end
        px, py = a[1], a[2]
    end
    return want
end

Driving.trace = false
local TRACE_MS = 500
local SPIKE_KMH = 20
local PARTS = {
    { "frente", 1, 0 }, { "frente-esq", 1, -1 }, { "frente-dir", 1, 1 }, { "lado-esq", 0, -1 },
    { "lado-dir", 0, 1 }, { "tras", -1, 0 }, { "tras-esq", -1, -1 }, { "tras-dir", -1, 1 },
}

local function halfSize(v)
    local ext = v:getScript():getExtents()
    return ext:x() / 2, ext:z() / 2
end

-- The compass word of a heading (radians; 0 east, y grows to the south).
local function compass(heading)
    local words = { "L", "SE", "S", "SO", "O", "NO", "N", "NE" }
    -- (Kahlua's % keeps the sign: the angle is brought to 0..2pi first.)
    while heading < 0 do heading = heading + 2 * pi end
    local i = math.floor((heading + pi / 8) / (pi / 4))
    return words[i % 8 + 1]
end

local function contacts(personId, drive, v, x, y, fx, fz, speed)
    if not isDebugEnabled() then return end
    local hw, hl = halfSize(v)
    -- Left of the heading: (fz, -fx) (y grows to the south).
    local lx, ly = fz, -fx
    drive.touching = drive.touching or {}
    for _, part in ipairs(PARTS) do
        local name = part[1]
        local px = x + fx * hl * part[2] - lx * hw * part[3]
        local py = y + fz * hl * part[2] - ly * hw * part[3]
        local what, a, b = walkLine(v, x, y, px, py, true)
        local touching = what == "wall" or what == "solid"
        if touching and not drive.touching[name] then
            drive.contacts = (drive.contacts or 0) + 1
            local where = what == "wall" and string.format("parede/cerca entre %d,%d e %d,%d", a:getX(), a:getY(), b:getX(), b:getY())
                -- (Its own car stands on the squares under it: not "carro".)
                or string.format("%s em %d,%d", a:getTree() and "arvore" or (a:getBuilding() or a:getRoom()) and "predio" or "carro",
                    a:getX(), a:getY())
            Log.info("AI", "carro %d: encostou (%s em %.1f,%.1f): %s, a %.0f km/h", v:getId(), name, px, py, where, speed)
        end
        drive.touching[name] = touching or nil
    end
    local top = (drive.cruise or CRUISE_KMH) + SPIKE_KMH
    if abs(speed) > top then
        drive.spikes = (drive.spikes or 0) + 1
        if abs(speed) > (drive.topKmh or 0) then
            drive.topKmh = abs(speed)
            Log.info("AI", "carro %d: pico de velocidade %.0f km/h em %.1f,%.1f", v:getId(), speed, x, y)
        end
    end
end

local function trace(drive, v, x, y, fx, fz, speed, now, target, want, braking, side, push)
    if not (Driving.trace and isDebugEnabled()) or now < (drive.traceAt or 0) then return end
    drive.traceAt = now + TRACE_MS
    v:getLinearVelocity(velocity)
    local vx, vz = velocity:x(), velocity:z()
    local slip = math.deg(atan2(abs(vz * fx - vx * fz), abs(vx * fx + vz * fz)))
    local heading = atan2(fz, fx)
    local point = drive.points[drive.next]
    Log.info("AI", "carro %d: em %.1f,%.1f rumo %.0f (%s) %.0f km/h (jogo %.0f) deriva %.0f giro %.0f/s lado %.1f empurra %.1f%s alvo %.1f,%.1f ponto %d/%d %s quer %.0f%s",
        v:getId(), x, y, math.deg(heading), compass(heading), speed, v:getCurrentSpeedKmHour(), abs(speed) > 2 and slip or 0, math.deg(drive.yaw or 0),
        side, push, v:isRegulator() and " acelerador" or "", target[1], target[2], drive.next, #drive.points,
        point and string.format("%.0f,%.0f", point[1], point[2]) or "-", want, braking and " freando" or "")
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
            -- PZ Butter: LW-1 - variant B: the coarse box re-check is gone; ahead()'s window is a
            -- rotation of the same constraint, so it rejects everything the box rejected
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

local function forwardKmh(v, heading)
    v:getLinearVelocity(velocity)
    return (velocity:x() * math.cos(heading) + velocity:z() * math.sin(heading)) * 3.6
end

-- Where the driver sits (its offset), to put it back after updatePhysics.
local function seatOffset(drive, v)
    if drive.seat == nil then
        local position = v:getPassengerPosition(0, "inside")
        drive.seat = position and position:getOffset() or false
        if not drive.seat then Log.info("AI", "carro %d: sem a posicao do motorista; dirige sem os pedais do jogo", v:getId()) end
    end
    return drive.seat
end

local function controls(v, drive, body)
    local offset = seatOffset(drive, v)
    if not offset or not v:isEngineRunning() then return end
    local parts = v:needPartsUpdate()
    v:clearPassenger(0)
    v:updatePhysics()
    v:setPassenger(0, body, offset)
    v:setNeedPartsUpdate(parts)
end

local function pedals(v, drive, body, heading, want, yawWant, now)
    local speed = forwardKmh(v, heading)
    -- The turning rate it has, from the last tick.
    local dt = (now - (drive.headingAt or now)) / 1000
    local yaw = 0
    if drive.lastHeading and dt > 0 and dt <= MAX_DT then yaw = wrap(heading - drive.lastHeading) / dt end
    drive.lastHeading, drive.headingAt, drive.yaw = heading, now, yaw
    drive.spun = (drive.spun or 0) + abs(yaw) * math.min(dt, MAX_DT)
    -- Gas, brake, backing.
    local fast = getGameSpeed() > 1
    local gas, push = false, 0
    if want > 0 then
        if speed < -0.5 then
            push = BRAKE_PUSH
        elseif speed > want + BRAKE_OVER_KMH then
            push = -BRAKE_PUSH
        elseif speed < want + OVER_KMH then
            if fast then
                push = math.max(0, math.min(PUSH_MAX, DRAG + (want - speed) / 3.6 * GAIN))
            else
                gas = true
            end
            if drive.climbing then push = math.max(push, CLIMB_PUSH) end
        end
    elseif want < 0 then
        if speed > 0.5 then
            push = -BRAKE_PUSH
        else
            push = math.max(-BACK_PUSH_MAX, math.min(0, -DRAG + (want - speed) / 3.6 * GAIN))
        end
    elseif abs(speed) > 0.5 then
        push = -BRAKE_PUSH * math.min(1, abs(speed) / 3) * (speed > 0 and 1 or -1)
    end
    if gas then v:setRegulatorSpeed(want) end
    if gas ~= v:isRegulator() then v:setRegulator(gas) end
    -- The wheel: a turning rate within the turning circle, held by feedback.
    local side = 0
    -- (Tight, the wheel works from a crawl: boxed in, it would never get faster.)
    if abs(speed) >= (drive.tight and TIGHT_STEER_KMH or STEER_MIN_KMH) then
        local most = math.min(YAW_MAX, abs(speed) / 3.6 / (drive.radius or MIN_TURN_RADIUS))
        local wanted = math.max(-most, math.min(most, yawWant))
        side = math.deg(wanted) * SIDE_FF + math.deg(wanted - yaw) * SIDE_FB
        side = math.max(-SIDE_MAX, math.min(SIDE_MAX, side))
    end
    v:setPhysicsActive(true)
    if push ~= 0 or side ~= 0 then
        local mass = v:getMass()
        local fx, fz = math.cos(heading), math.sin(heading)
        impulse:set((fx * push - fz * side) * mass, 0, (fz * push + fx * side) * mass)
        lever:set(fx * FRONT, 0, fz * FRONT)
        v:addImpulse(impulse, lever)
    end
    controls(v, drive, body)
    return speed, side, push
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

local function backOff(personId, drive, x, y, now, err, why)
    -- (Not with zombies pushed over: they were what held it.)
    if why == "parado" and not drive.shoves then learnBlock(drive.vehicle, x, y) end
    if drive.tight and not drive.balizaTried and not onStreet(drive.vehicle, x, y) then
        drive.balizaTried = true
        local v = drive.vehicle
        v:getForwardVector(fwd)
        local target = drive.points[drive.next] or drive.goal
        if target then
            local moves, used = Baliza.plan(v, x, y, atan2(fwd:z(), fwd:x()), target[1], target[2])
            if moves then
                drive.balizaExtra = used
                drive.baliza, drive.radius = { moves = moves, i = 1, tx = target[1], ty = target[2] }, Baliza.PUSH_RADIUS
                drive.stuckSince, drive.blockedSince, drive.climbing, drive.heldSince = nil, nil, nil, nil
                drive.reverseUntil, drive.maneuver = nil, nil
                Log.info("AI", "carro %d: baliza em %.1f,%.1f (%d movimentos)", v:getId(), x, y, #moves)
                return
            end
        end
    end
    drive.stuckSince, drive.blockedSince, drive.climbing, drive.heldSince = nil, nil, nil, nil
    local side = drive.turnSide or (abs(err) > SHARP_TURN and (err > 0 and 1 or -1)) or nil
    if side and (drive.maneuvers or 0) < MANEUVERS then
        drive.maneuvers = (drive.maneuvers or 0) + 1
        drive.turnSide = side
        if drive.maneuvers >= K.TIGHT_AFTER then drive.tight, drive.tightAt = true, drive.tightAt or { x, y } end
        local back = (drive.turnFrom and TURN_REVERSE_MS or REVERSE_MS) + REVERSE_MORE_MS * (drive.maneuvers - 1)
        drive.maneuver, drive.reverseUntil, drive.reverseFrom = true, now + back, now
        Log.info("AI", "carro manobrando de re em %.1f,%.1f (%s, %d)", x, y, why, drive.maneuvers)
        return
    end
    local v = drive.vehicle
    v:getForwardVector(fwd)
    local heading = atan2(fwd:z(), fwd:x())
    local last = drive.lastTry
    local moved = last and ((x - last[1]) * (x - last[1]) + (y - last[2]) * (y - last[2]) > TRY_MOVED * TRY_MOVED
        or abs(wrap(heading - last[3])) > TRY_TURNED)
    drive.lastTry = { x, y, heading }
    drive.cycles = (drive.cycles or 0) + 1
    if not (moved and drive.tight and drive.cycles <= TIGHT_CYCLES) then drive.tries = drive.tries + 1 end
    drive.stuckAt = { x, y }
    if drive.tries > UNSTUCK_TRIES then return Driving.finish(personId, "stuck") end
    Log.info("AI", "carro empacado em %.1f,%.1f (%s): dando re (%d)", x, y, why, drive.tries)
    drive.job, drive.turnSide, drive.turnFrom = nil, nil, nil
    v:getForwardVector(fwd)
    local len = sqrt(fwd:x() * fwd:x() + fwd:z() * fwd:z())
    if len > 0.01 then
        local hit, which = bumperHits(v, x, y, fwd:x() / len, fwd:z() / len, 1, K.TIGHT_MARGIN)
        if hit and which ~= 0 then drive.turnSide = -which end
    end
    drive.tight, drive.tightAt = true, drive.tightAt or { x, y }
    drive.reverseUntil, drive.reverseFrom = now + REVERSE_MS * drive.tries, now
end

-- One tick of one drive: speed and heading toward the current waypoint.
local function steer(personId, drive, now)
    local body = Body.get(personId)
    local v = drive.vehicle
    if not body or body:getVehicle() ~= v or not v:isDriver(body) then
        return Driving.finish(personId, "lost")
    end
    local x, y = v:getX(), v:getY()
    local person = Persons.get(personId)
    if drive.goal and not (person and person.carTrip) then
        local CarTravel = require("LivingWorld/CarTravel")
        if CarTravel.outOfReach(v) then
            CarTravel.leave(personId, v, drive.goal[1], drive.goal[2], "trip")
            return
        end
    end
    v:getForwardVector(fwd)
    local fx, fz = fwd:x(), fwd:z()
    local len = sqrt(fx * fx + fz * fz)
    if len < 0.01 then return end
    -- Physics z is the world's y.
    fx, fz = fx / len, fz / len
    local heading = atan2(fz, fx)
    local speed = forwardKmh(v, heading)
    contacts(personId, drive, v, x, y, fx, fz, speed)

    if drive.job and planStep(personId, drive, x, y, fx, fz) and not Driving.drives[personId] then return end
    -- No engine, no drive: it holds the car while getting it started.
    if not engineReady(personId, drive, v, body, now) then
        if v:isRegulator() then v:setRegulator(false) end
        return
    end
    local hour = getGameTime():getHour()
    local night = hour >= NIGHT_FROM or hour < NIGHT_TO
    if v:hasHeadlights() and v:getHeadlightsOn() ~= night then v:setHeadlightsOn(night) end
    -- Stopping where it is (Driving.halt).
    if drive.halting then
        if abs(speed) < 1 then return Driving.finish(personId, "halted") end
        pedals(v, drive, body, heading, 0, 0, now)
        return
    end
    -- A planned way out of a tight spot, move by move; then a new route.
    if drive.baliza then
        local result = Baliza.step(drive, v, body, x, y, heading, speed, now, pedals)
        if result then
            result = Baliza.again(drive, v, x, y, heading, result)
        end
        if result then
            Log.info("AI", "carro %d: baliza %s em %.1f,%.1f", v:getId(), result == "done" and "feita" or "falhou", x, y)
            drive.baliza, drive.radius = nil, nil
            drive.maneuvers, drive.turnSide, drive.turnFrom, drive.maneuver = 0, nil, nil, nil
            -- (Still tight: it moves on by the plan's measure until it got on.)
            if result == "done" then
                drive.tries = 0
                -- Another plan may follow from where this one ended (a few).
                drive.balizas = (drive.balizas or 0) + 1
                if drive.balizas < 4 then drive.balizaTried = nil end
            end
            if drive.goal then plan(drive) end
        end
        return
    end
    -- Backing off what it ran into, turning toward the way on; then a new route.
    if drive.reverseUntil then
        -- Something right behind: the back off ends here.
        local back = drive.tight and select(2, halfSize(v)) + K.TIGHT_MARGIN or edgeReach(v, speed)
        local blockedBack
        if drive.tight then
            blockedBack = not Baliza.fits(v, x - fx * K.TIGHT_MARGIN, y - fz * K.TIGHT_MARGIN, heading, drive.balizaExtra)
        else
            blockedBack = not laneClear(v, x - fx * 1.5, y - fz * 1.5, x - fx * back, y - fz * back, true)
        end
        local behind = blockedBack and "obstaculo"
            or inTheWay(v, x, y, heading, -1, abs(speed)) and "alguem"
            -- (Tight, the street's rules give way: they would hold it still in a wood.)
            or (not drive.tight and drive.turnSide and paved(v, x, y) and not paved(v, x - fx * back, y - fz * back)) and "meio-fio"
            or not drive.tight and outOfStreet(drive, v, x, y, heading, -1, speed) and "fora da rua"
            or nil
        if behind and now < drive.reverseUntil then
            Log.info("AI", "carro %d: re interrompida em %.1f,%.1f (%s atras; faixas %s; ate %.1f)", v:getId(), x, y, behind,
                behind == "obstaculo" and Driving.debugLanes(v, x - fx * 1.5, y - fz * 1.5, x - fx * back, y - fz * back) or "-", back)
            drive.reverseUntil = now
        end
        if now < drive.reverseUntil and not behind then
            local yawWant = (drive.turnSide or 0) * YAW_MAX
            local point = drive.points[drive.next]
            local ahead = edgeReach(v, 0) + 1
            if drive.turnFrom and point and now - (drive.reverseFrom or now) >= TURN_REVERSE_MIN_MS
                and abs(wrap(atan2(point[2] - y, point[1] - x) - heading)) < pi / 2
                and not obstacleAhead(v, x, y, fx, fz, 0, ahead)
                and not (paved(v, x, y) and not paved(v, x + fx * ahead, y + fz * ahead)) then
                drive.reverseUntil = now
            end
            -- Zombies against it holding it: pushed over (as going forward).
            if abs(speed) < 1 and now - (drive.reverseFrom or now) > 300 then shoveZombies(drive, v, x, y, heading, now) end
            local moved, side, push = pedals(v, drive, body, heading, -REVERSE_KMH, yawWant, now)
            trace(drive, v, x, y, fx, fz, speed, now, { x, y }, -REVERSE_KMH, false, side, push)
            -- Not moving back at all: the back off ends here.
            if abs(moved) < 0.5 and now - (drive.reverseFrom or now) > 1000 then drive.reverseUntil = now end
            return
        end
        if abs(speed) > 1 then
            pedals(v, drive, body, heading, 0, 0, now)
            return
        end
        drive.reverseUntil, drive.reverseFrom = nil, nil
        -- A turn backing out goes on along the same route.
        if drive.maneuver then
            drive.maneuver = nil
            return
        end
        if not drive.goal then return Driving.finish(personId, "stuck") end
        plan(drive)
        return
    end
    local points = drive.points
    local n = #points
    -- Waiting for the first route: hold still.
    if n == 0 then
        pedals(v, drive, body, heading, 0, 0, now)
        return
    end
    local point = points[drive.next]
    local last = drive.next == n
    local dx, dy = point[1] - x, point[2] - y
    local dist = sqrt(dx * dx + dy * dy)
    if not drive.reached and not drive.job and n - drive.next < REPLAN_LEFT
        and getTimestampMs() - (drive.plannedAt or 0) >= K.REPLAN_MS then
        drive.replans = drive.replans + 1
        if drive.replans > MAX_REPLANS then return Driving.finish(personId, "noRoute") end
        plan(drive, fx, fz)
    end
    local tightAt = drive.tight and not drive.baliza and drive.tightAt
    if tightAt and speed > K.TIGHT_STEER_KMH
        and (x - tightAt[1]) * (x - tightAt[1]) + (y - tightAt[2]) * (y - tightAt[2]) > K.GOT_ON_TILES * K.GOT_ON_TILES then
        drive.tries, drive.tight, drive.stuckAt, drive.cycles, drive.lastTry = 0, nil, nil, nil, nil
        drive.balizaTried, drive.balizas, drive.balizaExtra, drive.tightAt = nil, nil, nil, nil
        drive.maneuvers = 0
        Log.info("AI", "carro %d: saiu do aperto em %.1f,%.1f, velocidade normal", v:getId(), x, y)
    end
    local passed = false
    if not last and dist <= K.PASS_TILES then
        local after = points[drive.next + 1]
        passed = (x - point[1]) * (after[1] - point[1]) + (y - point[2]) * (after[2] - point[2]) > 0
    end
    if passed or dist <= (last and drive.near or WAYPOINT_TILES) then
        if not last then
            drive.legFrom, drive.aim = point, nil
            drive.next = drive.next + 1
            drive.maneuvers, drive.spun = 0, 0
            local at = drive.stuckAt
            if not at or (x - at[1]) * (x - at[1]) + (y - at[2]) * (y - at[2]) > K.GOT_ON_TILES * K.GOT_ON_TILES then
                drive.tries, drive.tight, drive.stuckAt, drive.cycles, drive.lastTry = 0, nil, nil, nil, nil
                drive.balizaTried, drive.balizas, drive.balizaExtra, drive.tightAt = nil, nil, nil, nil
            end
            return
        end
        if drive.reached and abs(speed) < 1 then return Driving.finish(personId, "arrived") end
    end

    local target = aim(drive, v, x, y, speed, now)
    local err = wrap(atan2(target[2] - y, target[1] - x) - heading)
    if (drive.spun or 0) > ORBIT then
        drive.spun = 0
        Log.info("AI", "carro dando voltas num ponto da rota em %.1f,%.1f (a %.1f tiles)", x, y, dist)
        if not last then
            drive.legFrom, drive.aim = point, nil
            drive.next, drive.maneuvers = drive.next + 1, 0
            return
        end
        if dist <= ORBIT_ARRIVED then return Driving.finish(personId, "arrived") end
        drive.maneuver, drive.reverseUntil, drive.reverseFrom = true, now + REVERSE_MS, now
        return
    end
    if abs(err) < SHARP_TURN then
        drive.turnSide, drive.turnFrom = nil, nil
    elseif not drive.turnSide and abs(err) > TURN_BACK then
        drive.turnSide = roomySide(v, x, y, heading, err)
        drive.turnFrom = { x = x, y = y, heading = heading,
            room = { [1] = room(v, x, y, heading + pi / 2), [-1] = room(v, x, y, heading - pi / 2) } }
        Log.info("AI", "carro dando a volta em %.1f,%.1f pela %s (espaco: %d a direita, %d a esquerda)", x, y,
            drive.turnSide > 0 and "direita" or "esquerda", drive.turnFrom.room[1], drive.turnFrom.room[-1])
    end
    if drive.turnSide and (err > 0 and 1 or -1) ~= drive.turnSide then
        err = drive.turnSide * (2 * pi - abs(err))
    end

    local want = cornerSpeed(points, drive.next, x, y, drive.cruise)
    if abs(err) > SHARP_TURN then want = TURN_KMH end
    -- Slows down for the goal, or for the end of a route still being extended.
    if last and dist < 12 then want = math.min(want, dist * 2) end
    if last and dist <= drive.near then want = 0 end
    local inTheLane = not (last and dist < LOOK_FROM + 2)
    if inTheLane then
        if drive.tight then
            inTheLane = not Baliza.fits(v, x + fx * K.TIGHT_MARGIN, y + fz * K.TIGHT_MARGIN, heading, drive.balizaExtra)
        else
            inTheLane = obstacleAhead(v, x, y, fx, fz, abs(speed), drive.turnSide and edgeReach(v, speed) or nil)
        end
    end
    if inTheLane and abs(err) > TURNING_AWAY and laneClear(v, x, y, target[1], target[2], false, halfSize(v) + K.TURN_SWEEP)
        and not obstacleAhead(v, x, y, fx, fz, abs(speed), edgeReach(v, speed)) then
        inTheLane = false
        want = math.min(want, TURN_KMH / 2)
    end
    if drive.tight then want = math.min(want, K.TIGHT_KMH) end
    -- Turning round on a street: slowly, its edge a kerb (a three-point turn).
    if drive.turnSide and not drive.tight then
        want = math.min(want, TURN_ROUND_KMH)
        local edge = edgeReach(v, speed)
        if not inTheLane and ((paved(v, x, y) and not paved(v, x + fx * edge, y + fz * edge))
            or outOfStreet(drive, v, x, y, heading, 1, speed)) then
            inTheLane = true
        end
    end
    local someone = not inTheLane and inTheWay(v, x, y, heading, 1, abs(speed))
    local braking = inTheLane or someone
    if braking then
        want = 0
        if now - (drive.obstacleLogAt or -OBSTACLE_LOG_MS) >= OBSTACLE_LOG_MS then
            drive.obstacleLogAt = now
            Log.info("AI", "carro freando: %s na frente em %.1f,%.1f", someone and "alguem" or "obstaculo", x, y)
        end
        if abs(speed) < 1 then
            drive.blockedSince = drive.blockedSince or now
            if now - drive.blockedSince >= (someone and WAIT_MS or drive.turnFrom and TURN_BLOCKED_MS or BLOCKED_MS) then
                return backOff(personId, drive, x, y, now, err, someone and "alguem na frente" or "obstaculo na frente")
            end
        end
    else
        drive.blockedSince = nil
    end
    -- Starting from a stop it needs a little speed to turn at all.
    if want > 0 then want = math.max(want, STEER_MIN_KMH + 1) end
    local _, side, push = pedals(v, drive, body, heading, want, err * YAW_P, now)
    trace(drive, v, x, y, fx, fz, speed, now, target, want, braking, side, push)

    if want > 0 and abs(speed) < 1 then
        drive.stuckSince = drive.stuckSince or now
        -- (Its own clock: pushing zombies over starts stuckSince again.)
        drive.heldSince = drive.heldSince or now
        drive.climbing = now - drive.heldSince >= K.CLIMB_AFTER_MS
        if (drive.shoves or 0) < 4 and shoveZombies(drive, v, x, y, heading, now) > 0 then
            drive.shoves = (drive.shoves or 0) + 1
            drive.stuckSince = now
        end
        if now - drive.stuckSince >= STUCK_MS then return backOff(personId, drive, x, y, now, err, "parado") end
    else
        drive.stuckSince, drive.shoves, drive.climbing, drive.heldSince = nil, nil, nil, nil
    end
end

local CRASH = { MIN = 1, SLOW = 6, EVERY_MS = 600, GAP_MS = 200 }
-- [vehicle] = { x, z (velocity), at, next (ms) }
local cars = {}

local function crashed(body, vehicle, damage)
    local id = Body.personIdOf(body)
    local person = id and Persons.get(id)
    if person then require("LivingWorld/Health").crash(person, body, damage, vehicle) end
end

-- The damage of the crash the car had this tick, or false.
local function impact(v, now)
    v:getLinearVelocity(velocity)
    local x, z = velocity:x(), velocity:z()
    local car = cars[v]
    local damage = false
    if car and now - car.at <= CRASH.GAP_MS and now >= car.next then
        local dx, dz = x - car.x, z - car.z
        local delta = sqrt(dx * dx + dz * dz)
        local before = car.x * car.x + car.z * car.z
        if delta > CRASH.MIN and x * x + z * z < before then
            if before < CRASH.SLOW * CRASH.SLOW then delta = delta / 3 end
            damage = delta * 3
            car.next = now + CRASH.EVERY_MS
        end
    end
    if not car then
        car = { next = 0 }
        cars[v] = car
    end
    car.x, car.z, car.at = x, z, now
    return damage
end

local function watchCrashes()
    if seatedN == 0 then
        cars = {}
        return
    end
    local now = getTimestampMs()
    local hits, gone = {}, nil
    for body in pairs(seated) do
        local v = body:getVehicle()
        if v then
            local damage = hits[v]
            if damage == nil then
                damage = impact(v, now)
                hits[v] = damage
            end
            if damage then crashed(body, v, damage) end
        else
            gone = gone or {}
            gone[#gone + 1] = body
        end
    end
    for _, body in ipairs(gone or {}) do
        seated[body], seatedN = nil, seatedN - 1
    end
end

local told = {}

local function freeSeat(v, seat, chr, why)
    v:exit(chr)
    if seated[chr] then seated[chr], seatedN = nil, seatedN - 1 end
    Log.error("BODY", "carro %d: zumbi %s no banco %d sem god mode; tirado do banco", v:getId(), why, seat)
end

local function guardCar(v, ours)
    local zombie = false
    for seat = 0, v:getMaxPassengers() - 1 do
        local chr = v:getCharacter(seat)
        if chr and instanceof(chr, "IsoZombie") then
            zombie = true
            if not chr:isGodMod() then
                if chr:isDead() then
                    freeSeat(v, seat, chr, "morto")
                elseif Body.personIdOf(chr) then
                    Driving.shield(chr, true)
                    Log.error("BODY", "carro %d: corpo no banco %d estava sem god mode; posto de novo", v:getId(), seat)
                elseif ours and not OtherPersons.is(chr) then
                    freeSeat(v, seat, chr, "que nao e mais pessoa")
                elseif not told[chr] then
                    told[chr] = true
                    Log.error("BODY", "carro %d: zumbi de outro mod no banco %d sem god mode (uma batida trava o jogo)",
                        v:getId(), seat)
                end
            end
        end
    end
    return zombie
end

local function guardSeats()
    for v in pairs(bodyCars) do
        if not guardCar(v, true) then bodyCars[v] = nil end
    end
    for i = 0, getNumActivePlayers() - 1 do
        local player = getSpecificPlayer(i)
        local v = player and player:getVehicle()
        if v and not bodyCars[v] then guardCar(v, false) end
    end
end

-- Every tick from Brain: the drives need a steady hand.
function Driving.tick(now)
    guardSeats()
    watchCrashes()
    for personId, drive in pairs(Driving.drives) do
        -- A failing drive is dropped, so the other cars keep going.
        local ok, err = pcall(steer, personId, drive, now)
        if not ok then
            Log.error("AI", "direcao falhou: %s", tostring(err))
            Driving.drives[personId] = nil
        end
    end
end

return Driving
