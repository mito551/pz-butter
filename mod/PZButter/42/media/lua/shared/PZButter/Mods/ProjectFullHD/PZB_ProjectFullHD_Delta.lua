if not (PZButter and PZButter.smooth and PZButter.smooth.projectfullhd) then return end
-- PZ Butter fix for True 3D Items (ProjectFullHD): PFHD-2. A move re-plans the whole move extent:
-- with the default radii that is 25 chunks re-swept at WORK_PER_TICK, each square costing
-- getWorldObjects + size, even though only the chunks whose live/not-live answer FLIPPED can change
-- state. Chunks that stayed inside the radius were taken on their earlier visit; chunks that just
-- loaded arrive through LoadGridsquare; new drops arrive through the transfer/drop wraps and the
-- 2 s periodic near sweep (untouched here). So the move plan keeps only the flipped chunks - the
-- boundary ring - and the same ordering, at any zoom where the mod is active while driving.
--
-- Way: wrap Policy.moveExtent2 (marks the call that follows as a move plan) and Policy.plan (when
-- marked, drop every entry whose liveAt under the PREVIOUS plan's centres/radius/allowed is the same
-- as its own; remember every call's params as the previous). Radius 0 (unlimited) flips nothing -
-- liveAt is true before and after - so the move plan comes out empty on its own.
pcall(require, "ProjectFullHD/ProjectFullHD_Policy")

local Policy = ProjectFullHD and ProjectFullHD.Policy
if not (Policy and Policy.plan and Policy.moveExtent2 and Policy.distance and Policy.liveAt) then
    print("[PZButter_ProjectFullHD] delta off (policy not found)")
    return
end
if Policy.pzbDelta then return end
Policy.pzbDelta = true

local newarray = Policy.newarray or function() return {} end
local moveCall = false
local prevCentres, prevRadius, prevAllowed = nil, nil, nil

local origMoveExtent2 = Policy.moveExtent2
Policy.moveExtent2 = function(radius, itemRadius, near)
    local r = origMoveExtent2(radius, itemRadius, near)
    moveCall = true   -- consumed by the very next plan call: this is its argument
    return r
end

local origPlan = Policy.plan
Policy.plan = function(centres, radius, allowed, extent)
    local out = origPlan(centres, radius, allowed, extent)
    if moveCall then
        moveCall = false
        if prevCentres then
            local keep, n = newarray(), 0
            for i = 1, #out do
                local e = out[i]
                if Policy.liveAt(Policy.distance(e[1], e[2], prevCentres), prevRadius, prevAllowed) ~= e[3] then
                    n = n + 1
                    keep[n] = e
                end
            end
            prevCentres, prevRadius, prevAllowed = centres, radius, allowed
            return keep
        end
    end
    prevCentres, prevRadius, prevAllowed = centres, radius, allowed
    return out
end

print("[PZButter_ProjectFullHD] delta on")
