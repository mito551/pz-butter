-- PZ Butter fix for Companion Dogs: CD-12. The corpse-repair square handler asks
-- "does this square hold static moving objects" (FallGuard.lua:352) on every loaded
-- square. PZ Butter's shared square mask answers that in one shared Java call once the
-- core exposes the static-movers bit (MASK_STATIC_MOVERS = 32, plan modopt-19 G3).
-- Until the core knows the bit, the handler stays on Events.LoadGridsquare exactly as
-- the target ships it, so this file is inert until then.
pcall(require, "systems/CompanionDogs_FallGuard")

local CD = CompanionDogs
if not CD then
    print("[PZButter_CompanionDogs] corpse repair routing off (CompanionDogs not loaded)")
    return
end
if CD.pzbCorpseSquares then return end
CD.pzbCorpseSquares = true

-- shortcut: PZButterSquares routing measured +1.6 ms/s (t8CD attribution: 17 us/call
-- routed vs 6.5 us/call direct); stay inert until the core mask dispatch is cheaper.
local S = rawget(_G, "PZButterSquares")
if false and S and S.MASK_STATIC_MOVERS == 32 and type(S.add) == "function"
    and type(CD.repairRagdollCorpses) == "function" then
    Events.LoadGridsquare.Remove(CD.repairRagdollCorpses)
    S.add(32, CD.repairRagdollCorpses)
    print("[PZButter_CompanionDogs] corpse repair routing on")
else
    print("[PZButter_CompanionDogs] corpse repair routing off (no PZButterSquares static-movers bit)")
end
