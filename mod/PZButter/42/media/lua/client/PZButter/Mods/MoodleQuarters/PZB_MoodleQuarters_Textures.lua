if not (PZButter and PZButter.smooth and PZButter.smooth.moodlequarters) then return end
require "MoodleQuarters"
-- PZ Butter patch for Moodle Quarters (modprofile alloc walk, 2026-12-09):
-- MoodleQuarters.plate(size, kind, level) and MoodleQuarters.icon(size, name) build a
-- texture path with string.format and look it up on EVERY call; the moodle UI calls both
-- from its render path every frame (modprofile: plate 16.9 KB x6472, icon 5.6 KB x3284,
-- part of the 171 MB MoodleQuartersUI.render total). The upstream lookup already caches
-- getTexture by path; this memo additionally caches the formatted path -> texture result
-- per (size, kind, level) / (size, name). Paths are static strings, so no expiry:
-- the cache lives as long as the session. Misses are cached as false (nil) like upstream.
if not (MoodleQuarters and type(MoodleQuarters.plate) == "function" and type(MoodleQuarters.icon) == "function") then
    return
end
if _G.PZBMoodleQuartersTextures then return end
_G.PZBMoodleQuartersTextures = true

local origPlate = MoodleQuarters.plate
local origIcon = MoodleQuarters.icon
local plateCache = {} -- [size][kind][level] -> texture | false
local iconCache = {}  -- [size][name] -> texture | false

function MoodleQuarters.plate(size, kind, level)
    local byKind = plateCache[size]
    if not byKind then byKind = {} plateCache[size] = byKind end
    local byLevel = byKind[kind]
    if not byLevel then byLevel = {} byKind[kind] = byLevel end
    local v = byLevel[level]
    if v == nil then
        v = origPlate(size, kind, level) or false
        byLevel[level] = v
    end
    if v == false then return nil end
    return v
end

function MoodleQuarters.icon(size, name)
    local byName = iconCache[size]
    if not byName then byName = {} iconCache[size] = byName end
    local v = byName[name]
    if v == nil then
        v = origIcon(size, name) or false
        byName[name] = v
    end
    if v == false then return nil end
    return v
end
