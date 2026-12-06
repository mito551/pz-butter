-- the recipe check never runs at game start or on a timer; the report runs it, once, before itself.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local say = print
PZButter = { smooth = { fletcher = true } }
require = function() end
local runs, order = 0, {}
local function load_()
    Fletcher = { recipeInputsAtStart = function() runs = runs + 1 order[#order + 1] = "check" end,
        runCompatibilityCheck = function(p) order[#order + 1] = "report " .. p return "r" end }
    print = function() end
    dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/Fletcher/PZB_Fletcher_Diagnostics.lua")
    print = say
end
load_()
-- upstream's OnGameStart hook and any later calls must not scan
Fletcher.recipeInputsAtStart(); Fletcher.recipeInputsAtStart()
assert(runs == 0, "no scan outside the report")
-- the report runs the pending scan first, then itself
assert(Fletcher.runCompatibilityCheck("p") == "r")
assert(order[1] == "check" and order[2] == "report p", "check before report")
-- a second report does not rescan
order = {}
Fletcher.runCompatibilityCheck("q")
assert(runs == 1 and order[1] == "report q", "scan ran once")
say("fletcher_diagnostics_test ok")
