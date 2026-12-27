-- TODO: Variant rounds (V-013)
--[[
    CD_Perf: load-after performance patch for Companion Dogs.

    Companion Dogs routes its calls through a built-in profiler (CD.pz,
    CD.evAdd, CD.perfCount ...). Boot.lua defines zero-cost stand-ins for all
    of them and Perf.lua then replaces those with the measuring versions.
    This file restores the stand-ins, and pins the measurement off so a save
    that had it switched on cannot bring the overhead back.

    Load order: shared files of every mod load before any client or server
    file, so this runs after CompanionDogs' shared/Perf.lua and before the
    client and server files that register the handlers and call CD.evAdd.

      N1  PIN_PERF_OFF       CD.PERF_DEBUG / PERF_CSV stay false whatever the
                             save, the admin commands or the Kennel UI say
      N2  evAdd              plain Event.Add, no per-handler wrapper closure
      N3  pz/pzd/perf*       straight passthroughs / no-ops
      CD-6                  getCurrentUserSteamID read once per process

    To profile again: set PIN_PERF_OFF = false, or disable this mod.
]]

local cfg = rawget(_G, "CD_PerfPatchConfig") or {}
-- dev: the marker file Zomboid/Lua/PZButter_cdtiming.on sets cfg.timing (CD-7 handler timing) without editing the config, so a test run can switch it on
do
    local okT, tm = pcall(getFileReader, "PZButter_cdtiming.on", false)
    if okT and tm then pcall(function() tm:close() end) cfg.timing = true end
end
local PIN_PERF_OFF   = cfg.pinPerfOff ~= false

pcall(require, "CompanionDogs/Perf")
pcall(require, "CompanionDogs/PerfReport")
pcall(require, "CompanionDogs/config/Tuning")

CompanionDogs = CompanionDogs or {}
local CD = CompanionDogs

if CD._perfPatchLoaded then return end
CD._perfPatchLoaded = true

---------------------------------------------------------------------------
-- N1 + N3: measurement pinned off, instrumentation reduced to passthroughs
---------------------------------------------------------------------------

