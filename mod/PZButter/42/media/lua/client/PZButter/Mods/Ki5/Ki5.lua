-- KI5 handler bundle: one OnPlayerUpdate dispatcher for recognised vehicle handlers.
-- The table is data from tools/ki5scan.py; this file never parses mod code.
-- Butter Smooth Mods: KI5 module (runs when damnlib is enabled; PZButter.smooth.ki5 comes from Java). Every exit says why: the 2026-11-05 A/B ran with no
-- line at all and measured nothing.
if not (PZButter and PZButter.smooth and PZButter.smooth.ki5) then return end
if not PZButter.Census then print("[PZButter_KI5] off (needs handlerCensus=true in PZButter.properties)") return end
if isServer and isServer() then return end
if _G.PZButterKi5Installed then return end
_G.PZButterKi5Installed = true

local Ki5 = {}
PZButter.Ki5 = Ki5
-- read at install: "Ki5.lua" loads before "ki5table.lua" and "ki5names.lua" (byte order puts K before k)
local rows = {}
local names = {}
local syncMs = 100   -- shortest gap between two sync calls while the vehicle, type and seat stay the same (a row's ms overrides it)
Ki5.now = getTimestampMs

local function normalize(path)
    if type(path) ~= "string" then return nil end
    path = path:gsub("\\", "/"):lower()
    path = path:gsub("/+$", "")
    if path == "" then return nil end
    return path
end

local function parse_id(id)
    if type(id) ~= "string" then return nil end
    local mod, file, line = id:match("^(.-):(.*):(%d+)$")
    if not mod then return nil end
    return mod, normalize(file), tonumber(line)
end

-- entry.line is the closure's first instruction (inside the function); the row spans line .. last
local function match_row(entry, mod, file, line, last)
    if entry.count ~= 1 or type(entry.line) ~= "number" or entry.line < line or entry.line > (last or line) then return false end
    if normalize(entry.file) == nil then return false end
    local actual = normalize(entry.file)
    return actual == file or actual:sub(-(#file + 1)) == "/" .. file
end

-- the table's file with a leading version folder ("42.13/", "common/") cut off: a mod update or another
-- game version moves the file between those folders
local function bare(file)
    return (file:gsub("^42[%d%.]*/", ""):gsub("^common/", ""))
end

-- A row whose name is a global "Owner.Function" is found by that name, so a mod update that shifts lines
-- or folders keeps the takeover. The census entry must still be the one registration of that function and
-- lie in the row's file, so a foreign global of the same name is left alone.
local function resolve_name(row, file)
    local owner, name = tostring(row.name):match("^([%w_]+)%.([%w_]+)$")
    local t = owner and _G[owner]
    local fn = type(t) == "table" and t[name] or nil
    if type(fn) ~= "function" or not file then return nil end
    local want = bare(file)
    return PZButter.Census.route("OnPlayerUpdate", function(e)
        local actual = normalize(e.file)
        return e.fn == fn and actual ~= nil and (actual == want or actual:sub(-(#want + 1)) == "/" .. want)
    end)
end

local function resolve(row)
    local mod, file, line = parse_id(row.id)
    if not mod then return nil end
    local fn = resolve_name(row, file)
    if fn then return fn end
    return PZButter.Census.route("OnPlayerUpdate", function(e)
        return match_row(e, mod, file, line, tonumber(row.last))
    end)
end

local handlers = {}   -- Ki5.install() appends one {row = row, fn = fn} per taken-over handler
local by_name = {}
local anyEvery = false   -- set at install: is any taken-over handler of kind "every"
local errs = {}    -- tkey -> handler -> {n, till}; shared by reference into plan nodes
-- split screen: each local player has its own plan. A plan is the chain of the handlers that fit
-- the player's vehicle type, built when the vehicle, type or seat changes instead of filtering every
-- handler on every dispatch; a fresh chain also lets every sync handler run at once again.
local plans = {}   -- player -> plan (head object carrying its own key + chain)
local IDLE = 30    -- a plan without handlers: updates between two looks at more than the vehicle itself
local FOOT, NOVT = "\0foot", "\0nil"

local function errRec(tkey, h)
    local t = errs[tkey]
    if not t then t = {} errs[tkey] = t end
    local r = t[h]
    if not r then r = {n = 0, till = -1e300} t[h] = r end
    return r
end

local matches = {}   -- vehicle script (or on foot) -> the handlers that apply, filtered once; cleared when one is added

local function filter(veh, vtype)
    local out = {}
    for i = 1, #handlers do
        local h = handlers[i]
        local row = h.row
        local types = row.types or {}
        local ok
        if not veh then
            ok = row.onFoot ~= "none" and #types == 0
        elseif #types == 0 then
            ok = true
        else
            ok = false
            if vtype then
                for j = 1, #types do
                    if string.find(vtype, types[j], 1, true) then ok = true break end
                end
            end
        end
        if ok then out[#out + 1] = h end
    end
    return out
end

local function build(veh, vtype, seat)
    local plan = {veh = veh, vtype = vtype, seat = seat, hasEvery = false}
    local tkey = (not veh) and FOOT or vtype or NOVT
    local list = matches[tkey]
    if not list then
        list = filter(veh, vtype)
        matches[tkey] = list
    end
    local tail = plan
    for i = 1, #list do
        local h = list[i]
        local kind = h.row.kind
        if kind == "every" then plan.hasEvery = true end
        local node = {h = h, sync = kind == "sync", ms = h.row.ms or syncMs, e = errRec(tkey, h)}
        tail.nxt = node
        tail = node
    end
    return plan
end

local stockNow = getTimestampMs
local lastPlayer, lastPlan

function Ki5.dispatch(player)
    if not player then return end
    local veh = player:getVehicle()
    local plan
    if player == lastPlayer then
        plan = lastPlan
    else
        plan = plans[player]
        lastPlayer, lastPlan = player, plan
    end
    -- on foot with no on-foot handlers: veh is nil so vtype/seat cannot change until the player enters a vehicle
    if plan and plan.nxt == nil and plan.veh == veh then
        if not veh then return end
        if plan.idle < IDLE then
            plan.idle = plan.idle + 1
            return
        end
    end
    local nowFn = Ki5.now
    local now
    if nowFn == stockNow and stockNow then
        now = stockNow()
    else
        local ok, t = pcall(nowFn)
        if ok then now = t end   -- no clock: every handler runs, unthrottled
    end
    local vtype, seat
    if veh then
        vtype = veh:getScriptName()   -- asked every time: a vehicle can be given another script while the player sits in it
        seat = veh:getSeat(player)
    end
    if not plan or plan.veh ~= veh or plan.vtype ~= vtype or plan.seat ~= seat then
        plan = build(veh, vtype, seat)
        plans[player] = plan
        lastPlayer, lastPlan = player, plan
    end
    plan.idle = 0
    local node = plan.nxt
    if not node then return end
    local doEvery = plan.hasEvery
    if not doEvery and now and plan.nextDue and now < plan.nextDue then return end
    local P = PZButter
    if doEvery and P.ki5EveryStart then P.ki5EveryStart() end
    local nextDue = (not doEvery and now) and 1e300 or nil
    while node do
        local e = node.e
        local due = e.till
        if not now or now >= due then
            local last = node.last
            if not (now and node.sync and last and now - last < node.ms) then
                if node.sync then
                    node.last = now
                    due = now + node.ms
                end
                local h = node.h
                local ok, err = pcall(h.fn, player)
                if ok then
                    if e.n > 0 then e.n = 0 e.till = -1e300 end
                else
                    local n = e.n + 1
                    e.n = n
                    due = (now or -1e300) + (n == 1 and 1000 or n == 2 and 5000 or 30000)
                    e.till = due
                    if n == 1 then
                        print("[PZButter_KI5] " .. tostring(h.row.name) .. " error: " .. tostring(err))
                    end
                end
            else
                due = last + node.ms
            end
        end
        if nextDue and due and due < nextDue then nextDue = due end
        node = node.nxt
    end
    if nextDue and nextDue < 1e300 then plan.nextDue = nextDue else plan.nextDue = nil end
    if doEvery and P.ki5EveryStop then P.ki5EveryStop() end
end

-- the function a name row points at, when its owner global holds it; else nil
local function owned(row)
    local t = _G[row.owner]
    if type(t) ~= "table" then return nil end
    local fn = t[row.fn]
    if type(fn) ~= "function" then return nil end
    return fn
end

local function add(row, fn)
    for k in pairs(matches) do matches[k] = nil end
    local h = {row = row, fn = fn}
    handlers[#handlers + 1] = h
    by_name[row.name] = h
    if row.kind == "every" then anyEvery = true end
end

local started = false
function Ki5.start()
    if started then return end
    started = true
    Events.OnPlayerUpdate.Add(Ki5.dispatch)
end

-- KI5PerfPatch on the mod list? Its dispatcher keeps its own copy of every handler, so taking one
-- over now would run it twice; the module defers to the first tick instead (Ki5.takeover).
local function ki5PerfActive()
    local ok, yes = pcall(function() return getActivatedMods():contains("KI5PerfPatch") end)
    return ok and yes == true
end

-- One OnTick after both mods' installs: replace KI5PerfPatch's dispatcher (a known file) and take
-- over the handlers it had removed, so they run under our dispatcher with our throttles.
function Ki5.takeover()
    Events.OnTick.Remove(Ki5.takeover)
    local fn, sha
    if PZButter.findCallback then fn, sha = PZButter.findCallback("OnPlayerUpdate", "ki5perfpatch_vehicleupdates.lua") end
    if not fn then print("[PZButter_KI5] KI5PerfPatch: no dispatcher found, nothing taken over") return end
    if not (PZButter.Ki5PerfKnown or {})[sha] then
        print("[PZButter_KI5] KI5PerfPatch file " .. tostring(sha) .. " not known: its handlers stay with its dispatcher")
        return
    end
    Events.OnPlayerUpdate.Remove(fn)
    local n = 0
    for _, row in ipairs(names) do
        if not by_name[row.name] then
            local f = owned(row)
            if f then add(row, f); n = n + 1 end
        end
    end
    for k in pairs(plans) do plans[k] = nil end   -- chains were built without the new handlers
    lastPlayer, lastPlan = nil, nil
    if #handlers > 0 then Ki5.start() end
    print("[PZButter_KI5] KI5PerfPatch's dispatcher replaced, " .. n .. " handler(s) taken over")
end

-- Census.route answers only after the census has finished, at OnGameStart; this file loads before that, so the
-- handlers are taken over then (finish is idempotent, so the order of the two OnGameStart handlers does not matter)
function Ki5.install()
    PZButter.Census.finish()
    rows = PZButter.Ki5Table or {}
    names = PZButter.Ki5Names or {}
    local defer = ki5PerfActive()
    local named = {}
    for _, row in ipairs(names) do named[row.name] = true end
    for _, row in ipairs(rows) do
        -- an "unchecked" row is no verified vehicle handler; taking it over (the resolve below)
        -- would change other mods' stock behaviour (pausing a foreign handler on its errors)
        if row.kind ~= "unchecked" and not by_name[row.name] and not (defer and named[row.name]) then
            local fn = resolve(row)
            if fn then add(row, fn) end
        end
    end
    -- rows by name (ki5names.lua): an owner table and function name, not a census line. Skipped in
    -- defer mode: those handlers are KI5PerfPatch's dispatcher's to run until the first tick.
    if not defer then
        for _, row in ipairs(names) do
            if not by_name[row.name] then
                local fn = owned(row)
                if fn then
                    fn = PZButter.Census.route("OnPlayerUpdate", function(e) return e.fn == fn end)
                    if fn then add(row, fn) end
                end
            end
        end
    end
    if defer then Events.OnTick.Add(Ki5.takeover) end
    if #handlers == 0 then
        if defer then
            print("[PZButter_KI5] waiting for KI5PerfPatch's dispatcher (first tick)")
            return
        end
        local entries = PZButter.Census.list("OnPlayerUpdate")
        print("[PZButter_KI5] off (no recognised handlers; " .. #rows .. " rows, "
            .. #entries .. " OnPlayerUpdate handlers in the census)")
        -- why: the census entries in each row's file (a line, count or owner that differs explains the miss)
        local shown = 0
        for _, row in ipairs(rows) do
            if shown >= 5 then break end
            local _, file = parse_id(row.id)
            for _, e in ipairs(entries) do
                local actual = normalize(e.file)
                if file and actual and (actual == file or actual:sub(-(#file + 1)) == "/" .. file) then
                    print("[PZButter_KI5] row " .. row.id .. " vs census line " .. tostring(e.line)
                        .. ", count " .. tostring(e.count) .. ", owner " .. tostring(e.owner))
                    shown = shown + 1
                end
            end
        end
        if shown == 0 then print("[PZButter_KI5] no census entry is in any row's file") end
        return
    end
    Ki5.start()
    print("[PZButter_KI5] " .. #handlers .. " handler(s)")
end
Events.OnGameStart.Add(Ki5.install)
