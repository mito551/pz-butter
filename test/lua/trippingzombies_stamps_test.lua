dofile("test/lua/stubs.lua")
-- TZ-1: cadences as tick stamps. The Workshop original and the fix mod's override are loaded with a
-- trip spy injected at the same anchor and run over the same 1,000-tick, 20-zombie stub world with
-- one fixed-seed ZombRand; the (zombie, tick, kind) trip sequences must be identical, the bump path
-- must block while the cooldown runs and open again after, and getModData must leave the per-tick
-- path (only scan-schedule ticks may read it).
local WORKSHOP = os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local ORIG = WORKSHOP .. "/3746603021/mods/TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua"
local MINE = "mod/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua"

local TICKS, ZOMBIES = 1000, 20
TICKNO = 0   -- globals: the injected trip spy and the loaded files see them
TRIP_LOG = {}
MD_LOG = {}

-- deterministic ZombRand: same seed, same sequence for both runs (global: the loaded file calls it)
local zrState
function ZombRand(a, b)
    if b == nil then b = a - 1; a = 0 end
    zrState = (zrState * 1103515245 + 12345) % 2147483648
    return a + (zrState % (b - a + 1))
end

local function freshGlobals(collision)
    Events = {}
    local names = { "OnTick", "OnGameStart", "EveryHours", "EveryOneMinute", "OnZombieUpdate",
        "OnCharacterCollide", "OnHitZombie", "OnZombieDead", "OnClientCommand" }
    local ev = {}
    for _, n in ipairs(names) do
        local cbs = {}
        ev[n] = { Add = function(fn) cbs[#cbs + 1] = fn end, cbs = cbs }
    end
    Events = ev
    SandboxVars = { TrippingZombies = {
        randomTripChanceShamblers = 50,   -- high: plenty of trips to compare
        collisionTripChanceShamblers = collision and 100 or 4,
        pileUpTripChance = 0, corpseTripChance = 0, stairTripChance = 0,
        ragdollTripChance = 0, tripEffect = 1,   -- EFFECT_STUMBLE: cheap, no fence/ragdoll paths
    } }
    zrState = 20261119
    TICKNO = 0
    TRIP_LOG = {}
    MD_LOG = {}
    getTimestampMs = function() return TICKNO * 33 end
    getGameTime = function() return { getWorldAgeHours = function() return TICKNO / 108000.0 end } end
    instanceof = function(o, class) return class == "IsoZombie" end
    getWorldSoundManager = function() return nil end
end

local function loadFile(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    local anchor = "local function trip(zombie, speedType, overObstacle, glancing)"
    assert(src:find(anchor, 1, true), "trip anchor missing in " .. path)
    src = src:gsub("(local function trip%(zombie, speedType, overObstacle, glancing%))(\r?\n)",
        "%1%2    TRIP_LOG[#TRIP_LOG + 1] = zombie.zid .. \":\" .. TICKNO .. \":\" .. tostring(speedType) .. \":\" .. tostring(glancing)%2", 1)
    assert(loadstring(src, path))()
end

local function makeZombie(id, vx)
    vx = vx or 0.2
    local md = {}
    return {
        zid = id, md = md, mdCalls = {},
        getModData = function(self)
            self.mdCalls[#self.mdCalls + 1] = TICKNO
            MD_LOG[#MD_LOG + 1] = id .. ":" .. TICKNO
            return md
        end,
        getVariableBoolean = function() return false end,
        isDead = function() return false end,
        isCrawling = function() return false end,
        shouldGetUpFromCrawl = function() return false end,
        isKnockedDown = function() return false end,
        isProne = function() return false end,
        isFakeDead = function() return false end,
        isOnFloor = function() return false end,
        isAttacking = function() return false end,
        isMoving = function() return true end,
        getTarget = function() return nil end,
        getBumpType = function() return "" end,
        getSpeedType = function() return 3 end,   -- SHAMBLER
        getMovementLastFrame = function() return { getX = function() return vx end, getY = function() return 0 end } end,
        getCurrentSquare = function() return nil end,
        setBumpType = function() end,
        setUsePhysicHitReaction = function() end,
        setHitFromBehind = function() end,
        setFallOnFront = function() end,
        knockDown = function() end,
    }
end

local function fire(event, ...)
    for _, fn in ipairs(Events[event].cbs) do fn(...) end
end

local function run(path, withBumps, every, ticks)
    every = every or 1
    freshGlobals(withBumps)
    loadFile(path)
    -- the file loads its sandbox at OnGameStart
    fire("OnGameStart")
    local zs = {}
    for i = 1, ZOMBIES do zs[i] = makeZombie(i) end
    local bumps = withBumps and { makeZombie(101), makeZombie(102) } or nil
    for t = 1, ticks or TICKS do
        TICKNO = t
        fire("OnTick")
        for i = 1, ZOMBIES do
            if (t + i) % every == 0 then fire("OnZombieUpdate", zs[i]) end
        end
        if bumps and t % 3 == 0 then
            fire("OnCharacterCollide", bumps[1], bumps[2])
        end
    end
    local log, md = {}, {}
    for i, v in ipairs(TRIP_LOG) do log[i] = v end
    for i, v in ipairs(MD_LOG) do md[i] = v end
    return { log = log, md = md, zs = zs }
end

local function same(a, b)
    if #a ~= #b then return false end
    for i = 1, #a do if a[i] ~= b[i] then return false end end
    return true
end

local orig = run(ORIG, false)
local mine = run(MINE, false)
assert(#orig.log > 20, "the run produced trips to compare, got " .. #orig.log)
assert(same(orig.log, mine.log), "trip sequences identical over 1000 ticks x 20 zombies")
assert(#orig.md >= TICKS * ZOMBIES * 0.9, "original reads ModData on almost every zombie-tick, got " .. #orig.md)
local scanTicks = 0
for _, e in ipairs(mine.md) do
    local _, _, id, t = e:find("(%d+):(%d+)")
    id, t = tonumber(id), tonumber(t)
    if id <= ZOMBIES then
        -- a scan tick (t % 6 == 1 from the first update at tick 1) or a roll-window tick; the roll
        -- window opens at tick 1 and re-arms at 100-150 tick intervals, so reads must never land on
        -- the ~5 of 6 ticks between scans EXCEPT roll windows - approximate bound below
        if (t - 1) % 6 == 0 then scanTicks = scanTicks + 1 end
    end
end
assert(scanTicks >= math.floor(TICKS / 6) * ZOMBIES * 0.9, "scan-schedule reads present, got " .. scanTicks)
assert(#mine.md < TICKS * ZOMBIES * 0.25, "fix reads ModData far less than every tick, got " .. #mine.md)

-- A zombie farther away is updated only every 2nd to 16th tick, and the original counts the zombie's own updates: same trips, and no more
-- scans than one in 6 of its updates. (Counted in game ticks, a zombie at every 8th tick was scanned each time and rolled 8 times as often.)
for _, every in ipairs({ 2, 8, 16 }) do
    local ticks = 1500 * every
    local o, m = run(ORIG, false, every, ticks), run(MINE, false, every, ticks)
    assert(#o.log >= 20, "trips to compare at every " .. every .. ": " .. #o.log)
    assert(same(o.log, m.log), "zombies updated every " .. every .. " ticks trip as in the original: " .. #o.log .. " trips, ours " .. #m.log)
    local updates = math.floor(ticks / every) * ZOMBIES
    assert(#m.md <= updates / 6 * 1.2 + ZOMBIES * 2, "scans at every " .. every .. ": " .. #m.md .. " of " .. updates .. " updates")
end

-- a zombie lying on the floor is looked at for a car on top of it as often as in the original (every 30 of its updates)
local function underChecks(path)
    freshGlobals(false)
    loadFile(path)
    fire("OnGameStart")
    local z, n = makeZombie(1), 0
    z.isOnFloor = function() return true end
    z.isUnderVehicle = function() n = n + 1; return false end
    for t = 1, 3000 do TICKNO = t; fire("OnTick"); fire("OnZombieUpdate", z) end
    return n
end
local uo, um = underChecks(ORIG), underChecks(MINE)
assert(uo >= 90 and math.abs(uo - um) <= 2, "checks for a car on top: original " .. uo .. ", ours " .. um)

-- getModData leaves the per-tick path: one zombie, 30 ticks, no trips, reads only on
-- the scan schedule (ticks 1, 7, 13, 19, 25; the first roll window opens at tick 1 too)
freshGlobals(false)
loadFile(MINE)
fire("OnGameStart")
local z = makeZombie(1)
for t = 1, 30 do
    TICKNO = t
    fire("OnTick")
    fire("OnZombieUpdate", z)
end
local allowed = { [1] = true, [7] = true, [13] = true, [19] = true, [25] = true }
for _, e in ipairs(MD_LOG) do
    local t = tonumber(e:match(":(%d+)$"))
    assert(allowed[t], "getModData on a non-scan tick " .. t)
end

-- the bump path: blocks while the cooldown runs, opens after
local function bumpSeq(path)
    freshGlobals(true)
    loadFile(path)
    fire("OnGameStart")
    local a, b = makeZombie(1, 0.2), makeZombie(2, -0.05)   -- head-on, different speeds: full severity
    local out = {}
    for t = 1, 1200 do
        TICKNO = t
        fire("OnTick")
        -- the bump cadence ticks down in onZombieUpdate, exactly like in game
        fire("OnZombieUpdate", a)
        fire("OnZombieUpdate", b)
        fire("OnCharacterCollide", a, b)
    end
    for _, e in ipairs(TRIP_LOG) do
        if e:sub(1, 2) == "1:" then out[e] = true end
    end
    local t = {}
    for k in pairs(out) do t[#t + 1] = k end
    table.sort(t)
    return t
end
local ob = bumpSeq(ORIG)
local mb = bumpSeq(MINE)
assert(#ob >= 2, "bump trips happened, got " .. #ob)
assert(same(ob, mb), "bump trips block on the cooldown and open again at the same ticks")

-- the four counters a save made before TZ-1 carries are dropped on the zombie's first scan
freshGlobals(false)
loadFile(MINE)
fire("OnGameStart")
local old = makeZombie(7)
old.md.tzCooldown, old.md.tzNextBump, old.md.tzNextScan, old.md.tzNextRoll = 3, 4, 5, 6
TICKNO = 1
fire("OnTick")
fire("OnZombieUpdate", old)
assert(old.md.tzCooldown == nil and old.md.tzNextBump == nil and old.md.tzNextScan == nil
    and old.md.tzNextRoll == nil, "pre-TZ-1 counters left in the zombie's ModData")

-- a refusal (canTrip says no) is remembered for half a second: a crowd raises the event every frame and the full
-- check is some 20 engine crossings. Single player and clients: 0.5 s of frames; server: tick rate / 2.
local function refusals(server, rate, msPerTick)
    freshGlobals(true)
    getTimestampMs = function() return TICKNO * msPerTick end
    isServer = function() return server end
    getPerformance = function() return { getFramerate = function() return rate end } end
    local quiets = 0
    pzbZombieQuiet = function() quiets = quiets + 1 end
    loadFile(MINE)
    fire("OnGameStart")
    local still, other = makeZombie(1), makeZombie(2, -0.05)
    local checks, moving, last, gaps = 0, false, nil, {}
    still.isDead = function()
        checks = checks + 1
        if last then gaps[TICKNO - last] = true end
        last = TICKNO
        return false
    end
    still.isMoving = function() return moving end
    local t = 0
    local function step(n)
        for _ = 1, n do
            t = t + 1
            TICKNO = t
            fire("OnTick")
            fire("OnCharacterCollide", still, other)
        end
    end
    step(3 * math.floor(1000 / msPerTick))
    last, gaps = nil, {}
    step(200)
    local list = {}
    for g in pairs(gaps) do list[#list + 1] = g end
    local refusedQuiets = quiets
    moving = true
    local zr = ZombRand
    ZombRand = function() return 0 end   -- every roll trips, so a trip proves the roll happened
    step(math.floor(500 / msPerTick) + 1)
    ZombRand = zr
    local rolled = false
    for _, e in ipairs(TRIP_LOG) do if e:sub(1, 2) == "1:" then rolled = true end end
    pzbZombieQuiet, isServer, getPerformance = nil, nil, nil
    return table.concat(list, ","), rolled, refusedQuiets
end
local gap, rolled, quiets = refusals(false, 10, 10)   -- 100 fps client
assert(gap == "50", "client at 100 fps re-checks every 50 ticks, got " .. gap)
assert(rolled, "an eligible zombie rolls within half a second")
assert(quiets > 0, "the client tells the quiet skip")
gap = refusals(false, 10, 50)                          -- 20 fps client
assert(gap == "10", "client at 20 fps re-checks every 10 ticks, got " .. gap)
gap, rolled, quiets = refusals(true, 20, 50)           -- server set to 20 ticks a second
assert(gap == "10", "server at tick rate 20 re-checks every 10 ticks, got " .. gap)
assert(rolled, "server: rolls within half a second")
assert(quiets > 0, "a server uses the quiet skip too")
gap = refusals(true, 10, 250)                          -- lagging server: the setting decides, not the clock
assert(gap == "5", "server at tick rate 10 re-checks every 5 ticks, got " .. gap)

Stubs.realPrint("ok")
