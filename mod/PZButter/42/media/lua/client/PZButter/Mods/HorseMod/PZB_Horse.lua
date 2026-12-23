if not (PZButter and PZButter.smooth and PZButter.smooth.horsemod) then return end
-- PZ Butter patch for The Horse Mod (modopt-24 3.16). The target's functions still do the work.
local function say(text) print("[PZButter_HorseMod] " .. text) end

-- retrieveNewHorses looks at one eighth of the cell's animals per tick. Here a whole pass (eight calls) is made when
-- the number of animals changed, and otherwise once every 60 ticks.
local ok, Manager = pcall(require, "HorseMod/HorseManager")
local M = ok and type(Manager) == "table" and Manager or HorseManager
if M and type(M.retrieveNewHorses) == "function" then
    if not M.pzbDone then
        M.pzbDone = true
        local EVERY, SLICES = 60, 8
        local retrieve = M.retrieveNewHorses
        local seen, wait = -1, 0
        M.retrieveNewHorses = function()
            local size = getCell():getAnimals():size()
            wait = wait - 1
            if size == seen and wait > 0 then return end
            seen, wait = size, EVERY
            for _ = 1, math.min(SLICES, size) do retrieve() end
        end
        say("horse search on change on")
    end
else
    say("horse search off (retrieveNewHorses not found)")
end

-- PlayerDamage looks at every zombie update for a zombie attacking a rider. In single player, with PZ Butter's
-- handler census, it is on that event only while a local player is mounted: otherwise no zombie update enters Lua.
if not (PZButter and Events.OnGameStart) then return end
Events.OnGameStart.Add(function()
    local function off(why) say("rider attack gate off (" .. why .. ")") end
    local C = PZButter.Census
    if not C then off("needs PZ Butter handlerCensus") return end
    if isClient() or isServer() then off("multiplayer") return end
    local got, Mounts = pcall(require, "HorseMod/Mounts")
    if not (got and type(Mounts) == "table" and type(Mounts.getMount) == "function") then off("Mounts not found") return end
    C.finish()
    local fn, why = C.routeByFile("OnZombieUpdate", "media/lua/client/HorseMod/player/PlayerDamage.lua")
    if not fn then off("handler not found: " .. tostring(why)) return end
    local on = false
    local function look()
        local mounted = false
        for i = 0, getNumActivePlayers() - 1 do
            local player = getSpecificPlayer(i)
            if player and Mounts.getMount(player) then mounted = true end
        end
        if mounted == on then return end
        on = mounted
        if on then Events.OnZombieUpdate.Add(fn) else Events.OnZombieUpdate.Remove(fn) end
    end
    look()
    Events.OnTick.Add(look)
    say("rider attack gate on")
end)
