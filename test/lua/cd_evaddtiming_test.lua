-- CD-7: CD_PerfPatchConfig.timing = true wraps every CD.evAdd handler in a timer that
-- records per key and prints the top 10 by total and by max every 60 s. Default: the
-- handler is registered unchanged. An error in the handler propagates (rule 6).
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter_CompanionDogs/42/media/lua/shared/CD_PerfPatch.lua"
function require() end

local clock = 1000000
function getTimestampMs() return clock end

-- load 1: default config -> the handler itself is registered
CD_PerfPatchConfig = {}
dofile(PATCH)
local CD = CompanionDogs
local f = function() end
CD.evAdd(Events.OnTick, f, "cli.moodles")
assert(Stubs.count("OnTick", f) == 1, "default: handler registered unchanged")

-- load 2: timing on -> wrapper records per key
CD_PerfPatchConfig = { timing = true }
CD._perfPatchLoaded = nil
dofile(PATCH)
local onLine = false
for _, line in ipairs(Stubs.prints) do
    if line:find("[PZButter_CompanionDogs] evAdd timing on", 1, true) then onLine = true end
end
assert(onLine, "the timing build logs its on-line")

local calls = 0
local g = function() calls = calls + 1; clock = clock + 5 end
CD.evAdd(Events.OnPlayerUpdate, g, "cli.bonding")
local cb = Events.OnPlayerUpdate.callbacks[#Events.OnPlayerUpdate.callbacks]
assert(cb ~= g and Stubs.count("OnPlayerUpdate", g) == 0, "timing: a wrapper is registered")
cb(); cb()
assert(calls == 2, "timing: the handler runs through the wrapper")

-- one record per call under the right key: fire the 60 s report
clock = clock + 60000
local tocks = {}
for _, c in ipairs(Events.OnTick.callbacks) do tocks[#tocks + 1] = c end
for _, c in ipairs(tocks) do c() end
local sawTotal, sawMax = false, false
for _, line in ipairs(Stubs.prints) do
    if line:find("timing 1/10ms cli.bonding", 1, true) then sawTotal = true end
    if line:find("timing by max: 1/5ms cli.bonding", 1, true) then sawMax = true end
end
assert(sawTotal, "the report lists the key with the summed time")
assert(sawMax, "the report lists the key with the max time")

-- an error in the handler propagates
local bad = function() error("boom") end
CD.evAdd(Events.OnTick, bad, "cli.bad")
local badcb = Events.OnTick.callbacks[#Events.OnTick.callbacks]
assert(not pcall(badcb), "an error in the handler still propagates")
Stubs.realPrint("ok")
