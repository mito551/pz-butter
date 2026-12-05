-- PZ Butter: feeds the demand router's menu clock (demandPrio). A texture queued while the menu is on
-- screen jumps the boot backlog; the beat tells Java the menu is still up. pzbMenuBeat does nothing
-- unless demandPrio is on.
if not PZButter then return end
if PZButter.menuBeat then return end
PZButter.menuBeat = true
if pzbMenuBeat then
    Events.OnFETick.Add(function()
        pzbMenuBeat()
    end)
end
