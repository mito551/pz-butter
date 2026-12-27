--[[
    PZButter CompanionDogs: AutoProtect with a queue-shape sentinel (C-207).
    Built from Companion Dogs 0.9.2 (CompanionDogs_AutoProtect.lua).
    The per-tick ISTimedActionQueue walk is skipped while the queue's first/last
    refs and count are unchanged; a shape change re-walks and refreshes the cache.
    Same-shape middle splices are NOT detected — in-game kill criterion (R-229):
    hit rate below ~80% (misses >= ~40%) means the cache pays for nothing and
    this goes off. Probe stats: CD_PerfPatchConfig.apProbe = true prints one line
    per minute; console can also call PZB_CD_AutoProtect_stats() any time.
    Stock fallback: any error inside the sentinel path falls through to the
    full walk (hooks never throw).
]]
do
    local m = getModInfoByID and getModInfoByID("CompanionDogs")
    local v = m and m:getModVersion()
    if v and v ~= "0.9.2" then
        print("[CD_Perf] WARNING: Companion Dogs is " .. tostring(v) .. ", this override was built from 0.9.2; regenerate with tools/build_cd.py")
    end
end

CompanionDogs = CompanionDogs or {}
local CD = CompanionDogs

local active = {}
local lastSendMin = {}

-- C-207 counters (two integer adds per tick; negligible).
local apHits, apMisses = 0, 0

local function cfgOn(key)
    local c = rawget(_G, "CD_PerfPatchConfig")
    return not (type(c) == "table" and c[key] == false)
end

local function probeOn()
    local c = rawget(_G, "CD_PerfPatchConfig")
    return type(c) == "table" and c.apProbe == true
end

local function apStats()
    return "apSentinel hits=" .. apHits .. " misses=" .. apMisses
end

_G.PZB_CD_AutoProtect_stats = apStats

-- [pn] = { q = queue, first = ref, last = ref, n = count, vuln = bool }
local apCache = {}
local CFG_AP_SENTINEL = cfgOn("apSentinel")

local function walkQueue(q)
    local list = q.queue
    for i = 1, #list do
        local a = list[i]
        local t = a and a.Type
        if t then
            if CD.AUTO_PROTECT_ACTIONS[t] then return true end
            if string.find(t, "Fish", 1, true) then return true end
        end
    end
    return false
end

local function checkSentinel(pn, q)
    local queue = q.queue
    local n = queue and #queue or 0
    local first = n > 0 and queue[1] or nil
    local last = n > 0 and queue[n] or nil
    local c = apCache[pn]
    if c and c.q == q and c.first == first and c.last == last and c.n == n then
        apHits = apHits + 1
        return c.vuln
    end
    apMisses = apMisses + 1
    local vuln = walkQueue(q)
    if c then
        c.q, c.first, c.last, c.n, c.vuln = q, first, last, n, vuln
    else
        apCache[pn] = { q = q, first = first, last = last, n = n, vuln = vuln }
    end
    return vuln
end

local function hasBlockingAction(pn, q)
    if not CFG_AP_SENTINEL then return walkQueue(q) end
    local ok, res = pcall(checkSentinel, pn, q)
    if ok then return res end
    return walkQueue(q) -- stock fallback: full walk, hooks never throw
end

local function isOwnerVulnerable(player, pn)
    if player:isAsleep() or player:isReading() or player:isSitOnGround() then return true end
    local q = ISTimedActionQueue.getTimedActionQueue(player)
    if not q or not q.queue then return false end
    return hasBlockingAction(pn, q)
end

local function onPlayerUpdate(player)
    if not player or player:isNpc() then return end
    if not CD.autoProtectEnabled() then return end
    local pn = player:getPlayerNum()

    if isOwnerVulnerable(player, pn) then
        local dog = CD.getCompanionAnimal(player)
        if dog and CD.getAutoProtect(dog) then
            local now = math.floor(CD.worldMinutes())
            if lastSendMin[pn] == nil or now ~= lastSendMin[pn] then
                CD.request("setprotectactive", dog, {}, player)
                lastSendMin[pn] = now
            end
            active[pn] = true
            return
        end
    end

    if active[pn] then
        local dog = CD.getCompanionAnimal(player)
        if dog then
            CD.request("setprotectactive", dog, { off = true }, player)
        end
        active[pn] = nil
        lastSendMin[pn] = nil
    end
end

if isClient() or not isServer() then
    CD.evAdd(Events.OnPlayerUpdate, onPlayerUpdate, "cli.autoprotect")
    if probeOn() then
        local tick = 0
        CD.evAdd(Events.OnTick, function()
            tick = tick + 1
            if tick % 3600 == 0 and (apHits + apMisses) > 0 then
                print("[PZButter_CD] " .. apStats())
            end
        end, "cli.autoprotectstats")
    end
end
