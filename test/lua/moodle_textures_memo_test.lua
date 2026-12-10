-- MoodleQuarters plate/icon memo (C-... alloc walk). Run: lua test/lua/moodle_textures_memo_test.lua
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local SRC = root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/MoodleQuarters/PZB_MoodleQuarters_Textures.lua"
local realRequire = require; require = function() end
PZButter = { smooth = { moodlequarters = true } }
local function loadInto(env, path)
    local f = io.open(path, "r")
    local text = f:read("a")
    f:close()
    for k, v in pairs(_G) do if env[k] == nil then env[k] = v end end
    env._G = env
    assert(load(text, "@" .. path, "t", env))()
end

local env = {}
local calls = { plate = 0, icon = 0 }
local TEX, TEX2 = { t = "texA" }, { t = "texB" }
env.MoodleQuarters = {}
env.MoodleQuarters.plate = function(size, kind, level)
    calls.plate = calls.plate + 1
    if kind == "nilkind" then return nil end
    return { tex = "plate:" .. size .. ":" .. kind .. ":" .. level }
end
env.MoodleQuarters.icon = function(size, name)
    calls.icon = calls.icon + 1
    if name == "nilicon" then return nil end
    return { tex = "icon:" .. size .. ":" .. name }
end

loadInto(env, SRC)
local MQ = env.MoodleQuarters
local fails = 0
local function check(name, ok)
    if not ok then fails = fails + 1 print("FAIL: " .. name) else print("ok: " .. name) end
end

check("wrappers installed", calls.plate == 0 and calls.icon == 0)

local a = MQ.plate(2, "bad", 3)
check("plate first call reaches orig", calls.plate == 1 and a.tex == "plate:2:bad:3")
local b = MQ.plate(2, "bad", 3)
check("plate hit no re-call", calls.plate == 1 and b == a)
local c = MQ.plate(2, "good", 3)
check("plate other kind re-calls", calls.plate == 2 and c ~= a)
local d = MQ.plate(3, "bad", 3)
check("plate other size re-calls", calls.plate == 3 and d.tex == "plate:3:bad:3")

local e = MQ.icon(1, "angry")
check("icon first call reaches orig", calls.icon == 1 and e.tex == "icon:1:angry")
local f = MQ.icon(1, "angry")
check("icon hit no re-call", calls.icon == 1 and f == e)

local g = MQ.plate(2, "nilkind", 1)
check("plate nil cached", calls.plate == 4 and g == nil)
local h = MQ.plate(2, "nilkind", 1)
check("plate nil miss not re-called", calls.plate == 4 and h == nil)
local i = MQ.icon(1, "nilicon")
local j = MQ.icon(1, "nilicon")
check("icon nil cached", calls.icon == 2 and i == nil and j == nil)

-- second load: absent target would return early; present target double-wrap guard
loadInto(env, SRC)
local k = MQ.plate(2, "bad", 3)
check("no double wrap", calls.plate == 4 and k == a)

-- absent target: fresh env without MoodleQuarters
local env2 = {}
env2._G = env2
loadInto(env2, SRC)
check("absent target: no install", env2._G.PZBMoodleQuartersTextures == nil)

if fails == 0 then print("ALL OK") else os.exit(1) end
