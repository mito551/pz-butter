-- modopt-24 1.9: the recipe check runs once, after a minute or before the report.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local say = print
PZButter = {}
require = function() end
local now, runs, order, ticks = 1000, 0, {}, {}
function getTimestampMs() return now end
Events = { OnTick = { Add = function(f) ticks[#ticks + 1] = f end,
    Remove = function(f) for i = #ticks, 1, -1 do if ticks[i] == f then table.remove(ticks, i) end end end } }
local function fire() for _, f in ipairs({ unpack and unpack(ticks) or table.unpack(ticks) }) do f() end end
local function load_()
    Fletcher = { recipeInputsAtStart = function() runs = runs + 1 order[#order + 1] = "check" end,
        runCompatibilityCheck = function(p) order[#order + 1] = "report " .. p return "r" end }
    print = function() end
    dofile(root .. "/mod/PZButter_Fletcher/42/media/lua/client/PZB_Fletcher_Diagnostics.lua")
    print = say
end
load_()
Fletcher.recipeInputsAtStart()
now = now + 59999; fire(); assert(runs == 0, "not yet")
now = now + 1; fire(); assert(runs == 1 and #ticks == 0, "ran at a minute, handler gone")
assert(Fletcher.runCompatibilityCheck("p") == "r" and runs == 1)
order = {}
Fletcher.recipeInputsAtStart(); Fletcher.recipeInputsAtStart(); assert(#ticks == 1, "one handler")
Fletcher.runCompatibilityCheck("q")
assert(order[1] == "check" and order[2] == "report q" and #ticks == 0, "the report comes after the pending check")
say("fletcher_diagnostics_test ok")
