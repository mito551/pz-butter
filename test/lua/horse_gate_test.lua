-- modHorseMod: PlayerDamage's zombie handler is registered only while a local player rides.
dofile("test/lua/stubs.lua")
local start, tick, mount, list = nil, nil, nil, {}
local handler = function() end
isClient, isServer = function() return false end, function() return false end
getNumActivePlayers = function() return 1 end
getSpecificPlayer = function() return {} end
local realRequire = require
require = function(n) return n == "HorseMod/Mounts" and { getMount = function() return mount end } or nil end
Events = { OnGameStart = { Add = function(fn) local before = start start = function() if before then before() end fn() end end }, OnTick = { Add = function(fn) tick = fn end },
    OnZombieUpdate = { Add = function(fn) list[#list + 1] = fn end, Remove = function(fn) for i = #list, 1, -1 do if list[i] == fn then table.remove(list, i) end end end } }
PZButter = { smooth = { horsemod = true }, Census = { finish = function() end, routeByFile = function() return handler end } }
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/HorseMod/PZB_Horse.lua")
start(); assert(#list == 0, "on foot: no zombie update enters Lua")
mount = {}; tick(); tick(); assert(#list == 1 and list[1] == handler, "riding: the mod's handler, once")
mount = nil; tick(); tick(); assert(#list == 0, "dismounted")
