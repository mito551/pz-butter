-- LOS 1.0 calls pairs() iterators by hand. Kahlua's iterator needs the table argument, so the bare call errors.
-- The three functions below have the shape of LOS_Core.walker, LOS_Records.sweep and LOS_Live.livePairs.
local realPairs = pairs
pairs = function(t)   -- the game's behaviour
    local it, s, k = realPairs(t)
    return function(a, b) assert(a, "table expected, got no value") return it(a, b) end, s, k
end
local records = { a = 1, b = 2, c = 3 }
local on = true
local LOS = { Records = {}, Live = { on = function() return on end } }
LastOnesStanding = LOS
function LOS.walker(tableOf)
    local it
    return function(seen)
        it = it or pairs(tableOf())
        local k, v = it()
        if k == nil then it = nil return true end
        seen[k] = v
        return false
    end
end
local walk, swept = nil, {}
function LOS.Records.sweep()
    if not walk then walk = pairs(records) end
    local k, v = walk()
    if k == nil then walk = nil return end
    swept[k] = v
end
function LOS.livePairs(t)
    if not on then return pairs(t) end
    local it = pairs(t)
    return function() return it() end
end
assert(not pcall(LOS.walker(function() return records end), {}), "setup: the unfixed walker must fail")
require = function() end
local D = "mod/PZButter_LastOnesStanding/42/media/lua/"
dofile(D .. "shared/PZB_LOS_Pairs.lua")
dofile(D .. "server/PZB_LOS_Sweep.lua")

local w, seen = LOS.walker(function() return records end), {}
while not w(seen) do end
assert(seen.a == 1 and seen.b == 2 and seen.c == 3, "walker missed records")
for _ = 1, 3 do LOS.Records.sweep() end
records.d = 4                              -- added mid-walk: the next pass has it
for _ = 1, 8 do LOS.Records.sweep() end
assert(swept.a and swept.b and swept.c and swept.d == 4, "sweep missed records")
for _, state in realPairs({ true, false }) do
    on = state
    local n = 0
    for _ in LOS.livePairs(records) do n = n + 1 end
    assert(n == 4, "livePairs on=" .. tostring(state) .. " gave " .. n)
end
print("lastonesstanding_sweep_test ok")
