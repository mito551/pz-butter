-- stub harness for the WorldPing.Settings.read memo (run: lua tools/test/settings_memo_harness.lua)
-- lua 5.2+: no setfenv; compile the file TEXT with env as globals
-- (loadfile returns a compiled function; passing it to load treats it as a reader,
-- which would run the file once with the interpreter globals — not what we want)
local function loadInto(path, env)
    env._G = env
    for k, v in pairs(_G) do if env[k] == nil then env[k] = v end end -- stdlib
    local fh = assert(io.open(path, "r"))
    local text = fh:read("*a")
    fh:close()
    local fn = assert(load(text, "@" .. path, "t", env))
    fn()
end

local env = {}
local ms = 1000000
env.getTimestampMs = function() return ms end

-- upstream shape: a fresh table per call, counters so we can see calls
local calls = 0
env.WorldPing = {
    nowMs = function() return env.getTimestampMs() end,
    Settings = {},
}
env.WorldPing.Settings.read = function()
    calls = calls + 1
    return { pingDuration = 3, pingCooldown = 1 }
end

local fails = 0
local function check(name, ok)
    if not ok then fails = fails + 1 print("FAIL: " .. name) else print("ok: " .. name) end
end

local path = "42/media/lua/shared/PZB_PingItemsFriends_Settings.lua"
loadInto(path, env)

local S = env.WorldPing.Settings
check("wrapper installed", S.read ~= nil and calls == 0)

local a = S.read()
check("first call reaches upstream", calls == 1)

local b = S.read()
check("within TTL no re-read", calls == 1 and b == a)

ms = ms + 500
S.read()
check("still within TTL", calls == 1)

ms = ms + 1001
local c = S.read()
check("after TTL re-read", calls == 2)
S.read()
check("cached again", calls == 2)

-- second load must not double-wrap
loadInto(path, env)
local d = S.read()
check("no double wrap", calls == 2 and d == c)

-- missing WorldPing (fresh env): file must do nothing
local env2 = {}
loadInto(path, env2)
check("absent target: no install", env2._G.PZBPingSettingsWrapped == nil)

if fails == 0 then print("ALL OK") else os.exit(1) end
