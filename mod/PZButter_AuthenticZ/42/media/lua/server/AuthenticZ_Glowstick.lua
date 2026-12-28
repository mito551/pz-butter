-- FILE: AuthenticZ_Glowstick.lua

local lightByPlayer = {}
local activeCountByPlayer = {}
local updateCountByPlayer = {}
local intervalByPlayer = {}
local _isServer = isServer()
local _getCell = getCell
local _floor = math.floor

local ACTIVE_UPDATE_INTERVAL = 3
local INACTIVE_UPDATE_INTERVAL = 10
-- The target's values for carried sticks. Its ground-stick file (and azperf/AZPerf.java)
-- uses radius 8 and a brighter orange; the two differ in the target too.
local LIGHT_RADIUS = 7

local workingGlowSticksData = {
    ["AuthenticGlowstick_Blue_On"]   = { 0.0,  0.0,  1.0 },
    ["AuthenticGlowstick_Red_On"]    = { 1.0,  0.0,  0.0 },
    ["AuthenticGlowstick_Green_On"]  = { 0.0,  1.0,  0.0 },
    ["AuthenticGlowstick_Purple_On"] = { 1.0,  0.0,  1.0 },
    ["AuthenticGlowstick_Yellow_On"] = { 1.0,  1.0,  0.0 },
    ["AuthenticGlowstick_Orange_On"] = { 1.0,  0.30, 0.0 },
    ["AuthenticGlowstick_Pink_On"]   = { 1.0,  0.0,  0.25 },
    ["AuthenticGlowstick_White_On"]  = { 1.0,  1.0,  1.0 },
}

-- Light state
local function getPlayerLights(player)
    local lights = lightByPlayer[player]

    if not lights then
        lights = {}
        lightByPlayer[player] = lights
    end

    return lights
end


local function hasActiveLights(player)
    local lights = lightByPlayer[player]

    if not lights then
        return false
    end

    for _, _ in pairs(lights) do
        return true
    end

    return false
end


local function removeLight(player, positionKey)
    local lights = lightByPlayer[player]

    if not lights then
        return
    end

    local state = lights[positionKey]

    if not state then
        return
    end

    if state.light then
        state.light:setActive(false)
        _getCell():removeLamppost(state.light)
    end

    lights[positionKey] = nil
    local c = (activeCountByPlayer[player] or 1) - 1
    if c <= 0 then
        activeCountByPlayer[player] = 0
        intervalByPlayer[player] = INACTIVE_UPDATE_INTERVAL
    else
        activeCountByPlayer[player] = c
    end
end


-- Create/update light only when something actually changed
local function updateLight(player, item, positionKey)
    -- Lights are client-side rendering; a dedicated server has nothing to light.
    if _isServer then
        return
    end

    local itemType = item:getType()
    local color = workingGlowSticksData[itemType]

    if not color then
        return
    end

    local x = _floor(player:getX())
    local y = _floor(player:getY())
    local z = _floor(player:getZ())

    local lights = getPlayerLights(player)
    local state = lights[positionKey]


    -- Same item, type and tile = existing light is still correct.
    if state
    and state.item == item
    and state.itemType == itemType
    and state.x == x
    and state.y == y
    and state.z == z then
        return
    end


    -- Something changed, remove the previous light for this slot.
    if state then
        removeLight(player, positionKey)
    end


    local light = IsoLightSource.new(
        x,
        y,
        z,
        color[1],
        color[2],
        color[3],
        LIGHT_RADIUS
    )

    light:setActive(true)
    _getCell():addLamppost(light)


    lights[positionKey] = {
        light = light,
        item = item,
        itemType = itemType,
        x = x,
        y = y,
        z = z
    }
    activeCountByPlayer[player] = (activeCountByPlayer[player] or 0) + 1
    intervalByPlayer[player] = ACTIVE_UPDATE_INTERVAL
end

-- Replace depleted glowstick
local function replaceDepletedGlowstick(player, item)
    local wasPrimary =
        item == player:getPrimaryHandItem()

    local wasSecondary =
        item == player:getSecondaryHandItem()


    -- Remove it from an attachment slot if necessary.
    if item:getAttachedSlot() ~= -1 then
        player:removeAttachedItem(item)

        item:setAttachedSlot(-1)
        item:setAttachedSlotType(nil)
        item:setAttachedToModel(nil)
    end


    local newItem =
        player:getInventory():AddItem(
            "AuthenticGlowstick_Blank"
        )


    if wasPrimary then
        player:setPrimaryHandItem(newItem)
    end

    if wasSecondary then
        player:setSecondaryHandItem(newItem)
    end


    player:getInventory():Remove(item)
end

-- Process one carried glowstick
local function processGlowstick(
    player,
    item,
    positionKey,
    seenKeys,
    seenItems
)
    if not item then
        return
    end


    -- Prevent the same item being processed twice.
    if seenItems[item] then
        return
    end


    if not workingGlowSticksData[item:getType()] then
        return
    end


    seenItems[item] = true
    seenKeys[positionKey] = true


    -- Depleted glowstick.
    if item.getCurrentUsesFloat
    and item:getCurrentUsesFloat() <= 0 then

        removeLight(
            player,
            positionKey
        )

        replaceDepletedGlowstick(
            player,
            item
        )

        return
    end


    updateLight(
        player,
        item,
        positionKey
    )
