-- harness for the TVRadio lazy video textures (run: lua tools/test/videos_memo_harness.lua)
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

local env = {}
local creates = 0
local fired = {}
env.VideoTexture = { getOrCreate = function(p, w, h, loop)
    creates = creates + 1
    return { path = p, w = w, h = h, loop = loop }
end }
env.Events = setmetatable({}, { __index = function(t, k)
    local e
    if k == "OnGameStart" then
        e = { Add = function(f) fired[#fired + 1] = f end, Remove = function() end }
    else
        e = { Add = function() end, Remove = function() end }
    end
    rawset(t, k, e)
    return e
end })
env.RWMMergedTV = { getAllVideos = function() return {} end, videos = {} }

local fails = 0
local function check(name, ok)
    if not ok then fails = fails + 1 print("FAIL: " .. name) else print("ok: " .. name) end
end

loadInto(env, "42/media/lua/client/PZB_TVRadio_Videos.lua")
local TV = env.RWMMergedTV
check("wrap installed (getAllVideos no-op, videos replaced)", TV.getAllVideos() == nil and TV.videos ~= nil)

for _, f in ipairs(fired) do f() end -- OnGameStart: upstream initVideos calls getAllVideos()
check("boot creates nothing", creates == 0)

local a = TV.videos["TV_200.bik"]
check("first index creates one texture", creates == 1 and a and a.w == 160 and a.h == 120 and a.loop == false and a.path == "TV_200.bik")

local b = TV.videos["TV_200.bik"]
check("second index cached", creates == 1 and b == a)

check("unknown name nil, no create", TV.videos["NOT_A_VIDEO.bik"] == nil and creates == 1)

local c = TV.videos["VHS_Noise.bik"]
check("second video creates once", creates == 2 and c and c.path:find("VHS_Noise%.bik$") ~= nil)

-- second load in the SAME env (game scenario: one _G) must not double-wrap
loadInto(env, "42/media/lua/client/PZB_TVRadio_Videos.lua")
check("no double wrap", TV.getAllVideos() == nil and creates == 2)

-- absent target: fresh env, file must do nothing
local env2 = {}
env2._G = env2
local f2 = assert(io.open("42/media/lua/client/PZB_TVRadio_Videos.lua", "r"))
local text2 = f2:read("*a")
f2:close()
assert(load(text2, "@absent", "t", env2))()
check("absent target: no install", env2._G.PZBTVRadioVideos == nil)

 -- 42.22: the bare name finds nothing, the "../" path works; 42.23: the "../" path throws
local function fresh(getOrCreate)
    local e = {}
    for k, v in pairs(_G) do e[k] = v end
    e._G = e
    e.VideoTexture = { getOrCreate = getOrCreate }
    e.Events = env.Events
    e.RWMMergedTV = { getAllVideos = function() return {} end, videos = {} }
    local fh = assert(io.open("42/media/lua/client/PZB_TVRadio_Videos.lua", "r"))
    local text = fh:read("*a")
    fh:close()
    assert(load(text, "@fresh", "t", e))()
    return e.RWMMergedTV
end
local relCalls = 0
local old = fresh(function(p) if p:find("^%.%./") then relCalls = relCalls + 1 return {path = p} end return nil end)
check("42.22: falls back to the ../ path", old.videos["TV_201.bik"] ~= nil and old.videos["TV_201.bik"].path:find("^%.%./") ~= nil)
local _ = old.videos["TV_204.bik"]
check("42.22: bare name not tried again after the ../ path worked", relCalls == 2)
local new = fresh(function(p) if p:find("^%.%./") then error("Invalid prefix found for: " .. p) end return {path = p} end)
check("42.23: bare name", new.videos["TV_205.bik"] ~= nil and new.videos["TV_205.bik"].path == "TV_205.bik")

if fails == 0 then print("ALL OK") else os.exit(1) end
