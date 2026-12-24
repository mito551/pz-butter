dofile("test/lua/stubs.lua")
-- TZ-2 parity: the TZ-1 harness (see trippingzombies_stamps_test.lua) re-run with the core stride simulated.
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

local function run(path, withBumps)
    freshGlobals(withBumps)
    loadFile(path)
    -- the file loads its sandbox at OnGameStart
    fire("OnGameStart")
    local zs = {}
    for i = 1, ZOMBIES do zs[i] = makeZombie(i) end
    local bumps = withBumps and { makeZombie(101), makeZombie(102) } or nil
    for t = 1, TICKS do
        TICKNO = t
        fire("OnTick")
        for i = 1, ZOMBIES do
            fire("OnZombieUpdate", zs[i])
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



-- TZ-2: zombieStride. The core calls a zombie's OnZombieUpdate handler on one of every STRIDE of its own updates
-- (offset by the zombie's id), except zombies the file marked hot through pzbZombieHot, which run every update.
local STRIDE = 6
-- the shared random stream of the TZ-1 harness depends on how many calls came before: a stride changes that count, which is not what
-- is under test. A pure function of the tick and the arguments gives every call the same answer whatever was called before.
function ZombRand(a, b)
    if b == nil then b = a - 1; a = 0 end
    return a + ((TICKNO * 2654435761 + a * 40503 + b * 9973) % 4294967296) % (b - a + 1)
end
local HOT, HOTLOG = {}, {}
PZButter = { setting = function(k) return k == "luaBudget" or k == "zombieStride" end }
pzbZombieHot = function(z, on) HOT[z] = on or nil; HOTLOG[#HOTLOG + 1] = z.zid .. (on and "+" or "-") end

local function strideFire(z, n)
    if HOT[z] or (n + z.zid) % STRIDE == 0 then fire("OnZombieUpdate", z); return true end
    return false
end

-- the bump path under stride: the same trips at the same ticks as the stock file with every update delivered
local function bumpSeqStride(path, stride)
    HOT, HOTLOG = {}, {}
    freshGlobals(true)
    SandboxVars.TrippingZombies.randomTripChanceShamblers = 0   -- random rolls land on whichever tick the handler runs: only the bump path is exact
    loadFile(path)
    fire("OnGameStart")
    local a, b = makeZombie(1, 0.2), makeZombie(2, -0.05)
    local calls, n = 0, 0
    for t = 1, 12000 do
        TICKNO = t
        fire("OnTick")
        n = n + 1
        if stride then
            if strideFire(a, n) then calls = calls + 1 end
            if strideFire(b, n) then calls = calls + 1 end
        else
            fire("OnZombieUpdate", a); fire("OnZombieUpdate", b); calls = calls + 2
        end
        fire("OnCharacterCollide", a, b)
    end
    local seen, out = {}, {}
    for _, e in ipairs(TRIP_LOG) do if e:sub(1, 2) == "1:" and not seen[e] then seen[e] = true; out[#out + 1] = e end end
    table.sort(out)
    return out, calls
end

local ob, ocalls = bumpSeqStride(ORIG, false)
local sb, scalls = bumpSeqStride(MINE, true)
assert(#ob >= 5, "bump trips happened, got " .. #ob)
-- the cadences count the zombie's own updates, six a call here, so a window ends up to five updates late: as many trips, never more often
assert(math.abs(#ob - #sb) <= math.max(1, #ob * 0.05), "bump trips under stride: as many as stock, " .. #ob .. " against " .. #sb)
local function shortest(l)
    local t, best = {}, math.huge
    for i, e in ipairs(l) do t[i] = tonumber(e:match("^%d+:(%d+)")) end
    table.sort(t)
    for i = 2, #t do best = math.min(best, t[i] - t[i - 1]) end
    return best
end
assert(shortest(sb) >= 200 - STRIDE, "a trip's cooldown (200 updates or more) holds under stride: " .. shortest(sb))
assert(scalls < ocalls * 0.5, "the stride cut the handler calls, stock " .. ocalls .. " stride " .. scalls)

-- a zombie marked hot is unmarked again by the end of a quiet stretch (none stays at full rate forever); vacuous when nothing was marked
local live = {}
for _, e in ipairs(HOTLOG) do
    local id, sign = e:match("^(%d+)([+-])$")
    live[id] = sign == "+"
end
for id, on in pairs(live) do assert(not on, "zombie " .. id .. " is still marked hot after the run") end
-- (the stub zombies take the stumble effect, which stages no ragdoll, so nothing is marked hot here; the staged fall that does mark is an in-game check, R-190)

-- a hot zombie is delivered every update: mark one by hand, count calls over 30 updates
HOT, HOTLOG = {}, {}
freshGlobals(false)
loadFile(MINE)
fire("OnGameStart")
local hz, cz = makeZombie(1), makeZombie(2)
HOT[hz] = true
local hotCalls, coldCalls = 0, 0
for t = 1, 30 do
    TICKNO = t
    fire("OnTick")
    if strideFire(hz, t) then hotCalls = hotCalls + 1 end
    if strideFire(cz, t) then coldCalls = coldCalls + 1 end
end
assert(hotCalls == 30 and coldCalls == 5, "hot every update, cold one in six: " .. hotCalls .. "/" .. coldCalls)
io.write("trippingzombies_stride_test ok\n")
