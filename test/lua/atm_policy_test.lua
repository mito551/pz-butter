-- Butter Smooth for Atmospherics, P2: the weather server's minute handler (policy broadcast) every 10th minute.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local FILE = root .. "/mod/PZButter/42/media/lua/server/PZButter/Mods/ViewpointAtmospherics/PZB_ATM_Policy.lua"

local calls, routed, finished, P

local function fresh(opts)
    opts = opts or {}
    dofile(root .. "/test/lua/stubs.lua")
    Events.OnServerStarted = { callbacks = {}, Add = function(fn) table.insert(Events.OnServerStarted.callbacks, fn) end }
    isClient = function() return opts.client == true end
    calls, routed, finished = 0, nil, 0
    local original = function() calls = calls + 1 end
    PZButter.smooth = { viewpointatmospherics = true }
    PZButter.Census = {
        finish = function() finished = finished + 1 end,
        routeByFile = function(event, suffix)
            routed = event .. " " .. suffix
            if opts.noroute then return nil end
            return original
        end,
    }
    P = { module = "ImmersiveWeathers", current = { gameplay = opts.gameplay == true } }
    package.loaded["ImmersiveWeatherPolicy"] = P
    SandboxVars = { ImmersiveWeathers = { MudSlips = true, Gameplay = opts.gameplay == true } }
    dofile(FILE)
    for _, f in ipairs(Events.OnGameStart.callbacks) do f() end
end

local function minutes(n)
    local fired = {}
    for i = 1, n do
        local before = calls
        for _, f in ipairs(Events.EveryOneMinute.callbacks) do f() end
        if calls > before then fired[#fired + 1] = i end
    end
    return fired
end

-- policyEvery10
fresh()
assert(routed == "EveryOneMinute server/ImmersiveWeatherServer.lua", tostring(routed))
assert(finished >= 1, "census finished before routing")
assert(#Events.EveryOneMinute.callbacks == 1, "one wrapper")
local fired = minutes(25)
assert(#fired == 3 and fired[1] == 1 and fired[2] == 11 and fired[3] == 21, table.concat(fired, ","))
for _, f in ipairs(Events.OnServerStarted.callbacks) do f() end
assert(#Events.EveryOneMinute.callbacks == 1, "installs once")

-- policyGameplayEveryMinute
fresh({ gameplay = true })
assert(#minutes(5) == 5, "gameplay: every minute")

-- policySandboxChange
fresh()
minutes(3)
local before = calls
SandboxVars.ImmersiveWeathers.MudSlips = false
assert(minutes(1)[1] == 1 and calls == before + 1, "sandbox change: at once")
assert(#minutes(9) == 0, "then quiet again")
SandboxVars.ImmersiveWeathers.Extra = 1
assert(#minutes(1) == 1, "added field counts as a change")
SandboxVars.ImmersiveWeathers = nil
assert(#minutes(1) == 1, "table gone counts as a change")
assert(#minutes(1) == 0, "nil stays nil")

-- policyNoRouteKeepsStock
fresh({ noroute = true })
assert(#Events.EveryOneMinute.callbacks == 0, "nothing added")
local offs = 0
for _, line in ipairs(Stubs.prints) do if line:find("P2 off", 1, true) then offs = offs + 1 end end
assert(offs == 1, "one P2 off line, got " .. offs)

-- a client installs nothing
fresh({ client = true })
assert(routed == nil and #Events.EveryOneMinute.callbacks == 0, "client: untouched")

io.write("atm_policy_test ok\n")
