-- HELD (plan P5 / finding F10): not under media/, so the game does not load it. Move it to 42/media/lua/client/ only after the in-game check
-- passes (same action list as a fresh harvest in 20 sampled aims; locking a door while aiming refreshes within the TTL).
--
-- ViewpointInteract.harvest builds the whole vanilla context menu for the object the player rests the aim on (every mod's OnFillWorldObjectContextMenu runs).
-- Looking away and back rebuilds it. This remembers the result per player and object for a short time, as long as nothing that changes
-- a menu has happened: the player stayed on the same square, no container, equip or object event came, and the time is under TTL_MS.
-- harvest also stores ViewpointInteract.actions (the run() index) and .target as side effects; a hit sets them back.

local TTL_MS = 1500

local epoch = 0
local memo = {}

local function bump() epoch = epoch + 1 end

local function wrap()
    local VI = ViewpointInteract
    if not VI or not VI.harvest or VI.pzbMemoWrapped then return end
    local harvest = VI.harvest
    VI.harvest = function(player, object)
        local ok, key = pcall(function() return player:getPlayerNum() end)
        if not ok or object == nil then return harvest(player, object) end
        local sq = player:getSquare()
        local at = sq and (sq:getX() .. "," .. sq:getY() .. "," .. sq:getZ()) or "?"
        local now = getTimestampMs()
        local e = memo[key]
        if e and e.object == object and e.epoch == epoch and e.at == at and now - e.when <= TTL_MS then
            VI.actions = e.actions
            VI.target = e.target
            return e.result
        end
        local result = harvest(player, object)
        if type(result) == "table" and result.labels and not result.why then
            memo[key] = { object = object, epoch = epoch, at = at, when = now, result = result,
                          actions = VI.actions, target = VI.target }
        else
            memo[key] = nil
        end
        return result
    end
    VI.pzbMemoWrapped = true
end

-- anything that changes a menu: containers, what is in the hands, objects added or removed, a clothing change
for _, name in ipairs({ "OnContainerUpdate", "OnEquipPrimary", "OnEquipSecondary", "OnObjectAdded", "OnObjectAboutToBeRemoved",
                        "OnClothingUpdated", "OnPlayerDeath" }) do
    local ev = Events and Events[name]
    if ev and ev.Add then ev.Add(bump) end
end

-- ViewpointInteract may be defined after this file loads: try at game start, then on ticks until it is there
local function retry()
    wrap()
    if ViewpointInteract and ViewpointInteract.pzbMemoWrapped and Events and Events.OnTick and Events.OnTick.Remove then
        Events.OnTick.Remove(retry)
    end
end
if Events and Events.OnGameStart then Events.OnGameStart.Add(wrap) end
if Events and Events.OnTick then Events.OnTick.Add(retry) else wrap() end

PZB_VP_InteractMemo = { bump = bump, wrap = wrap, TTL_MS = TTL_MS }
