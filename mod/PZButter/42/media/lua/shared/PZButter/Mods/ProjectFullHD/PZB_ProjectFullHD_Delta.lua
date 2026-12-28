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
-- as its own, for the object radius and for the item radius; remember every call's params as the previous). Radius 0 (unlimited) flips nothing -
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
local distance = Policy.distance
local liveAt = Policy.liveAt
local _nowMs = getTimestampMs
local moveCall, itemRadius = false, nil
local prevCentres, prevRadius, prevAllowed = nil, nil, nil
-- The target replaces its queue with every plan, so a move may drop chunks an earlier plan still had to visit. The last plan's
-- chunks stay in the next move plan until it had time to finish: it visits about one chunk a tick (WORK_PER_TICK).
local MS_PER_CHUNK = 50
local waiting, waitingUntil = {}, 0

local function remember(plan)
    local pn = #plan
    if pn == 0 then
        waitingUntil = 0
        return
    end
    local w = {}
    for i = 1, pn do
        local p = plan[i]
        w[p[1] * 65536 + p[2]] = true
    end
    waiting = w
    waitingUntil = _nowMs() + pn * MS_PER_CHUNK
end

local origMoveExtent2 = Policy.moveExtent2
Policy.moveExtent2 = function(radius, items, near)
    local r = origMoveExtent2(radius, items, near)
    moveCall, itemRadius = true, items   -- consumed by the very next plan call: this is its argument
    return r
end

local origPlan = Policy.plan
Policy.plan = function(centres, radius, allowed, extent)
    local out = origPlan(centres, radius, allowed, extent)
    if moveCall then
        moveCall = false
        if prevCentres then
            local keep, n = newarray(), 0
            local busy = waitingUntil > 0 and _nowMs() < waitingUntil
            local sameItemRadius = (itemRadius == prevRadius and allowed == prevAllowed)
            local pR, pA, iR = prevRadius, prevAllowed, itemRadius
            local pC = prevCentres
            for i = 1, #out do
                local e = out[i]
                local x, y = e[1], e[2]
                local was = distance(x, y, pC)
                local flip = liveAt(was, pR, pA) ~= e[3]
                if not flip and not sameItemRadius then
                    local is = distance(x, y, centres)
                    flip = liveAt(was, iR, pA) ~= liveAt(is, iR, allowed)
                end
                if flip or (busy and waiting[x * 65536 + y]) then
                    n = n + 1
                    keep[n] = e
                end
            end
            out = keep
        end
    end
    prevCentres, prevRadius, prevAllowed = centres, radius, allowed
    remember(out)
    return out
end

print("[PZButter_ProjectFullHD] delta on")
