-- Revival Health.applyEffective memo. Run: lua test/lua/revival_health_memo_test.lua
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local SRC = root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/Revival/PZB_Revival_Health.lua"
local ms, sideCalls, listCalls, overall = 1000000, 0, 0, {}
local function makeBody(v)
    return { getHealth = function() return v end, setOverallBodyHealth = function(_, x) overall[#overall + 1] = x end }
end
local p1 = { isLocalPlayer = function() return true end, isDead = function() return false end, getBodyDamage = function() return makeBody(10) end }
local p2 = { isLocalPlayer = function() return false end, isDead = function() return false end, getBodyDamageRemote = function() return makeBody(20) end }
local list = { p1, p2 }
function list:size() return #list end
function list:get(i) return list[i + 1] end
local startCbs = {}
local env = {
    PZButter = { smooth = { revival = true } },
    JaxeRevival = { Side = { isMultiplayer = function() sideCalls = sideCalls + 1 return false end },
        Incapacitation = { isActive = function() return false end },
        Health = { applyEffective = function() error("upstream body must be replaced") end } },
    IsoPlayer = { getPlayers = function() listCalls = listCalls + 1 return list end },
    getOnlinePlayers = function() error("not in SP") end,
    getTimestampMs = function() return ms end, isServer = function() return false end,
    SandboxVars = { JaxeRevival = { IncapacitatedHealth = 25 } },
    Events = { OnGameStart = { Add = function(f) startCbs[#startCbs + 1] = f end } },
}
for k, v in pairs(_G) do if env[k] == nil then env[k] = v end end
env._G = env
local f = assert(io.open(SRC)); local text = f:read("a"); f:close()
assert(load(text, "@" .. SRC, "t", env))()
assert(#startCbs == 1); startCbs[1](); startCbs[1]()   -- second run: idempotent
local H = env.JaxeRevival.Health
local fails = 0
local function check(n, ok) if not ok then fails = fails + 1 print("FAIL: " .. n) else print("ok: " .. n) end end
local function near(a, b) return math.abs(a - b) < 1e-9 end

H.applyEffective(true)
check("first value ((10-25)/75)*100", near(overall[1], -20))
check("list once, side once", listCalls == 1 and sideCalls == 1)
overall = {}; H.applyEffective(false)
check("restore actual", overall[1] == 10 and overall[2] == 20)
check("memo within TTL", listCalls == 1 and sideCalls == 1)
ms = ms + 1001; overall = {}; H.applyEffective(true)
check("TTL refetch, side forever", listCalls == 2 and sideCalls == 1)
p1.getBodyDamage = function() return makeBody(40) end
ms = ms + 1001; overall = {}; H.applyEffective(true)
check("re-capture ((40-25)/75)*100=20", near(overall[1], 20))
env.SandboxVars.JaxeRevival.IncapacitatedHealth = 50
overall = {}; H.applyEffective(true)
check("live option read", near(overall[1], -20))
env.JaxeRevival.Incapacitation.isActive = function() return true end
overall = {}; H.applyEffective(true)
check("incapacitated -> 1", overall[1] == 1)
if fails > 0 then os.exit(1) end
print("ALL OK")
