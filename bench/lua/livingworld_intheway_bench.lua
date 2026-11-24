-- LW-1 microbenchmark: inTheWay cost per call over a 500-zombie world (3 near the corridor).
-- Usage: luajit bench/lua/livingworld_intheway_bench.lua <path to Driving/Lanes.lua>
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local ORIG = WORKSHOP .. "/3837614147/mods/LivingWorld/42/media/lua/server/LivingWorld/Driving/Lanes.lua"
local WARMUP, RUNS, CALLS = 5, 24, 4000

local ZLIST = {}

local function makeZombie(x, y)
    local z = {}
    z.x, z.y, z.dead, z.onFloor, z.health = x, y, false, false, 1.0
    local t = {
        isDead = function() return z.dead end,
        getX = function() return z.x end, getY = function() return z.y end,
        getVehicle = function() return nil end,
        isOnFloor = function() return z.onFloor end,
        knockDown = function() z.onFloor = true end,
        getHealth = function() return z.health end,
        setHealth = function(_, h) z.health = h end,
        Kill = function() z.dead = true end,
    }
    for k, fn in pairs(t) do z[k] = fn end
    return z
end

local function blank() return {} end
package.preload["LivingWorld/Log"] = function() return { info = function() end } end
package.preload["LivingWorld/Body"] = function() return { isBody = function() return false end } end
package.preload["LivingWorld/ModSupport/OtherPersons"] = function() return { is = function() return false end } end
for _, m in ipairs({ "ModSupport/ViewpointSeats", "Perception", "Persons", "Roads", "Skills", "Baliza", "StreetMap" }) do
    package.preload["LivingWorld/" .. m] = blank
end
package.preload["LivingWorld/Clock"] = function() return { ms = function() return 1000 end } end
package.preload["LivingWorld/ZombieGrid"] = function()
    return { collect = function(x, y, radius, out)
        local n = 0
        local r = radius + 2
        for i = 1, #ZLIST do
            local z = ZLIST[i]
            if math.abs(z.x - x) < r and math.abs(z.y - y) < r then
                n = n + 1
                out[n] = z
            end
        end
        return n
    end }
end
Vector3f = { new = function() return {} end }
getCell = function()
    local t = {}
    for i = 1, #ZLIST do t[i] = ZLIST[i] end
    return { getZombieList = function() return { size = function() return #t end, get = function(_, i) return t[i + 1] end } end }
end
getNumActivePlayers = function() return 0 end
getSpecificPlayer = function() return nil end
getTimestampMs = function() return 1000 end

local path = arg[1]
local f = assert(io.open(path == "none" and ORIG or path, "r"))
local src = f:read("*a")
f:close()
src = src:gsub("\r\n", "\n")
local a = assert(src:find("local function inTheWay(v, x, y, heading, dir, kmh)", 1, true))
local b = assert(src:find("    return false\nend", a, true))
src = src:sub(1, b + #"    return false\nend" - 1) .. "\nLW_TEST_inTheWay = inTheWay" .. src:sub(b + #"    return false\nend")
assert(loadstring(src, path))()

local vehicle = {
    getId = function() return 7 end,
    getScript = function()
        return { getExtents = function() return { x = function() return 2.0 end, z = function() return 4.0 end } end }
    end,
}

math.randomseed(20261119)
for i = 1, 500 do
    if i <= 3 then
        ZLIST[i] = makeZombie(100 + i * 2, 100 + (i - 2) * 0.4)
    else
        ZLIST[i] = makeZombie(math.random(1000, 9000), math.random(1000, 9000))
    end
end

local function pass()
    for i = 1, CALLS do
        LW_TEST_inTheWay(vehicle, 105, 100, 0.7, 1, 40)
    end
end

for _ = 1, WARMUP do
    for i = 1, 3 do ZLIST[i].onFloor = false; ZLIST[i].dead = false end
    pass()
end
local times = {}
for r = 1, RUNS do
    for i = 1, 3 do ZLIST[i].onFloor = false; ZLIST[i].dead = false end
    collectgarbage("collect")
    local t0 = os.clock()
    pass()
    times[#times + 1] = (os.clock() - t0) * 1000
end
table.sort(times)
io.write(string.format("%s median %.3f ms per %d calls (min %.3f max %.3f)\n",
    path, times[math.ceil(#times / 2)], CALLS, times[1], times[#times]))