end

-- Carried glowstick update
local seenKeys, seenItems = {}, {}
-- 1-player countdown fast path: avoids 2 per-tick Kahlua HashMap lookups in single-player / client sessions.
local lastP, lastLeft = nil, 0
local function glowstickUpdate(player)
    if player == lastP and player ~= nil then
        lastLeft = lastLeft - 1
        if lastLeft > 0 then return end
        lastLeft = intervalByPlayer[player] or INACTIVE_UPDATE_INTERVAL
    else
        if not player then return end
        if lastP == nil then
            lastP = player
            lastLeft = (intervalByPlayer[player] or INACTIVE_UPDATE_INTERVAL) - 1
            if lastLeft > 0 then return end
            lastLeft = intervalByPlayer[player] or INACTIVE_UPDATE_INTERVAL
        else
            local updateInterval = intervalByPlayer[player] or INACTIVE_UPDATE_INTERVAL
            local updateCount = (updateCountByPlayer[player] or 0) + 1
            if updateCount < updateInterval then
                updateCountByPlayer[player] = updateCount
                return
            end
            updateCountByPlayer[player] = 0
        end
    end

    local anySeen = false
    local pItem = player:getPrimaryHandItem()
    if pItem and workingGlowSticksData[pItem:getType()] then
        anySeen = true
        processGlowstick(player, pItem, "PRIMARY", seenKeys, seenItems)
    end

    local sItem = player:getSecondaryHandItem()
    if sItem and workingGlowSticksData[sItem:getType()] then
        anySeen = true
        processGlowstick(player, sItem, "SECONDARY", seenKeys, seenItems)
    end

    local attached = player:getAttachedItems()
    if attached then
        for i = 0, attached:size() - 1 do
            local item = attached:getItemByIndex(i)
            if item and workingGlowSticksData[item:getType()] then
                anySeen = true
                local location = attached:getLocation(item)
                local positionKey = "ATTACHED:" .. tostring(location or item:getAttachedSlot())
                processGlowstick(player, item, positionKey, seenKeys, seenItems)
            end
        end
    end

    local lights = lightByPlayer[player]
    if lights and (activeCountByPlayer[player] or 0) > 0 then
        local staleKeys
        for positionKey, _ in pairs(lights) do
            if not anySeen or not seenKeys[positionKey] then
                if not staleKeys then staleKeys = {} end
                staleKeys[#staleKeys + 1] = positionKey
            end
        end
        if staleKeys then
            for i = 1, #staleKeys do
                removeLight(player, staleKeys[i])
            end
        end
    end

    if anySeen then
        for k in pairs(seenKeys) do seenKeys[k] = nil end
        for k in pairs(seenItems) do seenItems[k] = nil end
    end
end

Events.OnPlayerUpdate.Add(glowstickUpdate)

-- Drop per-player state so dead/removed players aren't kept alive by these tables.
local function clearPlayerState(player)
    local lights = lightByPlayer[player]
    if lights then
        for positionKey, _ in pairs(lights) do
            removeLight(player, positionKey)
        end
    end

    if player == lastP then lastP, lastLeft = nil, 0 end
    lightByPlayer[player] = nil
    activeCountByPlayer[player] = nil
    updateCountByPlayer[player] = nil
    intervalByPlayer[player] = nil
end

Events.OnPlayerDeath.Add(clearPlayerState)

-- Ground glowstick drain
local GROUND_SCAN_RADIUS = 20

local function forEachGlowstickPlayer(callback)
    if isServer() then

        local players =
            getOnlinePlayers()

        if not players then
            return
        end


        for i = 0, players:size() - 1 do
            local player =
                players:get(i)

            if player then
                callback(player)
            end
        end

    else

        for i = 0, getNumActivePlayers() - 1 do
            local player =
                getSpecificPlayer(i)

            if player then
                callback(player)
            end
        end
    end
end

local function updateGroundGlowsticks()
    -- AZ_Perf: the Java module (client jar) does the same scan without Lua-side calls.
    if AZ_Perf_drainGroundGlowsticks and not isServer() then
        AZ_Perf_drainGroundGlowsticks()
        return
    end

    -- Shared by all players, as in the target: a stick near two players drains once a minute.
    local processed = {}

    forEachGlowstickPlayer(function(player)
        local px = math.floor(player:getX())
        local py = math.floor(player:getY())
        local pz = math.floor(player:getZ())
        local cell = getCell()
        if not cell then return end

        for x = px - GROUND_SCAN_RADIUS, px + GROUND_SCAN_RADIUS do
            for y = py - GROUND_SCAN_RADIUS, py + GROUND_SCAN_RADIUS do
                local square = cell:getGridSquare(x, y, pz)

                if square then
                    local objects = square:getWorldObjects()

                    for i = 0, objects:size() - 1 do
                        local worldObj = objects:get(i)

                        if worldObj and not processed[worldObj] then
                            processed[worldObj] = true

                            local item = worldObj:getItem()

                            if item
                            and workingGlowSticksData[item:getType()]
                            and instanceof(item, "DrainableComboItem") then
                                item:UseAndSync()
                            end
                        end
                    end
                end
            end
        end
    end)
end

Events.EveryOneMinute.Add(updateGroundGlowsticks)
