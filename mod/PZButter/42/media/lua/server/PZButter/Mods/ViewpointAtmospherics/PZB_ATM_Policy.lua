-- Butter Smooth for Atmospherics, P2. Atmospherics' server minute handler (server/ImmersiveWeatherServer.lua) re-reads the
-- sandbox options and broadcasts the weather policy to every client each game minute; with gameplay extras off (the default)
-- that is all it does. Its handler is taken over through PZ Butter's census and run every 10th minute, at once when the
-- sandbox options change, and every minute while gameplay extras are on. Clients still ask for the policy when they join.
if not (PZButter and PZButter.smooth and PZButter.smooth.viewpointatmospherics) then return end

local EVERY = 10
local EMPTY = {}
local installed = false

local function say(msg) print("[PZ Butter ATM] " .. msg) end

local function copy(t)
    local c = {}
    for k, v in pairs(t or EMPTY) do c[k] = v end
    return c
end

-- field by field, both ways; a missing table counts as empty
local function same(last, t)
    t = t or EMPTY
    for k, v in pairs(last) do if t[k] ~= v then return false end end
    for k, v in pairs(t) do if last[k] ~= v then return false end end
    return true
end

local function install()
    if installed then return end
    installed = true
    if isClient() then return end
    local Census = PZButter.Census
    if not (Census and Census.finish and Census.routeByFile) then return say("P2 off: handler census not available") end
    local ok, P = pcall(require, "ImmersiveWeatherPolicy")
    if not ok or type(P) ~= "table" then return say("P2 off: ImmersiveWeatherPolicy not found") end
    Census.finish()
    local original = Census.routeByFile("EveryOneMinute", "server/ImmersiveWeatherServer.lua")
    if not original then return say("P2 off: weather server minute handler not found") end
    local since, last = 0, nil
    Events.EveryOneMinute.Add(function()
        since = since + 1
        local sandbox = SandboxVars and SandboxVars.ImmersiveWeathers
        local cur = P.current
        if (cur and cur.gameplay) or last == nil or since >= EVERY or not same(last, sandbox) then
            since = 0
            last = copy(sandbox)
            original()
        end
    end)
end

if Events.OnServerStarted then Events.OnServerStarted.Add(install) end
Events.OnGameStart.Add(function() if not isClient() then install() end end)
