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
local nowMs = getTimestampMs
local TTL = 1000
local vals, nils = {}, {} -- shared epoch table: 1 lookup per non-nil hit, zero sentinel compare
local expireAt = -1e18

local function readCached(optionID)
    local now = nowMs()
    if now < expireAt then
        local v = vals[optionID]
        if v ~= nil then return v end
        if nils[optionID] then return nil end
    else
        vals, nils = {}, {}
        expireAt = now + TTL
    end
    local v = orig(optionID)
    if v == nil then nils[optionID] = true else vals[optionID] = v end
    return v
end

SDIGetOption = readCached
