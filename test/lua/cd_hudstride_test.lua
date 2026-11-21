dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter_CompanionDogs/42/media/lua/client/PZB_CD_HudStride.lua"
function require() end

local calls, seen, boom = 0, 0, false
ISEquippedItem = { prerender = function(self)
    calls = calls + 1
    if self.cdDogStatusBtn then seen = seen + 1 end
    if boom then error("boom") end
end }
dofile(PATCH)
local el = { cdDogStatusBtn = "btn" }
local P = ISEquippedItem.prerender

P(el); assert(seen == 1, "firstFrameRuns"); assert(el.cdDogStatusBtn == "btn", "fieldRestored")
for _ = 1, 7 do P(el); assert(el.cdDogStatusBtn == "btn", "fieldRestored") end
assert(calls == 8 and seen == 1, "sevenSkipped")
P(el); assert(seen == 2, "eighthRuns")

-- error on a skipped frame: field comes back on the next call, count continues
boom = true
assert(not pcall(P, el))
assert(el.cdDogStatusBtn == nil)
boom = false
local n = el.pzbCdN
P(el); assert(el.pzbCdN == n + 1 and el.cdDogStatusBtn == "btn", "restoredAfterError")

-- no button: chain called, nothing else
local bare = {}
local c0 = calls
P(bare); assert(calls == c0 + 1 and bare.pzbCdN == nil and bare.cdDogStatusBtn == nil, "noButtonNoWork")

-- per element counters
local a, b = { cdDogStatusBtn = 1 }, { cdDogStatusBtn = 2 }
local s0 = seen
P(a); P(b); assert(seen == s0 + 2, "perElement")
Stubs.realPrint("ok")
