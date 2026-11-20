local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/wkt_showing_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")

function require(name) return nil end   -- the target is loaded by hand below

-- globals the real WKT_Shared.lua / WKT_PerfPatch.lua read at load
getTextManager = function()
    return { getFontHeight = function(font) return 12 end }
end
UIFont = { Small = "Small" }
local clock = 0
getTimestampMs = function() return clock end
local moptReads = 0
local OPTVALS = {}
PZAPI = {
    ModOptions = {
        getOptions = function(self, id)
            return { getOption = function(self, oid)
                return { getValue = function(self)
                    moptReads = moptReads + 1
                    return OPTVALS[oid]
                end }
            end }
        end,
    },
}
SandboxVars = { WhoseKeyIsThis = {} }
local SB = SandboxVars.WhoseKeyIsThis

local WORKSHOP = os.getenv("PZ_WORKSHOP")
    or (os.getenv("HOME") .. "/.steam/steam/steamapps/workshop/content/108600")
dofile(WORKSHOP .. "/3784348098/mods/WhoseKeyIsThis/42/media/lua/shared/WKT_Shared.lua")

-- shape the rest of the target that PerfPatch expects (loaded for real elsewhere)
WKT.Ground = { entries = {}, advance = function() end }
WKT_Pointer = {}
WKT.refreshPointers = function() end
WKT.isFavorite = WKT.isFavorite or function() return false end

-- count calls into the "expensive" originals
local realShowing = WKT.showing
local realOpt = WKT.opt
local optCalls = 0
WKT.opt = function(name, default) optCalls = optCalls + 1; return realOpt(name, default) end

dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/WKT_PerfPatch.lua")

-- install-once
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/WKT_PerfPatch.lua")

local WHATS = {
    WKT.SHOW_GROUND, WKT.SHOW_POINTER, WKT.SHOW_MINIMAP,
    WKT.SHOW_WORLDMAP, WKT.TRACK_RINGS,
}

-- (1) same input twice -> one read of the sandbox rule / mod option
SB.AllowGroundKeys = true
OPTVALS.ShowGroundKeys = true
local before = optCalls + moptReads
assert(WKT.showing(WKT.SHOW_GROUND) == true)
assert(WKT.showing(WKT.SHOW_GROUND) == true)
assert(optCalls + moptReads - before == 2,
    "second call must be served from the memo: " .. (optCalls + moptReads - before))

-- (3) equal to the unpatched answer over every what and every combination
local combos = {
    { rules = { AllowGroundKeys = true },  opts = { ShowGroundKeys = true }, want = true },
    { rules = { AllowGroundKeys = true },  opts = { ShowGroundKeys = false }, want = false },
    { rules = { AllowGroundKeys = false }, opts = { ShowGroundKeys = true }, want = false },
    { rules = { AllowGroundKeys = true },  opts = {}, want = true },   -- default
}
for _, c in ipairs(combos) do
    -- clear both N1's and the show memo (the in-game 500 ms TTL tick)
    clock = clock + 501
    for _, fn in ipairs(Events.OnTickEvenPaused.callbacks) do fn() end
    for k, v in pairs(c.rules) do SB[k] = v end
    for k, v in pairs(c.opts) do OPTVALS[k] = v end
    for _, what in ipairs(WHATS) do
        local mine, want = WKT.showing(what), realShowing(what)
        assert(mine == want, "memo must equal the original for every what")
    end
    assert(WKT.showing(WKT.SHOW_GROUND) == c.want, "ground combination answer")
    assert(realShowing(WKT.SHOW_GROUND) == c.want, "original agrees on the combination")
end
assert(WKT.showing(nil) == false, "nil is false, as before")

-- (2) a changed input reads the rules again
SB.AllowGroundKeys = true
OPTVALS.ShowGroundKeys = true
before = optCalls + moptReads
local freshWhat = { rule = "AllowGroundKeys", option = "NeverHeardOf", default = false }
assert(WKT.showing(freshWhat) == false, "unknown option -> its default")
assert(WKT.showing(freshWhat) == false, "and the memo serves the repeat")
assert(optCalls + moptReads - before == 2, "a new what must miss the memo")

-- TTL expiry clears the memo (N1's 500 ms window, shared with showMemo)
clock = clock + 501
for _, fn in ipairs(Events.OnTickEvenPaused.callbacks) do fn() end
before = optCalls + moptReads
assert(WKT.showing(WKT.SHOW_GROUND) == true)
assert(optCalls + moptReads - before == 2, "after the TTL the memo re-reads")

-- a changed option value must be picked up once the cache is cleared
OPTVALS.ShowGroundKeys = false
assert(WKT.showing(WKT.SHOW_GROUND) == true, "still memoised within the TTL")
clock = clock + 501
for _, fn in ipairs(Events.OnTickEvenPaused.callbacks) do fn() end
assert(WKT.showing(WKT.SHOW_GROUND) == false, "cleared memo must see the new value")
assert(WKT.showing(WKT.SHOW_GROUND) == false)

-- refreshPointers clears the memo too (N1's second clear site)
OPTVALS.ShowGroundKeys = true
WKT.refreshPointers()
before = optCalls + moptReads
assert(WKT.showing(WKT.SHOW_GROUND) == true)
assert(optCalls + moptReads - before == 2, "refreshPointers must clear the memo")

-- the install line is logged exactly once
local onLines = 0
for _, line in ipairs(Stubs.prints) do
    if line == "[PZButter_WhoseKeyIsThis] WKT-11 on" then onLines = onLines + 1 end
end
assert(onLines == 1, "install line: " .. tostring(onLines))

-- WKT.showing missing: WKT-11 is off, and the patches after it in the file still install
WKT.PerfPatched = nil
WKT.showing = nil
local groundGet = function() end
WKT.Ground.get = groundGet
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/WKT_PerfPatch.lua")
assert(WKT.Ground.get ~= groundGet, "patches after WKT-11 must install when WKT.showing is missing")

Stubs.realPrint("wkt_showing_test ok")
