-- PZ Butter fix for Super Gore: SG-2. SuperGore_MP.lua's zombie handler skips pristine zombies. Needs PZ Butter.
Events.OnGameStart.Add(function()
    local S = PZB_SG
    if isClient() or isServer() then print("[PZButter_SuperGore] mp gate off (multiplayer)") return end
    if not (PZButter and PZButter.Census) or not S then print("[PZButter_SuperGore] mp gate off (needs PZ Butter handlerCensus)") return end
    if S.mpGateOn then return end
    PZButter.Census.finish()
    local orig = PZButter.Census.route("OnZombieUpdate", function(e)
        return type(e.file) == "string" and e.file:gsub("\\", "/"):find("media/lua/server/SuperGore_MP.lua", 1, true) ~= nil
    end)
    if not orig then print("[PZButter_SuperGore] mp gate off (handler not found)") return end
    S.mpGateOn = true
    -- dismemberment gate first, this one second
    if S.gate then
        Events.OnZombieUpdate.Remove(S.gate)
        Events.OnZombieUpdate.Add(S.gate)
    end
    local function gate(z)
        local md = z:getModData()
        if S.pristine(md) and md.SGLegsOnly == nil and md.SGBleeds == nil and md.SGHeadOff == nil then return end
        return orig(z)
    end
    S.mpGate = gate
    Events.OnZombieUpdate.Add(gate)
    print("[PZButter_SuperGore] mp gate on")
end)
