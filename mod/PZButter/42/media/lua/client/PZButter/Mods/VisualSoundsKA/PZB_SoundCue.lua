-- VisualSoundsKA: its handler runs for every zombie update to drop the far ones and roll dice for the rest. Both happen in Java
-- (pzbutter.SoundCue); a zombie that wins the roll goes to the mod's own OnWorldSound, as its handler does.
if not PZButter then return end
local done = false
Events.OnGameStart.Add(function()
    if done or not PZButter.setting("modEventFilters") then return end
    done = true
    local C, known, start = PZButter.Census, pzbSoundCueKnown, pzbSoundCue
    if not (C and known and start and SDI and SDI.ZUpdate and SDI.OnWorldSound) then return end
    C.finish()
    local handler = SDI.ZUpdate
    if not known(handler) then return print("[PZButter] Visual Sounds left alone (another version of the mod)") end
    local stock, why = C.route("OnZombieUpdate", function(entry) return entry.fn == handler end)
    if not stock then return print("[PZButter] Visual Sounds left alone (" .. tostring(why) .. ")") end
    local function marker() end
    Events.OnZombieUpdate.Add(marker)
    if start(marker, function(zombie)
        if not zombie:isUseless() then SDI.OnWorldSound(zombie:getX(), zombie:getY(), zombie:getZ(), 15, 7, zombie) end
    end) then
        return print("[PZButter] Visual Sounds: distance and dice roll in Java")
    end
    Events.OnZombieUpdate.Remove(marker)
    Events.OnZombieUpdate.Add(stock)
end)
