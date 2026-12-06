if not (PZButter and PZButter.smooth and PZButter.smooth.moodlequarters) then return end
-- PZ Butter patch for Moodle Quarters (modopt-24 3.14). updateSlots reads every moodle on every frame. While every
-- icon sits still it is called every 6th frame; a new or changed moodle is then seen within 6 frames. While
-- anything slides or wobbles, and after a size change, every frame calls it.
require "MoodleQuarters"

local UI = MoodleQuartersUI
if not (UI and type(UI.updateSlots) == "function") then
    print("[PZButter_MoodleQuarters] slot stride off (updateSlots not found)")
    return
end
if UI.pzbDone then return end
if not PZButter.Fix.owns(UI, "updateSlots", "MoodleQuarters.lua") then return end
UI.pzbDone = true

local STRIDE = 6
local update = UI.updateSlots

local function settled(slots)
    for i = 1, #slots do
        local s = slots[i]
        if s.shown and s.pos ~= s.desired then return false end
        if s.wobble ~= 0 then return false end
    end
    return true
end

function UI:updateSlots(moodles, tick)
    if self.pzbSettled and self.pzbSize == self.size and self.pzbWait > 0 then
        self.pzbWait = self.pzbWait - 1
        return
    end
    update(self, moodles, tick)
    self.pzbSettled = settled(self.slots)
    self.pzbSize = self.size
    self.pzbWait = STRIDE - 1
end

print("[PZButter_MoodleQuarters] slot stride on")
