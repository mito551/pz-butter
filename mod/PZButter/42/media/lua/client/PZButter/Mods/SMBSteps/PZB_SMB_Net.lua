if not (PZButter and PZButter.smooth and PZButter.smooth.smbsteps) then return end
-- PZ Butter fix for SMB Steps: SMB-1. smbStepsNetSend (OnPlayerUpdate) and smbStepsNetApply (OnTick) return at once unless
-- the game is a multiplayer client, which cannot change during a session. In single player they come off their events.
local BUILT_FOR = "0.5.0"
Events.OnGameStart.Add(function()
    if PZB_SMB_NetDone then return end
    PZB_SMB_NetDone = true
    if isClient() then return end
    if type(smbStepsNetSend) ~= "function" or type(smbStepsNetApply) ~= "function" then
        print("[PZButter_SMBSteps] net handlers off (functions changed)")
        return
    end
    Events.OnPlayerUpdate.Remove(smbStepsNetSend)
    Events.OnTick.Remove(smbStepsNetApply)
    print("[PZButter_SMBSteps] net handlers removed (single player, built for SMB Steps " .. BUILT_FOR .. ")")
end)
