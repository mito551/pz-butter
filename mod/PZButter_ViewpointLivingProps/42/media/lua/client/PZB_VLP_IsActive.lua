-- PZ Butter (VLP_Perf) helper for ViewpointLivingProps (1.0.3).
-- ViewpointLivingPropsIsActive is answered ~156 k times per profile round and the upstream global
-- builds a closure + pcall on every call. This wrapper caches the answer for the rest of the tick
-- and re-checks the wrapped original only every 64th call; a stale cache heals itself within
-- 64 calls. The wrapped original is the global as it stood at install time — installed again at
-- OnGameStart, after the SPS Viewpoint compatibility patch has had its say.
if not PZButter then return end

local orig = nil
local cache = nil
local calls = 0

local function readOrig()
    if not orig then return false end
    local ok, res = pcall(orig)
    return ok and res == true
end

local function wrap()
    calls = calls + 1
    if cache == nil then
        cache = readOrig()
    elseif calls % 64 == 0 then
        local fresh = readOrig()
        if fresh ~= cache then cache = fresh end
    end
    return cache
end

local function install()
    local g = ViewpointLivingPropsIsActive
    if g ~= wrap then orig = g end
    ViewpointLivingPropsIsActive = wrap
    cache = nil
end
install()                        -- capture upstream's global if it already exists
Events.OnGameStart.Add(install)  -- recapture after an SPS-style patch redefines it
Events.OnTick.Add(function() cache = nil end)
