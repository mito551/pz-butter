-- PZ Butter patch for Ping Items! Friends! (modprofile alloc walk, 2026-12-09):
-- WorldPing.Settings.read() is called once per frame by the marker overlay's render()
-- (WorldPing_UI.lua:917) and rebuilds its 7-field result table every call
-- (32.6 KB/call in the profiled session). Upstream reads SandboxVars live on purpose
-- ("live admin/server changes affect new pings and active marker rendering immediately");
-- the memo keeps that property to within one second: cached for 1000 ms, then re-read.
-- All callers consume the table read-only.
if _G.PZBPingSettingsWrapped then return end

if not (WorldPing and WorldPing.Settings and type(WorldPing.Settings.read) == "function") then
    return
end
_G.PZBPingSettingsWrapped = true

local orig = WorldPing.Settings.read
local nowMs = WorldPing.nowMs
local TTL = 1000
local cached
local expireAt = -1e18

local function readCached()
    local now = nowMs()
    if now < expireAt then return cached end
    cached = orig()
    expireAt = now + TTL
    return cached
end

WorldPing.Settings.read = readCached
