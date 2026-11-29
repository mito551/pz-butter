dofile("test/lua/stubs.lua")
-- LW-2: the zombie grid refreshes on its 250 ms schedule only, not when the list size changes.
-- A size change with no time passing leaves the grid as is; 250 ms or a set-back clock refills.
-- A dead zombie a stale grid still returns is filtered by the caller (stub of Perception's loop).
local MINE = "mod/PZButter_LivingWorld/42/media/lua/server/LivingWorld/ZombieGrid.lua"
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
for _, w in ipairs({ WORKSHOP, os.getenv("HOME") .. "/.steam/steam/steamapps/workshop/content/108600" }) do
    local f = io.open(w .. "/3837614147/mods/LivingWorld/42/media/lua/server/LivingWorld/ZombieGrid.lua", "r")
    if f then f:close(); WORKSHOP = w; break end
end
local ORIG = WORKSHOP .. "/3837614147/mods/LivingWorld/42/media/lua/server/LivingWorld/ZombieGrid.lua"
do local f = io.open(ORIG, "r"); if not f then io.stderr:write("livingworld_grid_test skipped: upstream Living World (3837614147) is not installed\n"); os.exit(0) end; f:close() end

local NOW = 1000
local ZLIST = {}

package.preload["LivingWorld/Body"] = function() return { isBody = function() return false end } end
package.preload["LivingWorld/ModSupport/OtherPersons"] = function() return { is = function() return false end } end
package.preload["LivingWorld/Clock"] = function() return { ms = function() return NOW end } end
getCell = function()
    local t = {}
    for i = 1, #ZLIST do t[i] = ZLIST[i] end
    return { getZombieList = function() return { size = function() return #t end, get = function(_, i) return t[i + 1] end } end }
end

local function makeZombie(x, y)
    local z = { x = x, y = y, dead = false }
    z.isDead = function() return z.dead end
    z.getX = function() return z.x end
    z.getY = function() return z.y end
    return z
end

local function load(path)
    package.loaded["LivingWorld/ZombieGrid"] = nil
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    return assert(loadstring(src:gsub("\r\n", "\n"), path))()
end

for i = 1, 10 do ZLIST[i] = makeZombie(i * 10, i * 10) end
local Grid = load(MINE)
local out = {}
local n = Grid.collect(50, 50, 60, out)
local _, fill1 = Grid.state()
assert(n == 10, "first collect returns the world, got " .. n)

-- size change, no time passing: no refill, the grid answers from the fill it has
ZLIST[11] = makeZombie(55, 55)
out = {}
n = Grid.collect(50, 50, 60, out)
local _, fill2 = Grid.state()
assert(fill2 == fill1, "size change alone does not refill")
assert(n == 10, "the stale grid still answers ten (the new zombie waits for the next refresh), got " .. n)

-- 250 ms later: refill, the new zombie appears
NOW = NOW + 250
out = {}
n = Grid.collect(50, 50, 60, out)
local _, fill3 = Grid.state()
assert(fill3 > fill2, "250 ms refills")
assert(n == 11, "the new zombie is in after the refresh, got " .. n)

-- a dead zombie in a fresh-enough grid is returned (stale) and the caller filters it
ZLIST[3].dead = true
out = {}
n = Grid.collect(50, 50, 60, out)
local alive = 0
for i = 1, n do
    if not out[i]:isDead() then alive = alive + 1 end   -- the callers' own live check
end
assert(n == 11 and alive == 10, "a stale dead zombie is the caller's to filter, got " .. alive .. " alive of " .. n)

-- clock set back: refill (debug and time tools)
NOW = 200
out = {}
Grid.collect(50, 50, 60, out)
local _, fill5 = Grid.state()
assert(fill5 > fill3, "a set-back clock refills")

-- the original file still refills on a size change (the behaviour LW-2 removes)
package.loaded["LivingWorld/ZombieGrid"] = nil
local orig = load(ORIG)
NOW = 1000
for i = 12, 20 do ZLIST[i] = makeZombie(i * 5, i * 5) end   -- size changes again
local _, of1 = orig.state()
orig.collect(50, 50, 60, {})
local _, of2 = orig.state()
assert(of2 > of1, "the original refills on a size change")

Stubs.realPrint("ok")
