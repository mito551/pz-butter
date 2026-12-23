-- Quick Admin Menu: its zombie handler is on the event exactly while one of its two zombie cheats is on.
dofile("test/lua/stubs.lua")
local start, tick, list = nil, nil, {}
local function stock() end
QuickAdminMenu = { Client = { soft = {}, softZombieUpdate = function() end } }
Events = { OnGameStart = { Add = function(fn) start = fn end }, OnTick = { Add = function(fn) tick = fn end },
    OnZombieUpdate = { Add = function(fn) list[#list + 1] = fn end, Remove = function(fn) assert(fn == stock) list = {} end } }
local found = stock
PZButter = { setting = function() return true end, Census = { finish = function() end, routeByFile = function(event, file)
    assert(event == "OnZombieUpdate" and file == "media/lua/client/QuickAdminMenu_Client.lua") return found end } }
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/QuickAdminMenu/PZB_QuickAdminMenu.lua"
local soft = QuickAdminMenu.Client.soft
dofile(F) start() assert(#list == 0, "both off: nothing per zombie")
soft.GodMod = true tick() assert(#list == 0, "another cheat does not need it")
soft.Invisible = true tick() tick() assert(#list == 1 and list[1] == stock, "on, once")
soft.ZombiesDontAttack = true tick() assert(#list == 1)
soft.Invisible = nil tick() assert(#list == 1, "the other one is still on")
QuickAdminMenu.Client.soft = {} tick() assert(#list == 0, "off, also when the mod swaps its table")
QuickAdminMenu.Client.soft = { ZombiesDontAttack = true } list = {} dofile(F) start() assert(#list == 1, "on from the start in a save that had it on")
tick, found = nil, nil dofile(F) start() assert(tick == nil, "handler not found: left alone")
