if not (PZButter and PZButter.smooth and PZButter.smooth.revival) then return end
-- PZ Butter fix for REVIVAL: JR-1. State.lua's per-zombie handler becomes one Java call (RevivalFix.jar).
-- The event lists take Lua functions only, so the handler is a one-line Lua function that calls the Java method.

Events.OnGameStart.Add(function()
    if isServer() then return end
    if PZButter.revivalZombies then return end
    if not pzbRevivalZombieUpdate then print("[PZButter_Revival] zombie handler off (jar not loaded)") return end
    local C = PZButter.Census
    if not C then print("[PZButter_Revival] zombie handler off (needs PZ Butter census)") return end
    C.finish()
    local orig = C.route("OnZombieUpdate", function(e)
        return type(e.file) == "string" and e.file:gsub("\\", "/"):lower():find("/shared/jaxerevival/state.lua", 1, true) ~= nil
    end)
    if not orig then print("[PZButter_Revival] zombie handler off (original handler not found)") return end
    PZButter.revivalZombies = true
    local java = pzbRevivalZombieUpdate
    local function handler(zombie) java(zombie) end
    Events.OnZombieUpdate.Add(handler)
    print("[PZButter_Revival] zombie handler on (java)")

    local nextCheck = 0
    local function check()
        local now = getTimestampMs()
        if now < nextCheck then return end
        nextCheck = now + 1000
        if pzbRevivalBroken and pzbRevivalBroken() then
            Events.OnTick.Remove(check)
            Events.OnZombieUpdate.Remove(handler)
            Events.OnZombieUpdate.Add(orig)
            print("[PZButter_Revival] zombie handler off (java handler failed, original restored)")
        end
    end
    Events.OnTick.Add(check)
end)
