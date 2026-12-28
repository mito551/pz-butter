if not (PZButter and PZButter.smooth and PZButter.smooth.horsemod) then return end
-- PZ Butter patch for The Horse Mod (modopt-24 3.16). The target's functions still do the work.
local function say(text) print("[PZButter_HorseMod] " .. text) end
local _getCell, _getNumActivePlayers, _getSpecificPlayer, _min = getCell, getNumActivePlayers, getSpecificPlayer, math.min

-- retrieveNewHorses looks at one eighth of the cell's animals per tick. Here a whole pass (eight calls) is made when
-- the number of animals changed, and otherwise about once every 60 ticks.
local ok, Manager = pcall(require, "HorseMod/HorseManager")
local M = ok and type(Manager) == "table" and Manager or HorseManager
if M and type(M.retrieveNewHorses) == "function" then
    if not M.pzbDone then
        M.pzbDone = true
        -- getAnimals walks every moving object of the cell and makes a new list, so the number is asked for every 8th tick only:
        -- the mod itself needs eight ticks for one pass, so no horse is found later than before.
        local EVERY, SLICES = 60, 8
        local retrieve = M.retrieveNewHorses
        local seen, wait, look = -1, 0, 0
        M.retrieveNewHorses = function()
            look = look - 1
            if look > 0 then return end
            look = SLICES
            local size = _getCell():getAnimals():size()
            wait = wait - SLICES
            if size == seen and wait > 0 then return end
            seen, wait = size, EVERY
            local lim = size < SLICES and size or SLICES
            for _ = 1, lim do retrieve() end
        end
        say("horse search on change on")
    end
else
    say("horse search off (retrieveNewHorses not found)")
end

-- Shared mount probe (one check per tick for both rider attack gate and sound/stamina pacing).
local sharedMounted = false
local sharedMountTracked = false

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
    local getMount = Mounts.getMount
    local onZombie = Events.OnZombieUpdate
    local on = false
    sharedMountTracked = true
    local function look()
        local mounted = false
        local n = _getNumActivePlayers()
        if n == 1 then
            local p = _getSpecificPlayer(0)
            mounted = p ~= nil and getMount(p) ~= nil
        else
            for i = 0, n - 1 do
                local player = _getSpecificPlayer(i)
                if player and getMount(player) then mounted = true break end
            end
        end
        sharedMounted = mounted
        if mounted == on then return end
        on = mounted
        if on then onZombie.Add(fn) else onZombie.Remove(fn) end
    end
    look()
    Events.OnTick.Add(look)
    say("rider attack gate on")
end)

-- The sound and stamina systems visit every loaded horse each tick and only add up time (the mod itself waits 100 ms before
-- it changes a footstep). While no local player rides they run once STEP seconds have passed, with the summed time.
Events.OnGameStart.Add(function()
    local gotM, Mounts = pcall(require, "HorseMod/Mounts")
    local gotS, Stamina = pcall(require, "HorseMod/StaminaSystem")
    if not (M and type(M.systems) == "table" and gotM and type(Mounts) == "table" and type(Mounts.getMount) == "function") then
        say("horse pace off (target not found)") return
    end
    if M.pzbPace then return end
    M.pzbPace = true
    local STEP = 0.0499   -- three ticks at 60 a second
    local _isClient = isClient
    local getMount = Mounts.getMount
    local function riding()
        if _isClient() then return true end
        if sharedMountTracked then return sharedMounted end
        local n = _getNumActivePlayers()
        if n == 1 then
            local p = _getSpecificPlayer(0)
            return p ~= nil and getMount(p) ~= nil
        end
        for i = 0, n - 1 do
            local player = _getSpecificPlayer(i)
            if player and getMount(player) then return true end
        end
        return false
    end
    local paced = 0
    for i = 1, #M.systems do
        local system = M.systems[i]
        if type(system) == "table" and type(system.update) == "function" and (system.horseSounds or (gotS and system == Stamina)) then
            local update, waited = system.update, 0
            system.update = function(self, horses, delta)
                waited = waited + delta
                if waited < STEP and not riding() then return end
                local d = waited
                waited = 0
                return update(self, horses, d)
            end
            paced = paced + 1
        end
    end
    say("horse pace on (" .. paced .. " systems)")
end)
