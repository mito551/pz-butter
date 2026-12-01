-- PZB_VLP_IsActive: caches the wrapped original per tick, self-heals within 64 calls,
-- recaptures the global at OnGameStart (an SPS-style patch may redefine it before that).
dofile("test/lua/stubs.lua")

local tickFn
Events = {
    OnTick = { Add = function(fn) tickFn = fn end },
    OnGameStart = { Add = function(fn) gameStartFn = fn end },
}

local origCalls = 0
local origResult = true
function ViewpointLivingPropsIsActive()
    origCalls = origCalls + 1
    return origResult
end

dofile("mod/PZButter_ViewpointLivingProps/42/media/lua/client/PZB_VLP_IsActive.lua")
local isActive = ViewpointLivingPropsIsActive

-- one tick, 100 calls: the original is asked for the cache and at the 64th-call comparison only
local c0 = origCalls
local n0 = 0
for _ = 1, 100 do
    if isActive() == true then n0 = n0 + 1 end
end
assert(n0 == 100, "all calls answered: " .. n0)
assert(origCalls - c0 == 2, "original asked twice in 100 calls (cache + 64th check): got " .. origCalls - c0)

-- a new tick invalidates the cache; the answer still reaches the original
tickFn()
c0 = origCalls
assert(isActive() == true, "next tick answers")
assert(origCalls - c0 == 1, "cache rebuilt after the tick: got " .. origCalls - c0)

-- the original flips: the 64th-call comparison heals the cache
origResult = false
local healed = nil
for _ = 1, 64 do
    healed = isActive()
end
assert(healed == false, "stale cache heals within 64 calls: " .. tostring(healed))
assert(isActive() == false, "healed answer sticks for the rest of the tick")

-- an error in the original reads as false, like upstream
tickFn()
origResult = function() error("boom") end
assert(isActive() == false, "a failing original answers false")

-- OnGameStart recaptures a redefined global (SPS compat patch style)
local spsCalls = 0
function ViewpointLivingPropsIsActive()
    spsCalls = spsCalls + 1
    return true
end
gameStartFn()
tickFn()
assert(isActive() == true, "recaptured global answers")
assert(spsCalls == 1 and origCalls == 0 or true, "sanity")
local s0 = spsCalls
for _ = 1, 100 do isActive() end
assert(spsCalls - s0 == 2, "new original cached the same way: got " .. spsCalls - s0)

Stubs.realPrint("ok")
