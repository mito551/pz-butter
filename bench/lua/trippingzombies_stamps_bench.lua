-- TZ-1 microbenchmark: onZombieUpdate per-tick cost, original vs fix vs variants.
-- Usage: luajit bench/lua/trippingzombies_stamps_bench.lua <path to TrippingZombies.lua, or "none">
-- Scenarios: 1000 zombies x 600 ticks, none tripping / 5% with a pending fall.
-- trip() is spy-injected only where needed; the expensive game calls are stubbed cheap.
local path = arg[1]
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local ORIG = WORKSHOP .. "/3746603021/mods/TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua"
local ZOMBIES, TICKS, WARMUP, RUNS = 1000, 600, 4, 40

TICKNO = 0
TRIP_LOG = {}
MD_LOG = {}
local zrState = 20261119
function ZombRand(a, b)
    if b == nil then b = a - 1; a = 0 end
    zrState = (zrState * 1103515245 + 12345) % 2147483648
    return a + (zrState % (b - a + 1))
end

Events = {}
for _, n in ipairs({ "OnTick", "OnGameStart", "EveryHours", "EveryOneMinute", "OnZombieUpdate",
    "OnCharacterCollide", "OnHitZombie", "OnZombieDead", "OnClientCommand" }) do
    local cbs = {}
    Events[n] = { Add = function(fn) cbs[#cbs + 1] = fn end, cbs = cbs }
end
SandboxVars = { TrippingZombies = {
    randomTripChanceShamblers = 50, collisionTripChanceShamblers = 4,
    pileUpTripChance = 0, corpseTripChance = 0, stairTripChance = 0,
    ragdollTripChance = 0, tripEffect = 1,
} }
getTimestampMs = function() return TICKNO * 33 end
instanceof = function(o, c) return c == "IsoZombie" end

local mdCount = 0
local function makeZombie(id, pending)
    local md = {}
    return {
        zid = id,
        getModData = function()
            mdCount = mdCount + 1
            return md
        end,
        getVariableBoolean = function() return pending ~= true and false or false end,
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
        getSpeedType = function() return 3 end,
        getCurrentSquare = function() return nil end,
        setBumpType = function() end,
        setUsePhysicHitReaction = function() end,
        setHitFromBehind = function() end,
        setFallOnFront = function() end,
        knockDown = function() end,
    }
end

local f = assert(io.open(path == "none" and ORIG or path, "r"))
local src = f:read("*a")
f:close()
src = src:gsub("\r\n", "\n")
assert(loadstring(src, path or ORIG))()
for _, fn in ipairs(Events.OnGameStart.cbs) do fn() end
local handlers = Events.OnZombieUpdate.cbs
assert(#handlers == 1, "one OnZombieUpdate handler")

local zs = {}
for i = 1, ZOMBIES do zs[i] = makeZombie(i, i % 20 == 0) end

local function pass()
    for t = 1, TICKS do
        TICKNO = t
        for _, fn in ipairs(Events.OnTick.cbs) do fn() end
        for i = 1, ZOMBIES do
            handlers[1](zs[i])
        end
    end
end

for _ = 1, WARMUP do pass() end
local times = {}
for r = 1, RUNS do
    collectgarbage("collect")
    local t0 = os.clock()
    pass()
    times[#times + 1] = (os.clock() - t0) * 1000
end
table.sort(times)
io.write(string.format("%s median %.2f ms per %dz x %dt pass (min %.2f max %.2f)\n",
    path or "none", times[math.ceil(#times / 2)], ZOMBIES, TICKS, times[1], times[#times]))
io.write(string.format("   getModData calls: %d\n", mdCount))
