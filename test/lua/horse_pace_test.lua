-- modHorseMod: the sound and stamina systems run every 50 ms with the summed time while no local player rides.
dofile("test/lua/stubs.lua")
local starts, ticks, mount, client = {}, {}, nil, false
isClient, isServer = function() return client end, function() return false end
getNumActivePlayers = function() return 1 end
getSpecificPlayer = function() return {} end
local function system(extra) local s = extra or {} s.n, s.sum = 0, 0 s.update = function(self, horses, d) self.n, self.sum = self.n + 1, self.sum + d self.horses = horses end return s end
local sounds, stamina, other = system({ horseSounds = {} }), system(), system()
local Manager = { systems = { sounds, other, stamina }, horses = {} }
local mods = { ["HorseMod/HorseManager"] = Manager, ["HorseMod/Mounts"] = { getMount = function() return mount end }, ["HorseMod/StaminaSystem"] = stamina }
require = function(n) return mods[n] end
Events = { OnGameStart = { Add = function(fn) starts[#starts + 1] = fn end }, OnTick = { Add = function(fn) ticks[#ticks + 1] = fn end } }
PZButter = { smooth = { horsemod = true } }
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/HorseMod/PZB_Horse.lua")
for _, fn in ipairs(starts) do fn() end
local function run(n, d) for _ = 1, n do for _, fn in ipairs(ticks) do fn() end for _, s in ipairs(Manager.systems) do s:update(Manager.horses, d) end end end
local function near(a, b) return math.abs(a - b) < 1e-9 end
run(300, 1 / 60)
assert(other.n == 300, "other systems every tick")
assert(sounds.n == 100 and stamina.n == 100, "every third tick at 60 a second: " .. sounds.n .. " " .. stamina.n)
assert(near(sounds.sum, 5) and near(stamina.sum, 5) and sounds.horses == Manager.horses, "no time lost")
run(10, 0.06); assert(sounds.n == 110 and stamina.n == 110, "long ticks: every tick")
mount = {}; run(20, 0.01); assert(sounds.n == 130 and stamina.n == 130, "riding: every tick")
mount = nil; client = true; run(5, 0.01); assert(sounds.n == 135, "multiplayer: every tick")
