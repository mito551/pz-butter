-- PZ Butter: modOptionsFast. Stock PZAPI.ModOptions:load() re-reads and re-parses ModOptions.ini once per mod during a
-- Lua (re)load. With the key on, the wrapper reads the file once per Lua load and, on every call, does what stock does:
-- reset OtherOptions, apply every matching line, keep every other raw line in file order. With the key off it only
-- counts (PZButterModOptions.calls/reads/ms). Stock load() is back at the main menu.
-- This is a shared file: LuaManager.LoadDirBase() runs every shared file of every mod before any client file
-- (bytecode, 2026-11-19), so the first assignment of PZAPI.ModOptions.load, in the game's client file, is caught here.
if not PZButter then return end

local stringtoboolean = { ["true"] = true, ["false"] = false }

-- one applier per option type: the body of the matching branch of stock load()
local appliers = {
    textentry = function(opt, v) if v ~= "" then opt.value = v end end,
    tickbox = function(opt, v) if stringtoboolean[v] ~= nil then opt.value = stringtoboolean[v] end end,
    slider = function(opt, v) if tonumber(v) ~= nil then opt.value = tonumber(v) end end,
    multipletickbox = function(opt, v)
        for i, s in ipairs(luautils.split(v, " ")) do
            if stringtoboolean[s] ~= nil and opt.values[i] ~= nil then opt.values[i].value = stringtoboolean[s] end
        end
    end,
    combobox = function(opt, v) if tonumber(v) ~= nil then opt.selected = tonumber(v) end end,
    colorpicker = function(opt, v)
        local c = luautils.split(v, " ")
        if #c == 4 and tonumber(c[1]) ~= nil and tonumber(c[2]) ~= nil and tonumber(c[3]) ~= nil and tonumber(c[4]) ~= nil then
            opt.color = { r = tonumber(c[1]), g = tonumber(c[2]), b = tonumber(c[3]), a = tonumber(c[4]) }
        end
    end,
    keybind = function(opt, v) if tonumber(v) then opt.key = tonumber(v) end end,
}

-- counters, reset per Lua load; the line is printed once at the main menu and once at game start
local stats = { calls = 0, reads = 0, ms = 0, mode = PZButter.modOptionsFast and "fast" or "stock" }
PZButterModOptions = stats
local printedAt = {}
local function report(where)
    if printedAt[where] then return end
    printedAt[where] = true
    print("[PZButter] modOptions: " .. stats.calls .. " load calls, " .. stats.reads .. " ini reads, " .. stats.ms .. " ms (" .. stats.mode .. ")")
end

local lines = nil   -- { {raw = line, t = split fields}, ... } read once per Lua load (fast mode)
local function readLines()
    stats.reads = stats.reads + 1
    local out = {}
    if GameFile and GameFile.MOD_OPTIONS then   -- 42.23: vanilla reads the ini through GameFile; so do we
        for _, line in iter(GameFile.MOD_OPTIONS:lines()) do out[#out + 1] = { raw = line, t = luautils.split(line, "|") } end
        return out
    end
    local file = getFileReader("ModOptions.ini", true)
    if not file then return out end
    while true do
        local line = file:readLine()
        if line == nil then file:close(); break end
        out[#out + 1] = { raw = line, t = luautils.split(line, "|") }
    end
    return out
end

local wrapper
function PZButter.modOptionsWrap(load)
    local original = load
    wrapper = function(self)
        local start = getTimestampMs()
        stats.calls = stats.calls + 1
        stats.mode = PZButter.modOptionsFast and "fast" or "stock"
        if stats.mode == "stock" then
            stats.reads = stats.reads + 1
            original(self)
        else
            lines = lines or readLines()
            local other = {}
            local dict = PZAPI.ModOptions.Dict
            for _, e in ipairs(lines) do
                local t = e.t
                local mod = dict[t[2]]
                local opt = mod ~= nil and mod.dict[t[3]] or nil
                if opt ~= nil then
                    local apply = appliers[t[1]]
                    if apply then apply(opt, t[4]) end
                else
                    other[#other + 1] = e.raw   -- not (yet) registered: kept for the next save, as stock
                end
            end
            PZAPI.ModOptions.OtherOptions = other
        end
        stats.ms = stats.ms + (getTimestampMs() - start)
    end
    PZButter.modOptionsOriginal = original
    return wrapper
end

-- the install: the first assignment of PZAPI.ModOptions, then the first of its load, are caught; both metatables remove
-- themselves, so any later assignment (a mod replacing load) is plain and wins
-- (not on a dedicated server: vanilla never defines PZAPI there)
if not isServer() then
    PZAPI = PZAPI or {}
    if getmetatable(PZAPI) == nil then
        -- a Lua reload: vanilla's assignment must reach __newindex again (PZButter outlives a reload, so it knows)
        if PZButter.modOptionsSeen then rawset(PZAPI, "ModOptions", nil) end
        PZButter.modOptionsSeen = true
        setmetatable(PZAPI, { __newindex = function(t, k, v)
            rawset(t, k, v)
            if k ~= "ModOptions" then return end
            setmetatable(t, nil)
            if type(v) ~= "table" then return end
            setmetatable(v, { __newindex = function(mo, key, val)
                if key == "save" and type(val) == "function" then
                    -- save() writes new values to the ini: the next load() must read them, as stock does (vanilla defines save before load)
                    local save = val
                    val = function(...) lines = nil; return save(...) end
                elseif key == "load" and type(val) == "function" then
                    setmetatable(mo, nil)
                    val = PZButter.modOptionsWrap(val)
                end
                rawset(mo, key, val)
            end })
        end })
    end
end

-- a Lua reload runs this file again: take the old handlers out
if PZButter.modOptionsMenuFn then Events.OnMainMenuEnter.Remove(PZButter.modOptionsMenuFn) end
if PZButter.modOptionsGameFn then Events.OnGameStart.Remove(PZButter.modOptionsGameFn) end
PZButter.modOptionsMenuFn = function()
    report("menu")
    -- stock load back, unless a mod has replaced the wrapper itself
    if wrapper and PZAPI and PZAPI.ModOptions and PZAPI.ModOptions.load == wrapper then
        PZAPI.ModOptions.load = PZButter.modOptionsOriginal
    end
    lines = nil
end
PZButter.modOptionsGameFn = function() report("game") end
Events.OnMainMenuEnter.Add(PZButter.modOptionsMenuFn)
Events.OnGameStart.Add(PZButter.modOptionsGameFn)
