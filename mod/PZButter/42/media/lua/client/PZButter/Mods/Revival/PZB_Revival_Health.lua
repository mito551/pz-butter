if not (PZButter and PZButter.smooth and PZButter.smooth.revival) then return end
-- PZ Butter patch for REVIVAL: Health.applyEffective memo (modprofile alloc walk, 2026-12-09; ported into core 2026-12-11).
-- applyEffective runs twice per render frame (OnPreUIDraw sets, OnPostUIDraw restores) and fetched
-- the side and the player list every time (40.7 KB/call). The side is constant for a session and
-- the roster only changes on join/leave, so both are memoized (list: 1 s TTL). The per-player body
-- reads/writes stay per frame. Body is the upstream pin cf37b313 (JaxeRevival/Health.lua) otherwise unchanged.
-- ponytail: upstream stabilize/revive/kill write their own private playerActual; they run outside the
-- Pre/PostUIDraw pair, and applyEffective(true) resets the table, so the split copy is never read stale.
Events.OnGameStart.Add(function()
    local H = JaxeRevival and JaxeRevival.Health
    if isServer() or not (H and type(H.applyEffective) == "function") or H.pzbMemo then return end
    H.pzbMemo = true

    local mpCache
    local function isMultiplayer()
        if mpCache == nil then mpCache = JaxeRevival.Side.isMultiplayer() end
        return mpCache
    end
    local listCache, listAt, listMp
    local function players()
        local now = getTimestampMs and getTimestampMs() or 0
        if not listCache or now - listAt >= 1000 or listMp ~= isMultiplayer() then
            listCache = isMultiplayer() and getOnlinePlayers() or IsoPlayer.getPlayers()
            listAt = now
            listMp = isMultiplayer()
        end
        return listCache
    end

    local playerActual = {}
    local function getEffective(actual)
        local low = SandboxVars.JaxeRevival.IncapacitatedHealth
        return ((actual - low) / (100 - low)) * 100
    end

    H.applyEffective = function(value)
        if value then playerActual = {} end
        local list = players()
        if not list then return end
        for i = 0, list:size() - 1 do
            local player = list:get(i)
            if player then
                local body = player:isLocalPlayer() and player:getBodyDamage() or player:getBodyDamageRemote()
                if value then
                    playerActual[i] = body:getHealth()
                    if JaxeRevival.Incapacitation.isActive(player) then
                        body:setOverallBodyHealth(1)
                    elseif not player:isDead() then
                        body:setOverallBodyHealth(getEffective(playerActual[i]))
                    end
                else
                    body:setOverallBodyHealth(playerActual[i])
                end
            end
        end
    end
end)
