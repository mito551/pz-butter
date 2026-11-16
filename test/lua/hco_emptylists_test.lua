dofile("test/lua/stubs.lua")
local F = "mod/PZButter_HybridCombatOverhaul/42/media/lua/client/PZB_HCO_EmptyLists.lua"
local function mk() local e = { cbs = {}, added = {}, removed = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f; e.added[#e.added + 1] = f end
    e.Remove = function(f) e.removed[#e.removed + 1] = f end return e end
local function setup(skip)
    Events.OnGameStart, Events.OnPostRender, Events.OnTick = mk(), mk(), mk()
    local c = { render = 0, update = 0, sec = 0 }
    HybridCombat = { ActiveProjectiles = {}, SecondaryBallistics = { projectiles = {} } }
    HybridCombat.RenderProjectiles = function() c.render = c.render + 1 return "r" end
    HybridCombat.UpdateProjectiles = function() c.update = c.update + 1 end
    if skip ~= "sec" then HybridCombat.SecondaryBallistics.updateProjectiles = function() c.sec = c.sec + 1 end end
    c.orig = { render = HybridCombat.RenderProjectiles, update = HybridCombat.UpdateProjectiles, sec = HybridCombat.SecondaryBallistics.updateProjectiles }
    Events.OnPostRender.Add(c.orig.render); Events.OnTick.Add(c.orig.update); Events.OnTick.Add(c.orig.sec)
    Events.OnPostRender.added, Events.OnTick.added = {}, {}
    dofile(F)
    for _, f in ipairs(Events.OnGameStart.cbs) do f() end
    return c
end
local c = setup()
local rw, uw, sw = Events.OnPostRender.added[1], Events.OnTick.added[1], Events.OnTick.added[2]
assert(Events.OnPostRender.removed[1] == c.orig.render and Events.OnTick.removed[1] == c.orig.update and Events.OnTick.removed[2] == c.orig.sec, "reRegistered remove")
assert(rw and uw and sw and rw ~= c.orig.render, "reRegistered add")
rw(); uw(); sw(); assert(c.render == 0 and c.update == 0 and c.sec == 0, "emptyListSkipsOriginal")
HybridCombat.ActiveProjectiles = { {} }                       -- list replaced after install: still seen
HybridCombat.SecondaryBallistics.projectiles = { {} }
assert(rw() == "r"); uw(); sw(); assert(c.render == 1 and c.update == 1 and c.sec == 1, "nonEmptyCallsOriginal / listReplacedStillSeen")
c = setup("sec"); assert(#Events.OnTick.added == 1 and #Events.OnTick.removed == 1, "missingFunctionLeftAlone")
Stubs.realPrint("ok")
