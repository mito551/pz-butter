-- Quick Admin Menu: its handler runs for every zombie update, to do nothing unless one of two cheats is imitated in Lua ("Invisible",
-- "zombies don't attack"). It is on the event only while one of them is on, looked at once a tick; the handler is the mod's own.
if not PZButter then return end
local done = false
Events.OnGameStart.Add(function()
    if done or not PZButter.setting("modEventFilters") then return end
    done = true
    local C, Client = PZButter.Census, QuickAdminMenu and QuickAdminMenu.Client
    if not (C and Client and type(Client.soft) == "table" and type(Client.softZombieUpdate) == "function") then return end
    C.finish()
    local fn, why = C.routeByFile("OnZombieUpdate", "media/lua/client/QuickAdminMenu_Client.lua")
    if not fn then return print("[PZButter] Quick Admin Menu left alone (" .. tostring(why) .. ")") end
    local on = false
    local onZombie = Events.OnZombieUpdate
    local function look()
        local soft = Client.soft
        if soft.Invisible or soft.ZombiesDontAttack then
            if not on then on = true onZombie.Add(fn) end
        elseif on then
            on = false onZombie.Remove(fn)
        end
    end
    look()
    Events.OnTick.Add(look)
    print("[PZButter] Quick Admin Menu: no work per zombie while its two zombie cheats are off")
end)
