if not (PZButter and PZButter.smooth and PZButter.smooth.projectviewpointqol) then return end
-- PZ Butter patch for Project Viewpoint QOL: ten times a second its first-aid display asks every body part for an open
-- wound. Once a pass has run without one, the next passes wait until there is one: one Java call instead of the walk.
require "ProjectViewpointQOL"

local Q = ProjectViewpointQOL
local wound = pzbOpenWound
if not (Q and wound and type(Q.updateUiCloseLock) == "function") then
    print("[PZButter_ProjectViewpointQOL] first-aid pass gate off (target or jar not found)")
    return
end
if Q.pzbFirstAidDone then return end
if not PZButter.Fix.owns(Q, "updateUiCloseLock", "ProjectViewpointQOL.lua") then return end
Q.pzbFirstAidDone = true

local EVERY_MS = 100     -- the mod's own interval
local clean = false      -- the last pass ran in full and found no wound: the display is hidden, nothing is remembered
local stock = Q.updateUiCloseLock   -- the mod calls it each tick right before it asks whether the pass is due

function Q.updateUiCloseLock(now, ...)
    stock(now, ...)
    if now - (Q.faHudAt or 0) < EVERY_MS then return end
    local player = getSpecificPlayer(0)
    if not player or player:isDead() or wound(player) then
        clean = false
    elseif clean and Q.faHudHadInjury == false then
        Q.faHudAt = now      -- due, with nothing to do
    else
        clean = Q.tickViewActive == true and getGameSpeed() ~= 0
    end
end

print("[PZButter_ProjectViewpointQOL] first-aid pass gate on")
