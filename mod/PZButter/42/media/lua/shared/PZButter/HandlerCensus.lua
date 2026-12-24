-- PZ Butter: per-tick Lua handler census.
--
-- The census wraps Events.<Name>.Add/.Remove so a slow tick can name the
-- handler that cost the time, and so a fix can take over exactly one handler
-- that a mod registered once. It records source file and first line, assigns
-- each registration to the mod whose folder contains it at the end of the load
-- phase, and then stops growing: run-time registrations only bump a counter.
if not (PZButter and PZButter.handlerCensus) then return end
if _G.PZButterCensusInstalled then return end
_G.PZButterCensusInstalled = true

local Events = Events
local Census = {}
PZButter.Census = Census

-- Per-frame / per-tick events only: the ones whose handler count a tick cares
-- about. Menu and screen events are deliberately absent.
local EVENT_NAMES = {
    "OnTick",
    "OnTickEvenPaused",
    "OnPlayerUpdate",
    "OnRenderTick",
    "OnRenderUpdate",
    "OnFETick",
    "OnPreUIDraw",
    "OnPostUIDraw",
    -- takeover only (Super Gore fix mod): routed handlers are the ones registered once at load
    "OnZombieUpdate",
    "LoadGridsquare",
    "ReuseGridsquare",
    -- periodic game-time events (Frost Revolution governor)
    "EveryOneMinute",
    "EveryTenMinutes",
    -- load-phase takeover (Repairable Windows fix mod)
    "OnLoadedTileDefinitions",
}

local state = {}
local finished = false
local unpack = unpack or table.unpack

local function normalize(path)
    if type(path) ~= "string" then return nil end
    path = path:gsub("\\", "/"):lower():gsub("/+$", "")
    if path == "" then return nil end
    return path
end

local function source(fn)
    local file, line
    local ok, v = pcall(getFilenameOfClosure, fn)
    if ok then file = v end
    ok, v = pcall(getFirstLineOfClosure, fn)
    if ok then line = v end
    return file, line
end

