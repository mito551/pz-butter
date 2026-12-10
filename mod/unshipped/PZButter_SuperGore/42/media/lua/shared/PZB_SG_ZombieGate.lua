-- PZ Butter fix for Super Gore: SG-1. Zombies without a cut skip ZD_Runtime.update.
require "PZB_SG_Pristine"

Events.OnGameStart.Add(function()
    local S = PZB_SG
    if isClient() or isServer() then print("[PZButter_SuperGore] zombie gate off (multiplayer)") return end
    if not (ZD_Runtime and ZD_Runtime.update and ZombieDismemberment and ZombieDismemberment.getData) then
        print("[PZButter_SuperGore] zombie gate off (Super Gore not found)")
        return
    end
    if S.gateOn then return end
    S.gateOn = true
    S.install()
    local orig = ZD_Runtime.update
    Events.OnZombieUpdate.Remove(orig)
    local function gate(zombie)
        if not zombie then return end
        local md = zombie:getModData()
        if S.pristine(md) then return end
        orig(zombie)
        S.stamp(md)
    end
    S.gate = gate
    Events.OnZombieUpdate.Add(gate)
    print("[PZButter_SuperGore] zombie gate on")
end)
