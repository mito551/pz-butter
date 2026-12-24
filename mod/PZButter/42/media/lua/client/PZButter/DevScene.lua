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

-- devIsometric, every 2 s: "first" is the view after the isometric one.
function PZButterDevIsometric()
    if not (Viewpoint and Viewpoint.View) or Viewpoint.View.next() == "first" then return end
    print("[PZButter] devIsometric: next view asked, it was before " .. tostring(Viewpoint.View.next()))
    Viewpoint.View.cycle()
end

-- devWounds scenes (R-234): XEG's mini health window ("bhs") must be open for its draw to be measured; log its state, open it if absent.
function PZButterDevXegWindow()
    local MH = XEG and XEG.MiniHealth
    local L = XEG and XEG.Layout
    if not (MH and L) then
        print("[PZButter] devScene: bhs not loaded (XEG absent)")
        return
    end
    local shown = MH.isShown()
    if not shown and L.show then pcall(L.show, "bhs"); shown = MH.isShown() end
    print("[PZButter] devScene: bhs visible=" .. tostring(shown))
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
