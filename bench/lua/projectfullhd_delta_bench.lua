-- PFHD-2 microbenchmark: the cost of one move plan under the fix (build + filter) and the plan
-- size it hands the drain, vs the unpatched move plan.
-- Usage: luajit bench/lua/projectfullhd_delta_bench.lua <path to PZB_ProjectFullHD_Delta.lua, or "none">
-- Scenario: a player driving east at radius 1/itemRadius 1 (25-chunk move extents), one plan a tick.
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local POLICY = WORKSHOP .. "/3803108123/mods/ProjectFullHD/common/media/lua/shared/ProjectFullHD/ProjectFullHD_Policy.lua"
local WARMUP, RUNS, MOVES = 5, 24, 300

table.newarray = function(...) return { ... } end

local function loadPolicy()
    ProjectFullHD = nil
    local f = assert(io.open(POLICY, "r"))
    local src = f:read("*a")
    f:close()
    assert(loadstring(src:gsub("\r\n", "\n"), POLICY))()
    return ProjectFullHD.Policy
end

local P = loadPolicy()
if arg[1] and arg[1] ~= "none" then
    PZButter = PZButter or {}
    dofile(arg[1])
end
local prints = {}

local totalKept, plans = 0, 0
local function pass()
    -- a policy plan to seed the state, then one move plan per tick eastwards
    P.plan({ { 0, 0 } }, 1, true, 10)
    local x = 0
    for _ = 1, MOVES do
        x = x + 1
        local plan = P.plan({ { x, 0 } }, 1, true, P.moveExtent2(1, 1, 2))
        plans = plans + 1
        totalKept = totalKept + #plan
    end
end

for _ = 1, WARMUP do pass() end
local times = {}
for r = 1, RUNS do
    collectgarbage("collect")
    totalKept, plans = 0, 0
    local t0 = os.clock()
    pass()
    times[#times + 1] = (os.clock() - t0) * 1000
end
table.sort(times)
io.write(string.format("%s median %.3f ms per %d move plans (min %.3f max %.3f), avg kept %.1f entries\n",
    arg[1] or "none", times[math.ceil(#times / 2)], MOVES, times[1], times[#times], totalKept / plans))
