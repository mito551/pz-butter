-- PZ Butter dev: devViewpoint and devStates, called by SceneDriver while a devScene runs.
if not PZButter then return end

-- The same request as Viewpoint's view key (what Viewpoint QOL Extended does for "Start Viewpoint with the game"):
-- next() is "first" only while the view is off.
function PZButterDevViewpoint()
    if not (Viewpoint and Viewpoint.View) then
        print("[PZButter] devViewpoint: Viewpoint is not loaded")
        return
    end
    if Viewpoint.View.next() == "first" then Viewpoint.View.cycle() end
    print("[PZButter] devViewpoint: first person asked")
end

local STATS = { "HUNGER", "THIRST", "FATIGUE", "ENDURANCE", "STRESS", "PANIC", "BOREDOM", "UNHAPPINESS", "WETNESS", "SICKNESS" }

-- One step of devStates: half the stats high, half low, swapped on the next step, so moodles keep appearing and leaving.
function PZButterDevStates(step)
    local player = getPlayer()
    if not player then return end
    local stats = player:getStats()
    for i, name in ipairs(STATS) do
        local stat = CharacterStat[name]
        local low, high = stat:getMinimumValue(), stat:getMaximumValue()
        stats:set(stat, (step + i) % 2 == 0 and low + 0.8 * (high - low) or low)
    end
    if step == 0 then print("[PZButter] devStates: cycling " .. #STATS .. " character stats") end
end
