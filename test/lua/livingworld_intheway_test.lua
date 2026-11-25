dofile("test/lua/stubs.lua")
-- LW-1: inTheWay asks the mod's ZombieGrid instead of walking the whole zombie list. The Workshop
-- original and the fix mod's override run over the same 500-zombie stub world (3 near the course)
-- for 50 seeded random car poses; the boolean results and the knock-down/run-over call sequences
-- must be identical, and collect() must be called exactly once per inTheWay call.
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
for _, w in ipairs({ WORKSHOP, os.getenv("HOME") .. "/.steam/steam/steamapps/workshop/content/108600" }) do
    local f = io.open(w .. "/3837614147/mods/LivingWorld/42/media/lua/server/LivingWorld/ZombieGrid.lua", "r")
    if f then f:close(); WORKSHOP = w; break end
end
local ORIG = WORKSHOP .. "/3837614147/mods/LivingWorld/42/media/lua/server/LivingWorld/Driving/Lanes.lua"
do local f = io.open(ORIG, "r"); if not f then io.stderr:write("livingworld_intheway_test skipped: upstream Living World (3837614147) is not installed\n"); os.exit(0) end; f:close() end
local MINE = "mod/PZButter_LivingWorld/42/media/lua/server/LivingWorld/Driving/Lanes.lua"

local ZLIST = {}
local KNOCKS, COLLECTS = {}, 0

local function jlist(items)
    return { size = function() return #items end, get = function(_, i) return items[i + 1] end }
end

local function makeZombie(x, y)
    local z = {}
    z.x, z.y, z.dead, z.onFloor, z.health = x, y, false, false, 1.0
    local t = {
        isDead = function() return z.dead end,
        getX = function() return z.x end, getY = function() return z.y end,
        getVehicle = function() return nil end,
        isOnFloor = function() return z.onFloor end,
        knockDown = function() z.onFloor = true; KNOCKS[#KNOCKS + 1] = "knock" end,
        getHealth = function() return z.health end,
        setHealth = function(_, h) z.health = h end,
        Kill = function() z.dead = true; KNOCKS[#KNOCKS + 1] = "kill" end,
    }
    for k, fn in pairs(t) do z[k] = fn end
    return z
end

-- the world is rebuilt per run: knock-downs and kills must not leak across the two files' runs
local function buildWorld()
    ZLIST = {}
    for i = 1, 3 do
        ZLIST[#ZLIST + 1] = makeZombie(100 + i * 2, 100 + (i - 2) * 0.4)
    end
    math.randomseed(20261119)
    for i = 4, 500 do
        ZLIST[#ZLIST + 1] = makeZombie(math.random(1000, 9000), math.random(1000, 9000))
    end
end

local function preloadModules()
    local function blank() return {} end
    package.preload["LivingWorld/Log"] = function() return { info = function() end } end
    package.preload["LivingWorld/Body"] = function() return { isBody = function() return false end } end
    package.preload["LivingWorld/ModSupport/OtherPersons"] = function() return { is = function() return false end } end
    package.preload["LivingWorld/ModSupport/ViewpointSeats"] = blank
    package.preload["LivingWorld/Perception"] = blank
    package.preload["LivingWorld/Persons"] = blank
    package.preload["LivingWorld/Roads"] = blank
    package.preload["LivingWorld/Skills"] = blank
    package.preload["LivingWorld/Baliza"] = blank
    package.preload["LivingWorld/StreetMap"] = blank
    package.preload["LivingWorld/Clock"] = function() return { ms = function() return 1000 end } end
end

Vector3f = { new = function() return { set = function() end, x = function() return 0 end, y = function() return 0 end, z = function() return 0 end } end }

local function stubEnv()
    getCell = function()
        return { getZombieList = function() return jlist(ZLIST) end }
    end
    getNumActivePlayers = function() return 0 end
    getSpecificPlayer = function() return nil end
    getTimestampMs = function() return 1000 end
end

local vehicle = {
    getId = function() return 7 end,
    getScript = function()
        return { getExtents = function() return { x = function() return 2.0 end, z = function() return 4.0 end } end }
    end,
}

local function loadFile(path)
    preloadModules()
    -- the grid stub: candidates from the same list, cell+SLACK-shaped square around the ask
    package.preload["LivingWorld/ZombieGrid"] = function()
        return {
            collect = function(x, y, radius, out)
                COLLECTS = COLLECTS + 1
                local n = 0
                local r = radius + 2   -- SLACK
                for i = 1, #ZLIST do
                    local z = ZLIST[i]
                    if math.abs(z.x - x) < r and math.abs(z.y - y) < r then
                        n = n + 1
                        out[n] = z
                    end
                end
                return n
            end,
        }
    end
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    src = src:gsub("\r\n", "\n")
    local anchor = "local function inTheWay(v, x, y, heading, dir, kmh)"
    assert(src:find(anchor, 1, true), "inTheWay anchor missing in " .. path)
    -- export the file-local for the test, right after its definition closes (the "return false\nend")
    local a = assert(src:find("local function inTheWay(v, x, y, heading, dir, kmh)", 1, true), "anchor")
    local b = assert(src:find("    return false\nend", a, true), "close")
    src = src:sub(1, b + #"    return false\nend" - 1) .. "\nLW_TEST_inTheWay = inTheWay" .. src:sub(b + #"    return false\nend")
    assert(loadstring(src, path))()
    assert(LW_TEST_inTheWay, "inTheWay exported from " .. path)
end

local function poses()
    math.randomseed(4242)
    local t = {}
    for i = 1, 50 do
        t[i] = {
            x = 101 + math.random() * 8, y = 99.5 + math.random() * 2.5,
            heading = math.random() * math.pi, dir = math.random() > 0.5 and 1 or -1,
            kmh = math.random(0, 80),
        }
    end
    return t
end

local function run(path)
    buildWorld()
    stubEnv()
    KNOCKS, COLLECTS = {}, 0
    loadFile(path)
    local P = poses()
    local out = {}
    for i = 1, #P do
        local p = P[i]
        out[i] = tostring(LW_TEST_inTheWay(vehicle, p.x, p.y, p.heading, p.dir, p.kmh))
            .. "|" .. table.concat(KNOCKS, ",")
        KNOCKS = {}
    end
    return out, COLLECTS
end

local origOut = run(ORIG)
local mineOut, collects = run(MINE)
local knocks = 0
for _, o in ipairs(origOut) do knocks = knocks + (select(2, o:gsub("knock", ""))) end
assert(knocks >= 2, "the run exercised knock-downs, got " .. knocks)
for i = 1, #origOut do
    assert(origOut[i] == mineOut[i], "pose " .. i .. " differs: " .. origOut[i] .. " vs " .. mineOut[i])
end
assert(collects == 50, "collect called once per inTheWay call, got " .. collects)

Stubs.realPrint("ok")
