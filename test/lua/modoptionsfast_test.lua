local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/modoptionsfast_test.lua$", "")
if root == "" then root = "." end
dofile(root .. "/test/lua/stubs.lua")

local SHARED = root .. "/mod/PZButter/42/media/lua/shared/PZButter/ModOptionsFast.lua"
local gameFile = (os.getenv("PZ_GAME") or (os.getenv("HOME") .. "/.steam/steam/steamapps/common/ProjectZomboid"))
    .. "/media/lua/client/PZAPI/ModOptions.lua"

-- stubs for what the file needs: the ini, luautils.split, getTimestampMs, Events
local ini = { "tickbox|modA|dark|true", "slider|modA|size|7", "tickbox|modB|late|true", "tickbox|gone|x|true",
    "textentry|modA|name|hello", "combobox|modA|pick|3", "keybind|modA|key|42", "colorpicker|modA|col|1 2 3 4",
    "multipletickbox|modA|multi|true false", "slider|modA|bad|notanumber" }
local reads = 0
function getFileReader(name, create)
    reads = reads + 1
    local i = 0
    return { readLine = function() i = i + 1; return ini[i] end, close = function() end }
end
-- 42.23: vanilla's load reads the ini through GameFile.MOD_OPTIONS:lines() (a Java list) and iter(); getFileReader is the 42.22 way
local useGameFile = true
GameFile = { MOD_OPTIONS = {
    lines = function() reads = reads + 1; local out = {} for i, l in ipairs(ini) do out[i] = l end return out end,
    writer = function() return { write = function() end, close = function() end } end } }
