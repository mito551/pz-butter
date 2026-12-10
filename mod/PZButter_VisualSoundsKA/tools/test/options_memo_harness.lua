-- harness for the SDIGetOption memo (run: lua tools/test/options_memo_harness.lua)
local function loadInto(env, path)
    local f = assert(io.open(path, "r"))
    local text = f:read("*a")
    f:close()
    for k, v in pairs(_G) do
        if env[k] == nil then env[k] = v end
    end
    env._G = env
    assert(load(text, "@" .. path, "t", env))()
end

local ms = 500000
local reads = 0
local values = { SDIEnabled = true, ICONSCALE = 2 }

local function makeEnv()
    local env = {}
    env.getTimestampMs = function() return ms end
    env.SDIGetOption = function(id)
        reads = reads + 1
        return values[id]
    end
    return env
end

local env = makeEnv()
loadInto(env, "42/media/lua/shared/PZB_VisualSoundsKA_Options.lua")

local fails = 0
local function check(name, ok)
    if not ok then fails = fails + 1 print("FAIL: " .. name) else print("ok: " .. name) end
end

check("wrap installed", env.SDIGetOption("SDIEnabled") == true and reads == 1)
check("within TTL cached", env.SDIGetOption("SDIEnabled") == true and reads == 1)
ms = ms + 500
check("still within TTL", env.SDIGetOption("SDIEnabled") == true and reads == 1)
ms = ms + 1001
check("after TTL re-read", env.SDIGetOption("SDIEnabled") == true and reads == 2)
check("per-ID independent", env.SDIGetOption("ICONSCALE") == 2 and reads == 3)
ms = ms + 1001
env.SDIGetOption("ICONSCALE")
check("second id cached after own expiry", reads == 4)

loadInto(env, "42/media/lua/shared/PZB_VisualSoundsKA_Options.lua") -- second load, same env
local before = reads
ms = ms + 1001
env.SDIGetOption("SDIEnabled")
check("no double wrap: one re-read per TTL", reads == before + 1)

local env3 = {}
env3.getTimestampMs = function() return ms end
loadInto(env3, "42/media/lua/shared/PZB_VisualSoundsKA_Options.lua")
check("absent target: no install", env3._G.PZBVisualSoundsKAOptions == nil and env3.SDIGetOption == nil)

if fails == 0 then print("ALL OK") else os.exit(1) end
