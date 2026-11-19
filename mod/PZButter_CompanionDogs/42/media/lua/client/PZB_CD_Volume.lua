-- PZ Butter fix for Companion Dogs: CD-10 (variant v2). getCore():getOptionSoundVolume()
-- is a Java round trip per non-bank dog sound; read it at most once a second. Body is
-- Settings.lua's verbatim, only that read memoised.
require "CompanionDogs_Settings"

local CD = CompanionDogs
local S = CD and CD.Settings
if not S or S.pzbVolMemo then return end
S.pzbVolMemo = true

if type(S.getVolumeFactor) ~= "function" then
    print("[PZButter_CompanionDogs] volume memo off (getVolumeFactor not found)")
    return
end

local memo = { v = nil, w = nil }   -- scaled 0-1 game volume, 1 s window it was read in

-- eager first read at install; a load-time miss falls back to the lazy path
local ok, v = pcall(function() return getCore() and getCore():getOptionSoundVolume() end)
if ok and type(v) == "number" then
    memo.v = math.max(0, math.min(10, v)) / 10
    memo.w = math.floor(getTimestampMs() / 1000)
end

function CD.Settings.getVolumeFactor(soundName)
    local d = CD.Settings.data
    if not d then return 1.0 end
    if d.mute then return 0 end
    local f = d.volume or 1.0
    local cat = soundName and CD.SOUND_CATEGORY and CD.SOUND_CATEGORY[soundName]
    if cat then
        if CD.Settings.isCatMuted(cat) then return 0 end
        f = f * CD.Settings.getCatVolume(cat)
    end
    if soundName and CD.SOUND_NONBANK and CD.SOUND_NONBANK[soundName] then
        local w = math.floor(getTimestampMs() / 1000)
        if memo.w ~= w or memo.v == nil then
            memo.v = math.max(0, math.min(10, getCore():getOptionSoundVolume())) / 10
            memo.w = w
        end
        local game = memo.v
        f = f * game
    end
    return f
end
print("[PZButter_CompanionDogs] volume memo on")