if PIN_PERF_OFF then
    local function pinOff()
        CD.PERF_DEBUG = false
        CD.PERF_CSV = false
        CD._perfLv = 0
    end
    pinOff()

    -- the tune store of an old save, or an admin command, may say "on"
    local origApplyTuning = CD.applyTuning
    if type(origApplyTuning) == "function" then
        CD.applyTuning = function(tbl)
            origApplyTuning(tbl)
            pinOff()
        end
    end
    CD.perfApplyLevel = function() pinOff() return 0 end
    CD.perfCsvArm = function(on)
        pinOff()
        if on and CD.log then CD.log("[CD_Perf] measurement is pinned off by CD_Perf; CSV not armed") end
    end
    CD.perfCalibrate = function() end

    -- six arguments like the original, so call sites do not allocate closures
    CD.pz = function(_k, fn, a, b, c, d, e, f) return fn(a, b, c, d, e, f) end
    CD.pzd = CD.pz
    -- dev: with the marker file Zomboid/Lua/PZButter_cdzones.on, every CD.pz section is timed and the top 12 by total are printed once a
    -- minute (`[PZButter_CompanionDogs] zone ...`). getTimestampMs is whole milliseconds, so one call reads 0 or 1; a call of d ms
    -- crosses a boundary with probability d, so the sum over a minute is unbiased (noisy for rare sections). Off: nothing changes.
    local okZ, zm = pcall(getFileReader, "PZButter_cdzones.on", false)
    if okZ and zm then
        pcall(function() zm:close() end)
        local tot, cnt = {}, {}
        CD.pz = function(k, fn, a, b, c, d, e, f)
            local t = getTimestampMs()
            local r = fn(a, b, c, d, e, f)
            tot[k] = (tot[k] or 0) + (getTimestampMs() - t)
            cnt[k] = (cnt[k] or 0) + 1
            return r
        end
        local last = getTimestampMs()
        Events.OnTick.Add(function()
            local now = getTimestampMs()
            if now - last < 60000 then return end
            last = now
            local keys = {}
            for k in pairs(tot) do keys[#keys + 1] = k end
            table.sort(keys, function(x, y) return tot[x] > tot[y] end)
            for i = 1, math.min(12, #keys) do
                print(("[PZButter_CompanionDogs] zone %d/%d ms %s n=%d"):format(i, tot[keys[i]], keys[i], cnt[keys[i]]))
            end
            tot, cnt = {}, {}
        end)
        print("[PZButter_CompanionDogs] zone timing on")
    end
    CD.pzWrap = function(_k, fn) return fn end
    CD.perfEnter = function() end
    CD.perfExit = function() end
    CD.perfCount = function() end
    CD.perfGauge = function() end
    CD.perfIn = function() return nil end
    CD.perfIn2 = function() return nil end
    CD.perfOut = function() end
    CD.perfOut2 = function() end
    CD.perfSample = function() end
end

---------------------------------------------------------------------------
-- N2: handler registration without the per-handler profiler closure
-- (Boot.lua's own stand-in). Handlers are NOT put behind one shared listener: 27 handlers
-- behind one listener with a pcall each cost ~12 us per tick against ~5.5 us for the
-- engine's own dispatch (tools/bench/BenchMerge.java), and sharing changed their order.
---------------------------------------------------------------------------

if PIN_PERF_OFF then
    if cfg.timing then
        -- CD-7 measurement build: time every handler that registers through
        -- CD.evAdd and print the top 10 keys by total and by max every 60 s.
        -- The shipped default stays the plain registration below; an error in
        -- a handler propagates and is simply not recorded.
        local totals, maxes, counts = {}, {}, {}
        local lastReport = getTimestampMs()
        local function report()
            local keys = {}
            for k in pairs(totals) do keys[#keys + 1] = k end
            table.sort(keys, function(a, b) return totals[a] > totals[b] end)
            for i = 1, math.min(10, #keys) do
                local k = keys[i]
                print(("[PZButter_CompanionDogs] timing %d/%dms %s max=%dms n=%d")
                    :format(i, totals[k], k, maxes[k], counts[k]))
            end
            table.sort(keys, function(a, b) return maxes[a] > maxes[b] end)
            for i = 1, math.min(10, #keys) do
                local k = keys[i]
                print(("[PZButter_CompanionDogs] timing by max: %d/%dms %s total=%dms n=%d")
                    :format(i, maxes[k], k, totals[k], counts[k]))
            end
        end
        CD.evAdd = function(ev, fn, key)
            key = key or "?"
            ev.Add(function(...)
                local t = getTimestampMs()
                fn(...)
                local dt = getTimestampMs() - t
                totals[key] = (totals[key] or 0) + dt
                if not maxes[key] or dt > maxes[key] then maxes[key] = dt end
                counts[key] = (counts[key] or 0) + 1
            end)
        end
        Events.OnTick.Add(function()
            local now = getTimestampMs()
            if now - lastReport >= 60000 then
                lastReport = now
                report()
            end
        end)
        print("[PZButter_CompanionDogs] evAdd timing on")
    else
        -- CD-12: in a vehicle the carry check walks the whole inventory on every update for a carried animal. The walk is
        -- made in Java; the mod's handler runs when there is one, and outside a vehicle, where it only resets its memory.
        local function carryGate(fn)
            local has = pzbHasAnimalItem
            if not has then return fn end
            return function(player)
                if player and CD.isMounted(player) and not has(player) then return end
                fn(player)
            end
        end
        CD.evAdd = function(ev, fn, key)
            if key == "cli.carry" then fn = carryGate(fn) end
            ev.Add(fn)
        end
    end
end

---------------------------------------------------------------------------
-- after every Companion Dogs file has loaded: drop the meter's own
-- listeners, which are no-ops while the measurement is off
---------------------------------------------------------------------------

local finished = false
local function finish()
    if finished then return end
    finished = true
    if not PIN_PERF_OFF then return end
    local pinned = { CD.perfTickEnd, CD.perfSampleClient }
    for _, fn in ipairs(pinned) do
        -- registered once per side (client and server file) in single player
        for _ = 1, 3 do
            pcall(Events.OnTick.Remove, fn)
        end
    end
    CD.PERF_DEBUG = false
    CD._perfLv = 0
end

if Events.OnGameStart then Events.OnGameStart.Add(finish) end
if Events.OnServerStarted then Events.OnServerStarted.Add(finish) end

---------------------------------------------------------------------------
-- M1: CD.data and CD.ownerKey answered once per frame per dog / player.
-- Single player and server only: a multiplayer client can have a dog's ModData
-- table replaced by a packet at any time. The frame counter runs on
-- OnTickEvenPaused, so it also advances while the game is paused.
--
-- Why the memo stays correct where Companion Dogs replaces the subtable
-- (getModData().CompanionDogs = ...), all under server/:
--   Carry.lua:256, 518, 570; Stash.lua:66, 140; Kennel.lua:96 - each assigns into
--   the dog's own ModData table, which is the table the memo holds, so the next
--   CD.data reads the new subtable from it in the same frame.
-- CD.data's body is the original's minus the profiler counter (pinned off above).
---------------------------------------------------------------------------

if cfg.dataMemo ~= false then
    local origOwnerKey = CD.ownerKey
    local frame, memoOn = 0, false
    local mdOf, dataFrame = {}, {}       -- dog -> its ModData table, frame it was read
    local keyOf, keyFrame = {}, {}       -- player -> owner key, frame it was computed
    local lastAnimal, lastMd, lastMdFrame
    local lastPl, lastPlKey, lastPlFrame
    local PRUNE_FRAMES = 600

    -- register only off the client: the handler's cost is the per-tick dispatch, and
    -- memoOn is always false on a client anyway.
    Events.OnGameStart.Add(function()
        if isClient() then memoOn = false; return end
        Events.OnTickEvenPaused.Add(function()
            if frame == 0 then memoOn = not isClient() end
        frame = frame + 1
        if frame % PRUNE_FRAMES == 0 then
            lastAnimal, lastMd, lastMdFrame = nil, nil, nil
            lastPl, lastPlKey, lastPlFrame = nil, nil, nil
            for a, f in pairs(dataFrame) do
                if frame - f > PRUNE_FRAMES then dataFrame[a], mdOf[a] = nil, nil end
            end
            for pl, f in pairs(keyFrame) do
                if frame - f > PRUNE_FRAMES then keyFrame[pl], keyOf[pl] = nil, nil end
            end
        end
    end)
    end)

    function CD.data(animal)
        local md
        if memoOn then
            if animal == lastAnimal and lastMdFrame == frame then
                md = lastMd
            elseif dataFrame[animal] == frame then
                md = mdOf[animal]
                lastAnimal, lastMd, lastMdFrame = animal, md, frame
            else
                md = animal:getModData()
                mdOf[animal], dataFrame[animal] = md, frame
                lastAnimal, lastMd, lastMdFrame = animal, md, frame
            end
        else
            md = animal:getModData()
        end
        local cd = md.CompanionDogs
        if not cd then cd = {}; md.CompanionDogs = cd end
        return cd
    end

    function CD.ownerKey(player)
        if not memoOn or player == nil then return origOwnerKey(player) end
        if player == lastPl and lastPlFrame == frame then return lastPlKey end
        if keyFrame[player] == frame then
            local k = keyOf[player]
            lastPl, lastPlKey, lastPlFrame = player, k, frame
            return k
        end
        local key = origOwnerKey(player)
        keyOf[player], keyFrame[player] = key, frame
        lastPl, lastPlKey, lastPlFrame = player, key, frame
        return key
    end
end

---------------------------------------------------------------------------
-- CD-6: the local Steam ID cannot change while the game runs, so the JNI
-- global is read once per process. State.lua:53 and Presence.lua:485 look
-- the name up in the global table at call time, so replacing the global
-- reaches both (and every other caller gets the same value faster).
-- nil and "" (Steam not up yet, non-Steam build) are never cached.
---------------------------------------------------------------------------

do
    local origSid = rawget(_G, "getCurrentUserSteamID")
    if type(origSid) == "function" then
        local cached
        local function memoSid()
            if cached ~= nil then return cached end
            local sid = origSid()
            if sid ~= nil and sid ~= "" then cached = sid end
            return sid
        end
        _G.getCurrentUserSteamID = memoSid
        print("[PZButter_CompanionDogs] Steam ID memo on")
    else
        print("[PZButter_CompanionDogs] Steam ID memo off (getCurrentUserSteamID is not a function)")
    end
end
