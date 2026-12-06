if not (PZButter and PZButter.smooth and PZButter.smooth.viewpointphysicsprops) then return end
-- P1: Viewpoint - Physics & Collision writes its event trail all the time. Switch it off in normal play;
-- debug mode and admins keep it, so the author's bug reports still work.
Events.OnGameStart.Add(function()
    if type(VPP_traceOn) ~= "function" then
        print("[PZ Butter VPP] P1 off: VPP_traceOn not found")
        return
    end
    if (isDebugEnabled and isDebugEnabled()) or (isAdmin and isAdmin()) then return end
    VPP_traceOn(false)
    print("[PZ Butter VPP] trail off (debug mode or admin keeps it on)")
end)
