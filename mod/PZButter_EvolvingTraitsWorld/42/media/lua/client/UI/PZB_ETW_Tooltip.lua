-- PZ Butter: ETW-1 (plan 16). Vanilla ISButton:updateTooltip (ISButton.lua:316-346) is a no-op when the
-- button has neither a tooltip nor a tooltipUI: the else branch only hides an existing tooltipUI, and the
-- isMouseOver() test never runs. ETW's wrapper costs the same for such buttons, and prerender calls it for
-- every visible button every frame. Skip both when there is nothing to show or hide. No player-visible change.
require "UI/ETW_UIOverride" -- ETW's own wrapper installs first; the guard sits outside it
if ISButton.pzbTooltipGuard then return end
ISButton.pzbTooltipGuard = true
print("[PZButter_EvolvingTraitsWorld] ETW-1 on")
local inner = ISButton.updateTooltip
function ISButton:updateTooltip()
	if not self.tooltip and not self.tooltipUI then return end
	return inner(self)
end
