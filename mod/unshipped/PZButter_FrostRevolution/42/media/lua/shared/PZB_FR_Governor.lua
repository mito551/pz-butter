-- PZ Butter: Plysken Frost Revolution governor (plan 2026-11-25-opt-3732755978).
-- PFR's own functions keep every freeze, thaw and temperature decision. This file only
--   S1  pins ItemContainer.customTemperature so the engine stops drifting frozen food (the pin needs the engine's own getTemperature),
--   S2  runs PFR's per-frame handler on every k-th frame, with a drift sentinel that returns it to every frame,
--   S3  runs PFR's thaw sweep every m-th game minute and soon after an item moved (S4),
--   S7  on an MP client, S1/S2 apply to PFR's display pass and the local player's room only,
--   S5/S6 swap two leaf helpers after a runtime equivalence check against PFR's own.
-- Any failed lookup leaves that step off and logs one line. Hooks never throw.
if not (PZButter and PZButter.Census) then return end
local FR = _G.PZB_FR or {}
if FR.loaded then return end
FR.loaded = true
_G.PZB_FR = FR

local LOG = "[PZButter_FrostRevolution] "
local PIN_C, PIN_EVERY_MS, BURST_MS, TRIP_MS, SENTINEL_N, WATCH_MAX, CHECK_N, TEMP_TTL_MS =
    0.01, 1000, 5000, 30000, 8, 400, 2000, 2000
local HEAT_BAND = 0.5   -- PFR's own repair band for heat

local now = function() return getTimestampMs and getTimestampMs() or 0 end
local function say(s) print(LOG .. s) end
local cfg = function() return _G.PZB_FR_Config or {} end

-- state, exposed for the tests
local S = { frame = 0, minute = 0, burstUntil = 0, fastUntil = 0, nextPin = 0, trips = 0,
            pinned = {}, watch = {}, cursor = 1, covered = false, orig = {}, thawPoke = false, thawAt = 0, off = {} }
FR.state = S

local function off(step, why)
    if not S.off[step] then S.off[step] = why; say(step .. " off (" .. why .. ")") end
end

function FR.poke()
    local t = now()
    S.burstUntil = t + BURST_MS
    S.thawPoke = true
end

-- S5 / S6: swap a leaf helper in PFR's table; the first CHECK_N calls are compared with PFR's own answer.
local function swap(tab, name, make, step)
    local orig = tab[name]
    if type(orig) ~= "function" then return off(step, name .. " missing") end
    tab[name] = make(orig, function(why)
        tab[name] = orig
        off(step, why)
    end)
end

local function stoveSwap(orig, restore)
    local n = 0
    return function(obj)
        local r = false
        if obj and instanceof(obj, "IsoStove") and obj.Activated then r = obj:Activated() == true end
        if n < CHECK_N then
            n = n + 1
            local want = orig(obj)
            if want ~= r then restore("isActiveStove answered " .. tostring(r) .. " not " .. tostring(want)); return want end
        end
        return r
    end
end

local function tempSwap(orig, restore)
    local byRoom, n, bad = setmetatable({}, { __mode = "k" }), 0, 0
    return function(sq, useCache)
        if not (useCache and sq and sq.getRoom) then return orig(sq, useCache) end
        local room = sq:getRoom()
        if not room then return orig(sq, useCache) end
        local t = now()
        local e = byRoom[room]
        if e and t - e.t < TEMP_TTL_MS then
            if n < CHECK_N then
                n = n + 1
                if orig(sq, false) ~= e.v then
                    bad = bad + 1
                    if bad >= 20 then restore("room temperature table disagreed with PFR " .. bad .. " times") end
                end
            end
            return e.v
        end
        local v = orig(sq, useCache)
        byRoom[room] = { v = v, t = t }
        return v
    end
end

-- S1: pin every container of a cold room. Returns whether every cold unit's room was reachable.
local function eachItem(list, fn)
    for i = 0, list:size() - 1 do fn(list:get(i)) end
end

local function pinContainer(cnt, seen, watch, depth)
    if not cnt or seen[cnt] or depth > 4 then return end
    seen[cnt] = true
    cnt:setCustomTemperature(PIN_C)
    eachItem(cnt:getItems(), function(item)
        if item and instanceof(item, "Food") then
            if #watch < WATCH_MAX and item:isFrozen() then watch[#watch + 1] = item end
        elseif item and instanceof(item, "InventoryContainer") then
            pinContainer(item:getInventory(), seen, watch, depth + 1)
        end
    end)
end

-- Room sources: the IsoRooms to pin, and whether the frame rate may drop for them.
local function coldRoom(sq)
    local temp = PFR.RoomScan.getActiveColdRoomTemp(sq, true)
    if temp ~= nil and temp <= 0 then return true, sq:getRoom() end
    return false
end

local function serverRooms()
    local rooms, covered, seen = {}, true, {}
    for _, cu in pairs(PFR.ColdRoomSystem.coldUnits) do
        local sq = cu and cu.getSquare and cu:getSquare()
        if sq then
            local cold, room = coldRoom(sq)
            if cold then
                if not room then covered = false
                elseif not seen[room] then seen[room] = true; rooms[#rooms + 1] = room end
            end
        end
    end
    return rooms, covered
end

-- S7: an MP client only displays the local player's room. Anywhere else PFR's pass stays at stock rate.
local function clientRooms()
    local p = getPlayer and getPlayer()
    local sq = p and p:getCurrentSquare()
    if sq then
        local cold, room = coldRoom(sq)
        if cold and room then return { room }, true end
    end
    return {}, false
end

local function pinPass(roomsFn)
    local seen, watch, Scan = {}, {}, PFR.RoomScan
    local rooms, covered = roomsFn()
    for _, room in ipairs(rooms) do
        eachItem(room:getSquares(), function(s)
            eachItem(s:getObjects(), function(o)
                if o and o.getContainer and not Scan.isActiveStove(o) then pinContainer(o:getContainer(), seen, watch, 0) end
            end)
            eachItem(s:getWorldObjects(), function(w)
                local it = w and w.getItem and w:getItem()
                if it and instanceof(it, "InventoryContainer") then pinContainer(it:getInventory(), seen, watch, 1) end
            end)
        end)
    end
    for cnt in pairs(S.pinned) do if not seen[cnt] then cnt:setCustomTemperature(0) end end
    S.pinned, S.watch, S.covered = seen, watch, covered
    if S.cursor > #watch then S.cursor = 1 end
end

local function unpinAll()
    for cnt in pairs(S.pinned) do pcall(cnt.setCustomTemperature, cnt, 0) end
    S.pinned, S.watch, S.covered = {}, {}, false
end

-- One drifted item in a pinned room returns PFR's handler to every frame for TRIP_MS.
local function sentinel(t)
    local w = S.watch
    local n = #w
    if n == 0 then return end
    for _ = 1, math.min(SENTINEL_N, n) do
        local item = w[S.cursor]
        S.cursor = S.cursor % n + 1
        if item and (not item:isFrozen() or item:getFreezingTime() ~= 0 or item:getHeat() > HEAT_BAND) then
            S.fastUntil = t + TRIP_MS
            S.trips = S.trips + 1
            if S.trips <= 3 or S.trips % 100 == 0 then say("sentinel trip " .. S.trips .. ": the per-frame pass is back to every frame for 30 s") end
            return
        end
    end
end

local function fail(step, err)
    cfg().pin = false
    pcall(unpinAll)
    off(step, tostring(err))
end

local function governor(orig, roomsFn)
    return function()
        S.frame = S.frame + 1
        local t = now()
        local c = cfg()
        if c.pin and t >= S.nextPin then
            S.nextPin = t + PIN_EVERY_MS
            local ok, err = pcall(pinPass, roomsFn)
            if not ok then fail("pin", err) end
        end
        local k = c.k or 1
        if c.pin and S.covered and k > 1 then
            local ok, err = pcall(sentinel, t)
            if not ok then fail("sentinel", err) end
        else
            k = 1
        end
        if k <= 1 or t < S.burstUntil or t < S.fastUntil or S.frame % k == 0 then orig() end
    end
end

local function thawGovernor(orig)
    return function()
        S.minute = S.minute + 1
        local m = cfg().m or 1
        if m <= 1 or S.minute % m == 0 then S.thawPoke = false; orig() end
    end
end

local function tickThawPoke(orig)
    -- soon after an item moved: one sweep per second at most
    return function()
        local t = now()
        if S.thawPoke and t >= S.thawAt then
            S.thawPoke, S.thawAt = false, t + 1000
            orig()
        end
    end
end

local function wrapGlobal(class, method)
    local C = _G[class]
    if type(C) ~= "table" or type(C[method]) ~= "function" then return off("trigger " .. class, "missing") end
    local o = C[method]
    C[method] = function(...) FR.poke(); return o(...) end
end

function FR.install()
    if FR.installed ~= nil then return FR.installed end
    FR.installed = false
    if not (PFR and PFR.ColdRoomSystem and PFR.RoomScan and type(PFR.ColdRoomSystem.thawCarriedItems) == "function") then
        say("PFR not found, nothing patched")
        return false
    end
    local ver = "unknown"
    local okI, info = pcall(getModInfoByID, "PFR")
    if okI and info then local okV, v = pcall(info.getModVersion, info); if okV and v then ver = v end end
    say("PFR " .. ver)
    FR.installed = true
    local Census = PZButter.Census
    Census.finish()
    local c = cfg()

    swap(PFR.RoomScan, "isActiveStove", stoveSwap, "S5")
    swap(PFR.RoomScan, "getActiveColdRoomTemp", tempSwap, "S6")

    local wantTick = c.pin == true   -- the frame rate only moves when the pin holds the drift off
    local wantThaw = (c.m or 1) > 1
    if wantTick then
        local step, file, rooms = "S1/S2", "PFRColdRoomSystem.lua", serverRooms
        if isClient() and not isServer() then step, file, rooms = "S7", "PFRFreezeDisplay.lua", clientRooms end
        local sample = Census.routeByFile("OnTick", "PFR/" .. file)
        if sample then Events.OnTick.Add(governor(sample, rooms)) else wantTick = false; off(step, "OnTick handler of " .. file .. " not found") end
    end
    if wantThaw then
        local f = PFR.ColdRoomSystem.thawCarriedItems
        local ok = pcall(Events.EveryOneMinute.Remove, f)
        if ok then
            Events.EveryOneMinute.Add(thawGovernor(f))
            Events.OnTick.Add(tickThawPoke(f))
        else
            off("S3", "could not remove PFR's thaw handler")
        end
    end
    if wantTick or wantThaw then
        for _, t in ipairs({ { "ISInventoryTransferAction", "perform" }, { "ISDropItemAction", "perform" }, { "ISGrabItemAction", "perform" } }) do
            wrapGlobal(t[1], t[2])
        end
        if Events.OnObjectAdded then Events.OnObjectAdded.Add(FR.poke) end
        if Events.OnContainerUpdate then Events.OnContainerUpdate.Add(FR.poke) end
    end
    S.burstUntil = now() + BURST_MS
    return true
end

if Events and Events.OnGameStart then Events.OnGameStart.Add(FR.install) end
