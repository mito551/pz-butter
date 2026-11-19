-- CPD-7: the server tick does nothing while every queue it walks is empty.
dofile("test/lua/stubs.lua")
local WORKSHOP = os.getenv("PZ_WORKSHOP") or "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local ORIG = WORKSHOP .. "/3780683663/mods/CyesPushDoors/42/media/lua/server/CyesPushDoors_Server.lua"
local NEW = "mod/PZButter_CyesPushDoors/42/media/lua/server/CyesPushDoors_Server.lua"

-- one sandboxed copy of the server file; luajit is 5.1, so setfenv is the sandbox
local function loadServer(path)
    local env = setmetatable({}, { __index = _G })
    env.clock, env.nowMs, env.dmg = 100000, 0, 0
    function env.isClient() return false end
    function env.require() end
    function env.getTimestampMs() env.nowMs = env.nowMs + 1 return env.clock end
    local log = {}
    env.CyesPushDoors = {
        Config = {},
        _pendingZombieDamage = {},
        _pendingZombieNetworkVerify = {},
        mpDebug = function(tag, msg) log[#log + 1] = tag .. " " .. tostring(msg) end,
        updatePendingZombieDamage = function() env.dmg = env.dmg + 1 end,
        isEligiblePlayerTarget = function() return true end,
    }
    local ticks = {}
    local commands = {}
    env.Events = {
        OnTick = { Add = function(f) ticks[#ticks + 1] = f end },
        OnClientCommand = { Add = function(f) commands[#commands + 1] = f end },
    }
    local chunk = assert(loadfile(path))
    setfenv(chunk, env)
    chunk()
    local player = { getOnlineID = function() return 1 end, getUsername = function() return "tester" end }
    env.tick = function(n) local d0, m0 = env.dmg, env.nowMs
        for _ = 1, n do for _, f in ipairs(ticks) do f() end end
        return env.dmg - d0, env.nowMs - m0 end
    env.command = function(cmd, args) for _, f in ipairs(commands) do f("CyesPushDoors", cmd, player, args or {}) end end
    env.log = log
    return env
end

local orig, new = loadServer(ORIG), loadServer(NEW)

-- all queues empty: the original runs the tick (clock + empty walks), the build skips it
local od0, om0 = orig.tick(10)
assert(od0 == 10 and om0 == 10, "origTicksIdle")
local nd0, nm0 = new.tick(10)
assert(nd0 == 0 and nm0 == 0, "idleSkipsTick")

-- one entry in a queue: both walk the original path with the same costs
orig.command("clientReady")
new.command("clientReady")
local od, om = orig.tick(5)
local nd, nm = new.tick(5)
assert(od == 5 and nd == 5, "entryRunsOriginalPath")
assert(om == nm and om > 0, "entryCostsMatchOriginal")

-- an entry added between ticks is processed on the next tick, cooldowns included
orig.command("requestPlayerStrengthSnapshot")
new.command("requestPlayerStrengthSnapshot")
orig.command("requestPlayerStrengthSnapshot")              -- inside the request cooldown: skipped
new.command("requestPlayerStrengthSnapshot")local function tagCount(env, tag) local n = 0
    for _, l in ipairs(env.log) do if l:find(tag, 1, false) then n = n + 1 end end return n end
assert(tagCount(orig, "PLAYER_STRENGTH_SNAPSHOT_REQUEST") == 1, "origSawOneRequest")
assert(tagCount(new, "PLAYER_STRENGTH_SNAPSHOT_REQUEST") == 1, "newSawOneRequest")
assert(orig.tick(3) == new.tick(3), "sameTickCount")

-- nothing in the mpDebug stream differs between the two files over the whole script
assert(#orig.log == #new.log, "sameLogLength")
for i = 1, #orig.log do assert(orig.log[i] == new.log[i], "logLine" .. i) end
Stubs.realPrint("ok")
