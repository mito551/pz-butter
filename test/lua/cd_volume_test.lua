-- CD-10: CD.Settings.getVolumeFactor with getCore():getOptionSoundVolume() behind a 1 s
-- memo (getTimestampMs). The body is Settings.lua's verbatim; only the Java volume read is
-- memoised, so the result equals the original's for every sound class.
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter_CompanionDogs/42/media/lua/client/PZB_CD_Volume.lua"
local ORIG = os.getenv("HOME")
    .. "/.steam/steam/steamapps/workshop/content/108600/3740052292/mods/CompanionDogs"
    .. "/42/media/lua/client/CompanionDogs_Settings.lua"
function require() end

local clock = 0
function getTimestampMs() return clock end
function isClient() return false end   -- Settings.lua calls it at load
function getFileReader() return nil end -- no settings file in the test env
function getModStorage() return { reader = function() return nil end } end   -- the mod storage of 42.23, empty
local volCalls, vol = 0, 7
local core = { getOptionSoundVolume = function() volCalls = volCalls + 1; return vol end }
function getCore() return core end

-- the original function, from the installed target (subset of config/Needs.lua)
CompanionDogs = {
    SOUND_CATEGORIES = { "bark", "fx", "ambient" },
    SOUND_CATEGORY = {
        CDDogWhine = "bark", CDDogBark = "bark", ZombieBite = "fx",
        CDDogEat = "fx", CDDogPet = "fx", CDDogBarkAmbient = "ambient",
    },
    SOUND_NONBANK = {
        CDDogWhine = true, CDDogBark = true, CDDogEat = true,
        CDDogPet = true, CDDogBarkAmbient = true,
    },
}
dofile(ORIG)
local CD = CompanionDogs
local origFn = CD.Settings.getVolumeFactor

dofile(PATCH)
local fn = CD.Settings.getVolumeFactor
assert(fn ~= origFn, "the function is replaced")

-- (1) memo hit: two calls inside the window -> one Java read
local a = fn("CDDogWhine")
assert(volCalls == 1, "first call reads the game volume once")
local b = fn("CDDogWhine")
assert(volCalls == 1 and a == b, "second call within 1 s is memoised")

-- (2) changed input (time) -> a second read, the new value flows through
vol = 3
assert(fn("CDDogWhine") == a, "inside the window the old value stays")
clock = clock + 1000
local c = fn("CDDogWhine")
assert(volCalls == 2 and c ~= a, "after 1 s the volume is read again")

-- (3) the result equals the unpatched function's for every sound class
local names = { nil, "CDDogWhine", "ZombieBite", "CDDogEat", "ChickenCoopWoodClose" }
local cases = {
    { label = "defaults" },
    { label = "muted",     mute = true },
    { label = "volume 0.4", volume = 0.4 },
    { label = "cat muted",  catMute = { bark = true } },
    { label = "cat vol 0.5", catVol = { fx = 0.5 } },
    { label = "no data",    noData = true },
}
for _, case in ipairs(cases) do
    local d = CD.Settings.data
    if case.noData then
        CD.Settings.data = nil
    else
        d.mute = case.mute
        d.volume = case.volume or 1.0
        d.catMute, d.catVol = {}, {}
        for _, cat in ipairs(CD.SOUND_CATEGORIES) do
            d.catVol[cat] = (case.catVol and case.catVol[cat]) or 1.0
            d.catMute[cat] = (case.catMute and case.catMute[cat]) or false
        end
    end
    clock = clock + 1000   -- both sides read the same fresh stub value
    for _, name in ipairs(names) do
        local want, got = origFn(name), fn(name)
        assert(want == got,
            ("case %s name %s: got %s, want %s"):format(case.label, tostring(name), tostring(got), tostring(want)))
    end
    if case.noData then CD.Settings.data = d end
end

-- installs once
local again = CD.Settings.getVolumeFactor
dofile(PATCH)
assert(CD.Settings.getVolumeFactor == again, "the patch installs once")

-- a target without the function stays untouched
CompanionDogs = { Settings = {} }
dofile(PATCH)
assert(CompanionDogs.Settings.getVolumeFactor == nil, "no getVolumeFactor -> nothing replaced")
Stubs.realPrint("ok")
