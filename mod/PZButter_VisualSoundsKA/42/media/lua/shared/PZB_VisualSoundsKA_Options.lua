-- PZ Butter patch for Visual Sounds KA (modprofile alloc walk, 2026-12-09):
-- SDIGetOption(optionID) is read 3-7 times per world sound and per frame
-- (27 893 calls in the profiled session, 6 KB/call of Java-crossing garbage);
-- each call was options:getOption(id):getValue(). Mod Options values only change
-- through the options screen, so the memo re-reads at most once per second:
-- toggles apply within a second instead of immediately.
if _G.PZBVisualSoundsKAOptions then return end

if not (type(SDIGetOption) == "function") then
    return
end

_G.PZBVisualSoundsKAOptions = true

local orig = SDIGetOption
local TTL = 1000
local cache = {} -- [optionID] = { value, at }

local function readCached(optionID)
    local e = cache[optionID]
    local now = getTimestampMs()
    if e == nil or now - e.at >= TTL then
        local v = orig(optionID)
        cache[optionID] = { value = v, at = now }
        return v
    end
    return e.value
end

SDIGetOption = readCached
