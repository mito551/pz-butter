dofile("test/lua/stubs.lua")
-- TZ refinement (R-307/R-321 read, 2026-12-15): OnCharacterCollide costs ~80 us per call in game, the same with
-- and without the TZ-2 patch (stock 61.9 ms/s / 760 calls/s, patched 47.2 / 566). Where do those us go?
-- This counts the Java crossings (every method call on a zombie stub, instanceof, ZombRand, getTimestampMs) one
-- OnCharacterCollide event makes, per scenario, for the Workshop original and our override. No timing.
-- Run: luajit test/lua/trippingzombies_collide_count.lua   (prints a table; asserts only that both files agree on trips)
local WORKSHOP = os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local ORIG = WORKSHOP .. "/3746603021/mods/TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua"
local MINE = "mod/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua"

local zrState
function ZombRand(a, b)
    CROSS.ZombRand = (CROSS.ZombRand or 0) + 1
    if b == nil then b = a - 1; a = 0 end
    zrState = (zrState * 1103515245 + 12345) % 2147483648
    return a + (zrState % (b - a + 1))
end

local function freshGlobals(collision)
    local names = { "OnTick", "OnGameStart", "EveryHours", "EveryOneMinute", "OnZombieUpdate",
        "OnCharacterCollide", "OnHitZombie", "OnZombieDead", "OnClientCommand" }
    Events = {}
    for _, n in ipairs(names) do
        local cbs = {}
        Events[n] = { Add = function(fn) cbs[#cbs + 1] = fn end, cbs = cbs }
    end
    SandboxVars = { TrippingZombies = {
        randomTripChanceShamblers = 0, collisionTripChanceShamblers = collision,
        pileUpTripChance = 0, corpseTripChance = 0, stairTripChance = 0, ragdollTripChance = 0, tripEffect = 1,
    } }
    zrState = 20261215
    TICKNO = 0
    TRIPS = 0
    getTimestampMs = function() CROSS.getTimestampMs = (CROSS.getTimestampMs or 0) + 1; return TICKNO * 33 end
    getGameTime = function() return { getWorldAgeHours = function() return TICKNO / 108000.0 end } end
    instanceof = function(o, class) CROSS.instanceof = (CROSS.instanceof or 0) + 1; return class == "IsoZombie" end
    getWorldSoundManager = function() return nil end
    local pl = { isDead = function() return false end, getX = function() return 0 end, getY = function() return 0 end }
    getNumLocalPlayers = function() return 1 end
    getLocalPlayer = function() return pl end
    getOnlinePlayers = nil
end

local function loadFile(path)
    local f = assert(io.open(path, "r")); local src = f:read("*a"); f:close()
    local anchor = "local function trip(zombie, speedType, overObstacle, glancing)"
    assert(src:find(anchor, 1, true), "trip anchor missing in " .. path)
    src = src:gsub("(local function trip%(zombie, speedType, overObstacle, glancing%))(\r?\n)",
        "%1%2    TRIPS = TRIPS + 1\n", 1)
    assert(loadstring(src, path))()
end

-- a zombie whose every method counts as one crossing
local function makeZombie(id, x, y)
    local md = {}
    local z = { zid = id }
    local fns = {
        getModData = function() return md end,
        getVariableBoolean = function() return false end, isDead = function() return false end,
        isCrawling = function() return false end, shouldGetUpFromCrawl = function() return false end,
        isKnockedDown = function() return false end, isProne = function() return false end,
        isFakeDead = function() return false end, isOnFloor = function() return false end,
        isAttacking = function() return false end, isMoving = function() return true end,
        getTarget = function() return nil end, getBumpType = function() return "" end,
        getSpeedType = function() return 3 end,
        getMovementLastFrame = function() return { getX = function() return 0.2 end, getY = function() return 0 end } end,
        getCurrentSquare = function() return nil end,
        getX = function() return x end, getY = function() return y end,
        setBumpType = function() end, setUsePhysicHitReaction = function() end, setHitFromBehind = function() end,
        setFallOnFront = function() end, knockDown = function() end,
    }
    for name, fn in pairs(fns) do
        z[name] = function(...)
            CROSS[name] = (CROSS[name] or 0) + 1
            return fn(...)
        end
    end
    return z
end

local function fire(event, ...) for _, fn in ipairs(Events[event].cbs) do fn(...) end end

-- scenario: a crowd of N zombies, every tick a fraction of pairs collide; players at the origin
local SCENARIOS = {
    { name = "crowd-near", n = 40, dist = 5,  pairs = 20, ticks = 600 },
    { name = "crowd-far",  n = 40, dist = 80, pairs = 20, ticks = 600 },
}

local function run(path, sc)
    CROSS = {}
    ZUPD, ZEV = {}, 0
    freshGlobals(4)
    loadFile(path)
    fire("OnGameStart")
    local zs = {}
    for i = 1, sc.n do zs[i] = makeZombie(i, sc.dist + (i % 7) * 0.3, (i % 5) * 0.3) end
    local events = 0
    for t = 1, sc.ticks do
        TICKNO = t
        fire("OnTick")
        local zb = {}
        for k, v in pairs(CROSS) do zb[k] = v end
        for i = 1, sc.n do fire("OnZombieUpdate", zs[i]) end
        for k, v in pairs(CROSS) do ZUPD[k] = (ZUPD[k] or 0) + v - (zb[k] or 0) end
        ZEV = (ZEV or 0) + sc.n
        local before = {}
        for k, v in pairs(CROSS) do before[k] = v end
        for p = 1, sc.pairs do
            local a, b = zs[(p * 7) % sc.n + 1], zs[(p * 11 + 3) % sc.n + 1]
            if a ~= b then fire("OnCharacterCollide", a, b); events = events + 1 end
        end
        COLLIDE = COLLIDE or {}
        for k, v in pairs(CROSS) do COLLIDE[k] = (COLLIDE[k] or 0) + v - (before[k] or 0) end
    end
    local zper, ztot = {}, 0
    for k, v in pairs(ZUPD) do zper[k] = v / ZEV; ztot = ztot + v end
    local zperEvent = ztot / ZEV
    ZUPD, ZEV = {}, 0
    local per, total = {}, 0
    for k, v in pairs(COLLIDE) do per[k] = v / events; total = total + v end
    COLLIDE = nil
    return { zper = zper, zperEvent = zperEvent, per = per, perEvent = total / events, events = events, trips = TRIPS }
end

for _, sc in ipairs(SCENARIOS) do
    local o, m = run(ORIG, sc), run(MINE, sc)
    Stubs.realPrint(string.format("%-11s crossings/collide: orig %.2f  mine %.2f   trips orig %d mine %d (events %d)",
        sc.name, o.perEvent, m.perEvent, o.trips, m.trips, o.events))
    Stubs.realPrint(string.format("    OnZombieUpdate crossings/update: orig %.2f  mine %.2f (every update, no stride in this harness)", o.zperEvent, m.zperEvent))
    for _, k in ipairs({ "getModData", "getX", "getY", "isDead", "getTimestampMs", "getVariableBoolean", "instanceof", "ZombRand" }) do
        if (m.zper[k] or 0) > 0.001 or (o.zper[k] or 0) > 0.001 then
            Stubs.realPrint(string.format("    update %-18s mine %.2f  orig %.2f", k, m.zper[k] or 0, o.zper[k] or 0))
        end
    end
    local names = {}
    for k in pairs(m.per) do names[#names + 1] = k end
    table.sort(names, function(a, b) return m.per[a] > m.per[b] end)
    for i = 1, math.min(8, #names) do
        Stubs.realPrint(string.format("    %-22s mine %.2f  orig %.2f", names[i], m.per[names[i]], o.per[names[i]] or 0))
    end
end
