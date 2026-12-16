-- PZ Butter fix for Companion Dogs: CD-12. The corpse-repair handler runs Lua on every
-- loaded square (FallGuard.lua onLoadGridsquare). CDPerf.jar (cd.perf.CorpseScan) does the
-- emptiness check in Java per loaded chunk and calls the handler only for squares that hold
-- static movers, so the Lua registration goes once that scan has provably run.
-- Without the jar (dedicated server, patch not applied) the target's handler stays.
pcall(require, "systems/CompanionDogs_FallGuard")

local CD = CompanionDogs
if not CD or type(CD.repairRagdollCorpses) ~= "function" then
    print("[PZButter_CompanionDogs] corpse scan off (CompanionDogs not loaded)")
    return
end

Events.OnGameStart.Add(function()
    if cdCorpseScanRan and cdCorpseScanRan() then
        Events.LoadGridsquare.Remove(CD.repairRagdollCorpses)
        print("[PZButter_CompanionDogs] corpse scan on (Java, per chunk)")
    else
        print("[PZButter_CompanionDogs] corpse scan off (Java scan did not run)")
    end
end)
