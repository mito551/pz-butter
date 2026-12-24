--[[
    CD_Perf build of Companion Dogs. Same behaviour, much less work per tick.
    Regenerate with tools/build_cd.py after every update of Companion Dogs.
]]
do
    local m = getModInfoByID and getModInfoByID("CompanionDogs")
    local v = m and m:getModVersion()
    if v and v ~= "0.9.2" then
        print("[CD_Perf] WARNING: Companion Dogs is " .. tostring(v) .. ", this override was built from 0.9.2; regenerate CD_Perf with tools/build_cd.py")
    end
end

CompanionDogs = CompanionDogs or {}
local CD = CompanionDogs
local function cfgOn(key)
    local c = rawget(_G, "CD_PerfPatchConfig")
    return not (type(c) == "table" and c[key] == false)
end
local CADENCE_HALVE = cfgOn("cadenceHalve")
local halfN = 0 -- D-047: every-2nd-tick gate (CD_PerfPatchConfig.cadenceHalve = false switches it off)

local wasAsleep = {}
local sleptNear = {}
local pendingFetch = {}

local function onPlayerUpdate(player)
    if not player or player:isNpc() then return end
    if CADENCE_HALVE then
        halfN = halfN + 1
        if halfN % 2 == 0 then return end
    end
    local idx = player:getPlayerNum()
    local asleep = player:isAsleep()
    local prev = wasAsleep[idx]
    local bonding = CD.bondingEnabled()

    if asleep and not prev then
        if bonding then
            sleptNear[idx] = CD.findNearbyCompanion(player, CD.sleepNearRadius())
        end
    elseif prev and not asleep then
        if bonding and sleptNear[idx] then
            CD.relieveMood(player, CD.sleepMoodRelief())
            if CD.restedBuffEnabled() then
                CD.startRestedBuff(player)
            end
            HaloTextHelper.addGoodText(player, getText("IGUI_PD_SleptWithDog", CD.breedNoun(sleptNear[idx])))
        end
        sleptNear[idx] = nil
        pendingFetch[idx] = getTimestampMs() + CD.SLEEP_FETCH_DELAY_MS
    end

    if pendingFetch[idx] then
        if asleep then
            pendingFetch[idx] = nil
        elseif getTimestampMs() >= pendingFetch[idx] then
            pendingFetch[idx] = nil
            if CD.tricksEnabled() then
                local dog = CD.findNearbyCompanion(player, CD.sleepNearRadius())
                if dog and CD.trickUnlocked(dog, "fetch") and CD.hasBag(dog) and CD.fetchedScent(dog) then
                    CD.request("trickfetch", dog, { slept = true }, player)
                end
            end
        end
    end

    wasAsleep[idx] = asleep
end

if isClient() or not isServer() then
    CD.evAdd(Events.OnPlayerUpdate, onPlayerUpdate, "cli.bonding")
end
