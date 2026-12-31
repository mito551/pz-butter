-- G4 blame hygiene: clears PZButter from PauseBuggedModList when a third-party mod threw during deferred dispatch.
local ui = ISPauseModListUI
if not ui or not ui.initialise or not PZButter or not PZButter.ownFault then return end
local orig = ui.initialise
function ui:initialise()
	if PauseBuggedModList and not PZButter.ownFault() then
		PauseBuggedModList["Butter Smooth Frames"] = nil
		PauseBuggedModList["PZButter"] = nil
	end
	return orig(self)
end