-- C-374: another mod (the Performance Profiler) may wrap Events.<Name>.Add on top of ours and hand us its own
-- wrapper, whose file is that mod's. Then the handler's file is the first file on the call stack below the
-- wrapping Add's frames. nil when no foreign Add sits on top, or without call-stack functions (pz-luajit).
local SELF = "handlercensus.lua"
local function registrant(name)
    local ev = Events and Events[name]
    local wrapFile = normalize((source(ev and ev.Add)))
    if not wrapFile or wrapFile:sub(-#SELF) == SELF then return nil end
    local co = getCurrentCoroutine and getCurrentCoroutine()
    if not co then return nil end
    local passed = false
    for i = getCallframeTop(co) - 1, 0, -1 do
        local f = normalize(getFilenameOfCallframe(getCoroutineCallframeStack(co, i)))
        if f and f:sub(-#SELF) ~= SELF then
            if f == wrapFile then passed = true
            elseif passed then return f end
        end
    end
    return nil
end

local function record_add(name, fn)
    local st = state[name]
    if not st then
        st = { entries = {}, by_fn = {}, runtime = 0 }
        state[name] = st
    end
    if finished then
        st.runtime = st.runtime + 1
        return
    end
    local entry = st.by_fn[fn]
    if entry then
        entry.count = entry.count + 1
        return
    end
    local file, line = source(fn)
    local ok, reg = pcall(registrant, name)
    if ok and reg then file, line = reg, nil end
    entry = { fn = fn, file = file, line = line, count = 1, owner = nil }
    st.by_fn[fn] = entry
    st.entries[#st.entries + 1] = entry
end

local function record_remove(name, fn)
    local st = state[name]
    if not st then return end
    local entry = st.by_fn[fn]
    if not entry then return end
    entry.count = entry.count - 1
    if entry.count > 0 then return end
    st.by_fn[fn] = nil
    for i = 1, #st.entries do
        if st.entries[i] == entry then
            table.remove(st.entries, i)
            return
        end
    end
end

local function wrap(name)
    local ev = Events and Events[name]
    if not ev or ev.Add == nil or ev.Remove == nil then return end
    local add, remove = ev.Add, ev.Remove
    ev.Add = function(fn, ...)
        local result = { add(fn, ...) }
        pcall(record_add, name, fn)
        return unpack(result)
    end
    ev.Remove = function(fn, ...)
        local result = { remove(fn, ...) }
        pcall(record_remove, name, fn)
        return unpack(result)
    end
end

for _, name in ipairs(EVENT_NAMES) do wrap(name) end

local function mod_dirs()
    local dirs = {}
    local ok, ids = pcall(getActivatedMods)
    if not ok or ids == nil then return dirs end
    -- the game returns a java.util.List (userdata in Lua): every owner was nil while this required a Lua table
    local okN, n = pcall(function() return ids:size() end)
    local list = {}
    if okN and type(n) == "number" then
        for i = 0, n - 1 do list[#list + 1] = ids:get(i) end
    elseif type(ids) == "table" then
        list = ids
    end
    for _, id in ipairs(list) do
        local got, info = pcall(getModInfoByID, id)
        if got and info then
            -- the root, its 42.x folder and common/: a handler's file lies in one of them
            for _, getter in ipairs({ "getDir", "getVersionDir", "getCommonDir" }) do
                local okDir, dir = pcall(function() return info[getter](info) end)
                dir = okDir and normalize(dir) or nil
                if dir then dirs[#dirs + 1] = { id = id, dir = dir } end
            end
        end
    end
    return dirs
end

local function owner_of(file, dirs)
    file = normalize(file)
    if not file then return nil end
    local best, bestLen
    for _, m in ipairs(dirs) do
        if (file == m.dir or file:sub(1, #m.dir + 1) == m.dir .. "/")
                and (bestLen == nil or #m.dir > bestLen) then
            best, bestLen = m.id, #m.dir
        end
    end
    return best
end

function Census.finish()
    if finished then return end
    finished = true
    local dirs = mod_dirs()
    local total, byOwner = 0, {}
    for _, st in pairs(state) do
        for _, entry in ipairs(st.entries) do
            entry.owner = owner_of(entry.file, dirs)
            total = total + entry.count
            if entry.owner then
                byOwner[entry.owner] = (byOwner[entry.owner] or 0) + entry.count
            end
        end
    end
    local owners = {}
    for id, n in pairs(byOwner) do owners[#owners + 1] = { id = id, n = n } end
    table.sort(owners, function(a, b)
        if a.n ~= b.n then return a.n > b.n end
        return a.id < b.id
    end)
    local parts = {}
    for i = 1, math.min(#owners, 5) do
        parts[#parts + 1] = owners[i].id .. "=" .. owners[i].n
    end
    local runtime = 0
    for _, st in pairs(state) do runtime = runtime + st.runtime end
    print("[PZButter] handlerCensus: " .. total .. " handlers"
        .. (#parts > 0 and (", top owners " .. table.concat(parts, ", ")) or "")
        .. (runtime > 0 and (", runtime=" .. runtime) or ""))
end

function Census.list(event)
    local out = {}
    local st = state[event]
    if not st then return out end
    for _, entry in ipairs(st.entries) do
        out[#out + 1] = {
            fn = entry.fn,
            file = entry.file,
            line = entry.line,
            count = entry.count,
            owner = entry.owner,
        }
    end
    return out
end

function Census.runtime(event)
    local st = state[event]
    return st and st.runtime or 0
end

-- Remove and return the one load-phase handler matchFn selects. A handler
-- registered more than once, added at run time, or with no known owner is not
-- a safe takeover and is left alone. A nil answer has a second value naming why.
function Census.route(event, matchFn)
    if not finished then return nil, "census not finished" end
    local st = state[event]
    if not st then return nil, "no handler registered for " .. tostring(event) end
    local found
    for _, entry in ipairs(st.entries) do
        local ok, hit = pcall(matchFn, entry)
        if ok and hit then
            if found then return nil, "more than one match" end
            found = entry
        end
    end
    if not found then
        return nil, "no load-phase match (" .. #st.entries .. " handlers, " .. st.runtime .. " added at run time)"
    end
    if found.count ~= 1 then return nil, "registered " .. found.count .. " times" end
    if not found.owner then return nil, "no owner for " .. tostring(found.file) end
    local ev = Events and Events[event]
    if not ev or ev.Remove == nil then return nil, "no Events." .. tostring(event) .. ".Remove" end
    local ok = pcall(ev.Remove, found.fn)
    if not ok then return nil, "Remove failed" end
    -- A foreign Remove may not go through our wrapper; keep the registry honest.
    if st.by_fn[found.fn] then record_remove(event, found.fn) end
    return found.fn
end

-- Load-phase takeover, usable while files are still loading (before finish): remove and return the one handler
-- of this event whose file ends with fileSuffix, for the caller to run later. Same "exactly one" rule; no owner
-- check, since owners are only known at finish. A nil answer has a second value naming why.
local function take_recorded(event, want)
    local st = state[event]
    if not st then return nil, "no handler registered for " .. tostring(event) end
    local found
    for _, entry in ipairs(st.entries) do
        local f = normalize(entry.file)
        if f and f:sub(-#want) == want then
            if found then return nil, "more than one match" end
            found = entry
        end
    end
    if not found then return nil, "no load-phase match" end
    if found.count ~= 1 then return nil, "registered " .. found.count .. " times" end
    local ev = Events and Events[event]
    if not ev or ev.Remove == nil or not pcall(ev.Remove, found.fn) then return nil, "Remove failed" end
    if st.by_fn[found.fn] then record_remove(event, found.fn) end
    return found.fn
end

-- A mod above PZ Butter in the mod list loads its shared files first, so the census never saw its Add
-- (Repairable Windows 2026-12-23, Legendary Utility Loot 2026-12-24). Java then finds the handler in the event itself:
-- removes and returns it, or nil and why.
local function take_early(event, want, why)
    want = want:gsub("^/+", "")   -- the Java side puts its own "/" in front
    local find, ev = PZButter.findCallback, Events and Events[event]
    local ok, early = pcall(function() return find and find(event, want) end)
    if not (ok and early and ev and ev.Remove) then return nil, why end
    if not pcall(ev.Remove, early) or find(event, want) then return nil, "Remove failed" end
    return early
end

function Census.take(event, fileSuffix)
    local want = normalize(fileSuffix)
    if finished then return nil, "load phase is over" end
    if not want then return nil, "no file given" end
    local fn, why = take_recorded(event, want)
    if fn or why:find("^no ") == nil then return fn, why end
    return take_early(event, want, why)
end

-- route() by source file alone: the one load-phase handler whose file ends with
-- fileSuffix (normalised, "/" separators, lower case). Same "exactly one" rule as route.
function Census.routeByFile(event, fileSuffix)
    local want = normalize(fileSuffix)
    if not want then return nil end
    local seen = false
    local fn, why = Census.route(event, function(entry)
        local f = normalize(entry.file)
        local hit = f ~= nil and f:sub(-#want) == want
        seen = seen or hit
        return hit
    end)
    -- not when handlers came at run time: the one found could be one of those, and its mod may take it out again
    if fn or seen or not finished or Census.runtime(event) > 0 then return fn, why end
    return take_early(event, want, why)
end

-- The load phase ends when the game starts: client OnGameStart, dedicated
-- server OnGameBoot. Registered through the original Add, not our wrapper.
local boot = "OnGameStart"
local okServer, server = pcall(isServer)
if okServer and server then boot = "OnGameBoot" end
local bootEvent = Events and Events[boot]
if bootEvent and bootEvent.Add then bootEvent.Add(Census.finish) end
