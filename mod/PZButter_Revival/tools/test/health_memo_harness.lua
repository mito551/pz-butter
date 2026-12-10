-- harness for the JaxeRevival Health memo override (run: lua tools/test/health_memo_harness.lua)
local env = {}
local ms = 1000000
local sideCalls, listCalls = 0, 0
local overall = {}

local function makeBody(v)
    return { getHealth = function() return v end,
        setOverallBodyHealth = function(_, x) overall[#overall + 1] = x end,
        AddGeneralHealth = function() end, ReduceGeneralHealth = function() end,
        getBodyParts = function() return {} end }
end

local p1 = { isLocalPlayer = function() return true end, isDead = function() return false end, getBodyDamage = function() return makeBody(10) end }
local p2 = { isLocalPlayer = function() return false end, isDead = function() return false end, getBodyDamageRemote = function() return makeBody(20) end }

env.require = function() end
env.JaxeRevival = {
    Side = { isMultiplayer = function() sideCalls = sideCalls + 1 return false end },
    Incapacitation = { isActive = function() return false end },
}
local playersList = { p1, p2 }
function playersList:size() return #playersList end
function playersList:get(i) return playersList[i + 1] end
env.IsoPlayer = { getPlayers = function() listCalls = listCalls + 1 return playersList end }
env.getOnlinePlayers = function()
    error("getOnlinePlayers must not run while isMultiplayer is false")
end
env.getTimestampMs = function() return ms end
env.SandboxVars = { JaxeRevival = { IncapacitatedHealth = 25 } }
env.isServer = false
env.isClient = false
env.getPlayer = function() return {} end
env.Events = setmetatable({}, { __index = function(t, k)
    local e = { Add = function() end, Remove = function() end }
    rawset(t, k, e)
    return e
end })

local f = assert(io.open("42/media/lua/shared/JaxeRevival/Health.lua", "r"))
local text = f:read("*a")
f:close()
for k, v in pairs(_G) do
    if env[k] == nil then env[k] = v end
end
env._G = env
assert(load(text, "@42/media/lua/shared/JaxeRevival/Health.lua", "t", env))()

local H = env.JaxeRevival.Health
local fails = 0
local function check(name, ok)
    if not ok then fails = fails + 1 print("FAIL: " .. name) else print("ok: " .. name) end
end

check("Health table present", type(H.applyEffective) == "function")

overall = {}
H.applyEffective(true)
check("apply(true) effective math ((10-25)/75)*100", #overall == 2 and overall[1] == -20 and overall[2] == -6.666666666666667 or #overall == 2 and math.abs(overall[1] + 20) < 1e-9 and math.abs(overall[2] + 6.666666666666667) < 1e-9)
check("list fetched once (SP path)", listCalls == 1)
check("side memo: one call", sideCalls == 1)

overall = {}
H.applyEffective(false)
check("apply(false) restores actual", #overall == 2 and overall[1] == 10 and overall[2] == 20)
check("list still memoized within TTL", listCalls == 1)
check("side memo still one", sideCalls == 1)

ms = ms + 1001
overall = {}
H.applyEffective(true)
check("after TTL list re-fetched", listCalls == 2)

-- side memo is forever: many more calls, still 1
for _ = 1, 5 do H.applyEffective(false) end
check("side memo holds", sideCalls == 1)

-- value=true re-captures a changed actual: swap p1 body value
p1.getBodyDamage = function() return makeBody(40) end
ms = ms + 1001
overall = {}
H.applyEffective(true)
check("re-captured actual ((40-25)/75)*100 = 20", math.abs(overall[1] - 20) < 1e-9)

-- option read is live: change IncapacitatedHealth
env.SandboxVars.JaxeRevival.IncapacitatedHealth = 50
ms = ms + 1001
overall = {}
H.applyEffective(true)
check("live option read ((40-50)/50)*100 = -20", math.abs(overall[1] + 20) < 1e-9)

-- Incapacitation true -> setOverallBodyHealth(1)
local oldActive = env.JaxeRevival.Incapacitation.isActive
env.JaxeRevival.Incapacitation.isActive = function() return true end
ms = ms + 1001
overall = {}
H.applyEffective(true)
check("incapacitated -> health 1", overall[1] == 1)
env.JaxeRevival.Incapacitation.isActive = oldActive

if fails == 0 then print("ALL OK") else os.exit(1) end