function iter(t) local i = 0 return function() i = i + 1; if t[i] ~= nil then return i, t[i] end end end
luautils = { split = function(s, sep)
    local out = {}
    for piece in (s .. sep):gmatch("(.-)" .. sep:gsub("%p", "%%%0")) do out[#out + 1] = piece end
    return out
end }
local clock = 0
function getTimestampMs() clock = clock + 1; return clock end
local function option(v) return { value = v } end

-- the vanilla file: the real one when the game is installed, else a stub with its shape
local haveGame = io.open(gameFile, "r")
if haveGame then haveGame:close() else Stubs.realPrint("[test] stock ModOptions.lua not found, parity skipped") end
local function vanilla()
    if haveGame then dofile(gameFile); return end
    PZAPI = PZAPI or {}
    PZAPI.ModOptions = {}
    PZAPI.ModOptions.Data = {}
    PZAPI.ModOptions.Dict = {}
    PZAPI.ModOptions.OtherOptions = {}
    function PZAPI.ModOptions:save()   -- stock shape and order (save before load): writes the ini through getFileWriter (the save test swaps that)
        local w = getFileWriter("modOptions.ini", true, false)
        w:close()
    end
    function PZAPI.ModOptions:load()
        local other = {}
        for _, line in ipairs(ini) do
            local t = luautils.split(line, "|")
            local d = PZAPI.ModOptions.Dict[t[2]]
            if d ~= nil and d.dict[t[3]] ~= nil then
                local opt = d.dict[t[3]]
                if t[1] == "tickbox" then opt.value = t[4] == "true"
                elseif t[1] == "slider" and tonumber(t[4]) then opt.value = tonumber(t[4])
                elseif t[1] == "textentry" and t[4] ~= "" then opt.value = t[4]
                elseif t[1] == "combobox" and tonumber(t[4]) then opt.selected = tonumber(t[4])
                elseif t[1] == "keybind" and tonumber(t[4]) then opt.key = tonumber(t[4]) end
            else other[#other + 1] = line end
        end
        PZAPI.ModOptions.OtherOptions = other
    end
end

-- a fresh Lua environment: [shared file, then vanilla] with the key on or off; nil = vanilla alone
local function fresh(fast)
    PZAPI = nil; PZButterModOptions = nil; reads = 0
    PZButter.modOptionsMenuFn, PZButter.modOptionsGameFn, PZButter.modOptionsSeen = nil, nil, nil
    Events.OnMainMenuEnter = { Add = function(fn) Stubs.menuEnter = fn end, Remove = function(fn) if Stubs.menuEnter == fn then Stubs.menuEnter = nil end end }
    Events.OnGameStart = { Add = function(fn) Stubs.gameStart = fn end, Remove = function(fn) if Stubs.gameStart == fn then Stubs.gameStart = nil end end }
    Stubs.menuEnter, Stubs.gameStart = nil, nil
    if fast ~= nil then
        PZButter.modOptionsFast = fast
        dofile(SHARED)
    end
    vanilla()
    return PZAPI.ModOptions
end
local function register(mo)
    local o = { dark = option(false), size = option(1), name = option(""), pick = option(1), key = option(0),
        col = option(nil), multi = { values = { option(false), option(true) } }, bad = option(9) }
    mo.Dict.modA = { dict = o }
    return o
end

-- installsBeforeClient: the shared file ran first, then vanilla assigns PZAPI.ModOptions and defines load
local mo = fresh(true)
local wrapped = mo.load
assert(type(PZButter.modOptionsWrap) == "function", "PZButter.modOptionsWrap exists")
assert(type(PZButterModOptions) == "table" and PZButterModOptions.mode == "fast", "counters exist, mode fast")
local a = register(mo)
mo:load()
assert(PZButterModOptions.calls == 1 and PZButterModOptions.reads == 1, "the wrapper ran")
assert(a.dark.value == true and a.size.value == 7 and a.name.value == "hello" and a.pick.selected == 3 and a.key.key == 42,
    "values applied")
assert(a.bad.value == 9, "a bad slider value is skipped like stock")

-- readsOnce: three calls, one read
local b = option(false)
mo.Dict.modB = { dict = { late = b } }
mo:load(); mo:load()
assert(PZButterModOptions.calls == 3 and PZButterModOptions.reads == 1,
    "calls=" .. PZButterModOptions.calls .. " reads=" .. PZButterModOptions.reads)
assert(b.value == true, "an option registered after the first load still gets its saved value")

-- reapplyLikeStock: the mod changes an option, a later load puts the saved value back
a.dark.value = false
mo:load()
assert(a.dark.value == true, "re-applied like stock")

-- otherOptionsLikeStock: unregistered lines kept in file order
local other = PZAPI.ModOptions.OtherOptions
assert(#other == 1 and other[1] == "tickbox|gone|x|true", "unregistered lines kept (" .. #other .. ")")

-- the counter line at the main menu and at game start, once each per Lua load
Stubs.prints = {}
Stubs.menuEnter()
local printed = 0
for _, p in ipairs(Stubs.prints) do if p:find("^%[PZButter%] modOptions: 4 load calls, 1 ini reads, %d+ ms %(fast%)$") then printed = printed + 1 end end
assert(printed == 1, "one counter line at the menu, got " .. printed .. ": " .. table.concat(Stubs.prints, " | "))
Stubs.gameStart(); Stubs.gameStart()
printed = 0
for _, p in ipairs(Stubs.prints) do if p:find("modOptions: 4 load calls") then printed = printed + 1 end end
assert(printed == 2, "menu once and game start once, got " .. printed)

-- menuRestores: stock load back
assert(PZAPI.ModOptions.load ~= wrapped, "stock load restored at the main menu")

-- stock mode counts, and reads once per call
mo = fresh(false)
register(mo)
mo:load(); mo:load()
assert(PZButterModOptions.mode == "stock" and PZButterModOptions.calls == 2 and PZButterModOptions.reads == 2,
    "stock mode: reads == calls")

-- modOverrideWins: a mod assigns its own load after vanilla; the menu leaves it alone
mo = fresh(true)
local theirs = function(self) end
PZAPI.ModOptions.load = theirs
assert(PZAPI.ModOptions.load == theirs, "their load stays")
Stubs.menuEnter()
assert(PZAPI.ModOptions.load == theirs, "the menu does not clobber their load")

-- a second Lua load in the same environment installs again (PZAPI.ModOptions already exists)
fresh(true)
dofile(SHARED)
vanilla()
register(PZAPI.ModOptions)
PZAPI.ModOptions:load()
assert(PZButterModOptions.calls == 1 and PZButterModOptions.reads == 1, "the wrapper counts after a reload")


-- saveClearsCache: a save() between two load() calls writes new values; the next load must read them (stock re-reads)
getFileWriter = function() return { write = function() end, close = function() end } end
mo = fresh(true)
register(mo)
mo:load()
assert(PZButterModOptions.reads == 1)
mo:save()
mo:load()
assert(PZButterModOptions.reads == 2, "save() drops the cached ini lines, reads=" .. PZButterModOptions.reads)

-- serverUntouched: on a dedicated server the shared file leaves PZAPI alone
function isServer() return true end
PZAPI = nil; PZButter.modOptionsSeen = nil
dofile(SHARED)
assert(PZAPI == nil, "no PZAPI created on a server")
function isServer() return false end

-- firstLoadKeepsEarlierModOptions: a ModOptions an earlier shared file made is not wiped on the first load
PZAPI = { ModOptions = { marker = 1 } }; PZButter.modOptionsSeen = nil
dofile(SHARED)
assert(PZAPI.ModOptions.marker == 1, "the first load does not wipe an existing PZAPI.ModOptions")

-- parity against the vanilla load: same values and OtherOptions after the same sequence
local function sequence(mo)
    local a = register(mo)
    mo:load()
    a.dark.value = false
    local b = option(false)
    mo.Dict.modB = { dict = { late = b } }
    mo:load()
    local snap = {}
    for k, v in pairs(a) do snap[#snap + 1] = k .. "=" .. tostring(v.value) .. "/" .. tostring(v.selected) .. "/" .. tostring(v.key) end
    table.sort(snap)
    snap[#snap + 1] = "late=" .. tostring(b.value)
    snap[#snap + 1] = "other=" .. table.concat(PZAPI.ModOptions.OtherOptions, ";")
    return table.concat(snap, ",")
end
local want = sequence(fresh(nil))
local got = sequence(fresh(true))
assert(got == want, "parity with vanilla load:\n" .. want .. "\n" .. got)

-- the 42.22 way: no GameFile, the fast load reads the ini through getFileReader and gives the same result
local keepGameFile = GameFile
GameFile = nil
local got2 = sequence(fresh(true))
assert(got2 == got, "fast load through getFileReader (no GameFile):\n" .. got .. "\n" .. got2)
GameFile = keepGameFile

print = Stubs.realPrint
print("modoptionsfast_test: ok")
